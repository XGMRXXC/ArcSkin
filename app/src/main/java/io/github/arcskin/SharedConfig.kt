package io.github.arcskin

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal object SharedConfig {

    private const val TAG = "ArcSkinCfg"
    private const val FILE_NAME = "arcskin.cfg"
    private const val PRESETS_FILE = "arcskin_presets.cfg"
    private const val BUNDLE_FILE = "arcskin_themes_bundle.zip"
    private const val BUNDLE_STAMP_FILE = "arcskin_themes_bundle.stamp"
    private const val GAME_THEMES_DIR = "arcskin_themes"
    private const val MAX_BUNDLE_BYTES = 96L * 1024L * 1024L

    val GAME_PACKAGES = arrayOf("moe.low.arc", "moe.low.arcdark")

    private val SU_BINS = arrayOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/debug_ramdisk/su",
        "/data/adb/ksu/bin/su",
        "/sbin/su",
    )

    data class SyncReport(
        val rootPushed: Boolean,
        val broadcastSent: Boolean,
        val providerReady: Boolean,
    )

    class ProviderPullResult(
        @JvmField val configUpdated: Boolean,
        @JvmField val presetsUpdated: Boolean,
        @JvmField val bundleStamp: String,
        @JvmField val rev: Long,
    )

    class Snapshot {
        @JvmField var enabled: Boolean = Prefs.DEFAULT_ENABLED
        @JvmField var activeThemeId: String = Prefs.DEFAULT_THEME_ID
        @JvmField var notesSrc: String = Prefs.DEFAULT_NOTES_SRC
        @JvmField var trackSrc: String = Prefs.DEFAULT_TRACK_SRC
        @JvmField var effectsSrc: String = Prefs.DEFAULT_EFFECTS_SRC
        @JvmField var bgSrc: String = Prefs.DEFAULT_BG_SRC
        @JvmField var dynamicBg: Boolean = Prefs.DEFAULT_DYNAMIC_BG
        @JvmField var debug: Boolean = Prefs.DEFAULT_DEBUG
        @JvmField var syncRev: Long = 0L

        fun toConfigText(): String = buildString {
            append(Prefs.KEY_ENABLED).append('=').append(enabled).append('\n')
            append(Prefs.KEY_THEME_ID).append('=').append(activeThemeId).append('\n')
            append(Prefs.KEY_NOTES_SRC).append('=').append(notesSrc).append('\n')
            append(Prefs.KEY_TRACK_SRC).append('=').append(trackSrc).append('\n')
            append(Prefs.KEY_EFFECTS_SRC).append('=').append(effectsSrc).append('\n')
            append(Prefs.KEY_BG_SRC).append('=').append(bgSrc).append('\n')
            append(Prefs.KEY_DYNAMIC_BG).append('=').append(dynamicBg).append('\n')
            append(Prefs.KEY_DEBUG).append('=').append(debug).append('\n')
            append(Prefs.KEY_SYNC_REV).append('=').append(syncRev).append('\n')
        }

        fun referencedCustomThemeIds(): Set<String> {
            val out = LinkedHashSet<String>()
            for (src in arrayOf(notesSrc, trackSrc, effectsSrc, bgSrc)) {
                if (src.startsWith(Prefs.SRC_CUSTOM_PREFIX)) {
                    val id = src.removePrefix(Prefs.SRC_CUSTOM_PREFIX).trim()
                    if (id.isNotEmpty() && !id.contains("..") && !id.contains('/')) {
                        out.add(id)
                    }
                }
            }
            return out
        }

        fun describe(): String =
            "enabled=$enabled theme=$activeThemeId notes=$notesSrc track=$trackSrc " +
                "effects=$effectsSrc bg=$bgSrc dynBg=$dynamicBg debug=$debug rev=$syncRev"
    }

    @JvmStatic
    fun hasRootBinary(): Boolean = SU_BINS.any { runCatching { File(it).exists() }.getOrDefault(false) }

    @JvmStatic
    fun writeAndBroadcast(ctx: Context, sp: SharedPreferences): SyncReport {
        val rev = System.currentTimeMillis()
        sp.edit().putLong(Prefs.KEY_SYNC_REV, rev).apply()

        val snap = Snapshot().apply {
            enabled = Prefs.getBool(sp, Prefs.KEY_ENABLED, Prefs.DEFAULT_ENABLED)
            activeThemeId = Prefs.getStr(sp, Prefs.KEY_THEME_ID, Prefs.DEFAULT_THEME_ID)
            notesSrc = Prefs.getStr(sp, Prefs.KEY_NOTES_SRC, Prefs.DEFAULT_NOTES_SRC)
            trackSrc = Prefs.getStr(sp, Prefs.KEY_TRACK_SRC, Prefs.DEFAULT_TRACK_SRC)
            effectsSrc = Prefs.getStr(sp, Prefs.KEY_EFFECTS_SRC, Prefs.DEFAULT_EFFECTS_SRC)
            bgSrc = Prefs.getStr(sp, Prefs.KEY_BG_SRC, Prefs.DEFAULT_BG_SRC)
            dynamicBg = Prefs.getBool(sp, Prefs.KEY_DYNAMIC_BG, Prefs.DEFAULT_DYNAMIC_BG)
            debug = Prefs.getBool(sp, Prefs.KEY_DEBUG, Prefs.DEFAULT_DEBUG)
            syncRev = rev
        }

        val body = snap.toConfigText()
        var providerReady = false
        try {
            File(ctx.filesDir, FILE_NAME).writeText(body, StandardCharsets.UTF_8)
            providerReady = true
        } catch (_: Throwable) {
        }

        val userThemes = ThemeManager.loadUserThemes(ctx)
        val presetsBody = buildPresetsText(userThemes)
        try {
            File(ctx.filesDir, PRESETS_FILE).writeText(presetsBody, StandardCharsets.UTF_8)
        } catch (_: Throwable) {
        }

        val customIds = collectCustomThemeIds(snap, userThemes)
        val bundleStamp = rebuildThemesBundleIfChanged(ctx, customIds)

        // Optional Root push fallback (only attempted if su exists; never blocks rootless LSPatch!)
        var rootPushed = false
        if (hasRootBinary()) {
            for (pkg in GAME_PACKAGES) {
                for (tid in customIds) {
                    pushCustomThemeDir(ctx, pkg, tid)
                }
                pushTextFileToGame(pkg, PRESETS_FILE, presetsBody)
                if (pushTextFileToGame(pkg, FILE_NAME, body)) rootPushed = true
            }
        }

        // Rootless live broadcast + explicit ContentProvider URI read grant (works on Android 11-17 without su)
        val bundleUri = Uri.parse(Prefs.BUNDLE_URI)
        var broadcastSent = false
        for (pkg in GAME_PACKAGES) {
            try {
                try {
                    ctx.grantUriPermission(pkg, bundleUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Throwable) {
                }
                val intent = Intent(Prefs.ACTION_CONFIG).apply {
                    setPackage(pkg)
                    putExtra(Prefs.KEY_ENABLED, snap.enabled)
                    putExtra(Prefs.KEY_THEME_ID, snap.activeThemeId)
                    putExtra(Prefs.KEY_NOTES_SRC, snap.notesSrc)
                    putExtra(Prefs.KEY_TRACK_SRC, snap.trackSrc)
                    putExtra(Prefs.KEY_EFFECTS_SRC, snap.effectsSrc)
                    putExtra(Prefs.KEY_BG_SRC, snap.bgSrc)
                    putExtra(Prefs.KEY_DYNAMIC_BG, snap.dynamicBg)
                    putExtra(Prefs.KEY_DEBUG, snap.debug)
                    putExtra(Prefs.KEY_SYNC_REV, snap.syncRev)
                    putExtra(Prefs.EXTRA_CONFIG_TEXT, body)
                    putExtra(Prefs.EXTRA_PRESETS_TEXT, presetsBody)
                    putExtra(Prefs.EXTRA_BUNDLE_STAMP, bundleStamp)
                    putExtra(Prefs.EXTRA_BUNDLE_URI, Prefs.BUNDLE_URI)
                }
                ctx.sendBroadcast(intent)
                broadcastSent = true
            } catch (_: Throwable) {
            }
        }

        return SyncReport(
            rootPushed = rootPushed,
            broadcastSent = broadcastSent,
            providerReady = providerReady,
        )
    }

    /** Called by ArcSkinProvider to serve current state to the game process without root. */
    @JvmStatic
    fun buildProviderStateBundle(ctx: Context): Bundle {
        val cfgFile = File(ctx.filesDir, FILE_NAME)
        val presetsFile = File(ctx.filesDir, PRESETS_FILE)
        val stampFile = File(ctx.filesDir, BUNDLE_STAMP_FILE)

        val cfgText = if (cfgFile.exists()) runCatching { cfgFile.readText(StandardCharsets.UTF_8) }.getOrDefault("") else ""
        val presetsText = if (presetsFile.exists()) runCatching { presetsFile.readText(StandardCharsets.UTF_8) }.getOrDefault("") else ""
        var stamp = if (stampFile.exists()) runCatching { stampFile.readText(StandardCharsets.UTF_8).trim() }.getOrDefault("") else ""
        if (stamp.isEmpty()) {
            val userThemes = ThemeManager.loadUserThemes(ctx)
            stamp = rebuildThemesBundleIfChanged(ctx, collectCustomThemeIds(null, userThemes))
        }
        val rev = parseRev(cfgText)
        return Bundle().apply {
            putString(Prefs.EXTRA_CONFIG_TEXT, cfgText)
            putString(Prefs.EXTRA_PRESETS_TEXT, presetsText)
            putString(Prefs.EXTRA_BUNDLE_STAMP, stamp)
            putLong(Prefs.KEY_SYNC_REV, rev)
        }
    }

    /** Ensures the packed custom-themes ZIP exists for ArcSkinProvider.openFile(). */
    @JvmStatic
    fun ensureThemesBundleFile(ctx: Context): File {
        val f = File(ctx.filesDir, BUNDLE_FILE)
        if (!f.exists()) {
            val userThemes = ThemeManager.loadUserThemes(ctx)
            rebuildThemesBundleIfChanged(ctx, collectCustomThemeIds(null, userThemes))
        }
        return f
    }

    /**
     * Called inside the game process (rootless!) to pull latest config, preset menu list,
     * and custom theme pack ZIP directly from ArcSkinProvider.
     */
    @JvmStatic
    fun pullFromProvider(gameCtx: Context, currentRev: Long, lastBundleStamp: String): ProviderPullResult? {
        val bundle = try {
            gameCtx.contentResolver.call(
                Uri.parse(Prefs.PROVIDER_URI),
                Prefs.METHOD_GET_STATE,
                null,
                null,
            )
        } catch (t: Throwable) {
            return null
        } ?: return null

        val remoteRev = bundle.getLong(Prefs.KEY_SYNC_REV, 0L)
        val cfgText = bundle.getString(Prefs.EXTRA_CONFIG_TEXT, "").orEmpty()
        val presetsText = bundle.getString(Prefs.EXTRA_PRESETS_TEXT, "").orEmpty()
        val remoteStamp = bundle.getString(Prefs.EXTRA_BUNDLE_STAMP, "").orEmpty()

        var cfgUpdated = false
        var presetsUpdated = false
        var appliedStamp = lastBundleStamp

        // Unpack custom themes bundle FIRST so files exist before config triggers hot-swap
        if (remoteStamp.isNotEmpty() && remoteStamp != lastBundleStamp) {
            if (unpackBundleFromUri(gameCtx, Uri.parse(Prefs.BUNDLE_URI), remoteStamp)) {
                appliedStamp = remoteStamp
            }
        }

        if (presetsText.isNotEmpty() || File(gameCtx.filesDir, PRESETS_FILE).exists()) {
            val pf = File(gameCtx.filesDir, PRESETS_FILE)
            val existing = if (pf.exists()) runCatching { pf.readText(StandardCharsets.UTF_8) }.getOrDefault("") else ""
            if (existing != presetsText) {
                runCatching {
                    pf.writeText(presetsText, StandardCharsets.UTF_8)
                    presetsUpdated = true
                }
            }
        }

        if (cfgText.isNotEmpty() && remoteRev > currentRev) {
            val gf = gameFile(gameCtx)
            val localRev = if (gf.exists()) parseRev(runCatching { gf.readText(StandardCharsets.UTF_8) }.getOrDefault("")) else 0L
            if (remoteRev > localRev) {
                runCatching {
                    gf.writeText(cfgText, StandardCharsets.UTF_8)
                    cfgUpdated = true
                }
            }
        }

        return ProviderPullResult(cfgUpdated, presetsUpdated, appliedStamp, maxOf(currentRev, remoteRev))
    }

    /**
     * Called inside the game process when ACTION_CONFIG broadcast arrives.
     * Persists config & presets locally and unpacks any updated custom theme ZIP via granted URI.
     */
    @JvmStatic
    fun applyBroadcastPayload(gameCtx: Context, intent: Intent, lastBundleStamp: String): String {
        var appliedStamp = lastBundleStamp
        val remoteStamp = intent.getStringExtra(Prefs.EXTRA_BUNDLE_STAMP).orEmpty()
        val bundleUriStr = intent.getStringExtra(Prefs.EXTRA_BUNDLE_URI).orEmpty()
        if (remoteStamp.isNotEmpty() && remoteStamp != lastBundleStamp && bundleUriStr.isNotEmpty()) {
            if (unpackBundleFromUri(gameCtx, Uri.parse(bundleUriStr), remoteStamp)) {
                appliedStamp = remoteStamp
            }
        }

        val presetsText = intent.getStringExtra(Prefs.EXTRA_PRESETS_TEXT)
        if (presetsText != null) {
            runCatching {
                File(gameCtx.filesDir, PRESETS_FILE).writeText(presetsText, StandardCharsets.UTF_8)
            }
        }

        val cfgText = intent.getStringExtra(Prefs.EXTRA_CONFIG_TEXT)
        if (!cfgText.isNullOrEmpty()) {
            runCatching {
                gameFile(gameCtx).writeText(cfgText, StandardCharsets.UTF_8)
            }
        }
        return appliedStamp
    }

    /** Reads the last unpacked custom-theme bundle stamp cached inside the game's filesDir. */
    @JvmStatic
    fun readLocalBundleStamp(gameCtx: Context): String {
        val f = File(File(gameCtx.filesDir, GAME_THEMES_DIR), ".bundle_stamp")
        if (!f.exists()) return ""
        return runCatching { f.readText(StandardCharsets.UTF_8).trim() }.getOrDefault("")
    }

    private fun unpackBundleFromUri(gameCtx: Context, uri: Uri, stamp: String): Boolean {
        val themesRoot = File(gameCtx.filesDir, GAME_THEMES_DIR)
        val tmpRoot = File(gameCtx.filesDir, "${GAME_THEMES_DIR}_tmp")
        return try {
            val ins = gameCtx.contentResolver.openInputStream(uri) ?: return false
            if (tmpRoot.exists()) tmpRoot.deleteRecursively()
            tmpRoot.mkdirs()

            var totalBytes = 0L
            var count = 0
            ZipInputStream(BufferedInputStream(ins)).use { zis ->
                val buf = ByteArray(16384)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.isEmpty() || name.contains("..")) {
                        zis.closeEntry()
                        continue
                    }
                    val out = File(tmpRoot, name)
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { fos ->
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            totalBytes += r
                            if (totalBytes > MAX_BUNDLE_BYTES) {
                                error("Bundle exceeds size limit")
                            }
                            fos.write(buf, 0, r)
                        }
                    }
                    count++
                    zis.closeEntry()
                }
            }
            File(tmpRoot, ".bundle_stamp").writeText(stamp, StandardCharsets.UTF_8)

            // Replace themes dir cleanly
            if (themesRoot.exists()) themesRoot.deleteRecursively()
            if (!tmpRoot.renameTo(themesRoot)) {
                tmpRoot.copyRecursively(themesRoot, overwrite = true)
                tmpRoot.deleteRecursively()
            }
            Log.i(TAG, "Rootless synced $count custom theme file(s) (stamp=$stamp)")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to unpack custom themes bundle from $uri", t)
            runCatching { tmpRoot.deleteRecursively() }
            false
        }
    }

    private fun collectCustomThemeIds(snap: Snapshot?, userThemes: List<SkinTheme>): Set<String> {
        val customIds = LinkedHashSet<String>()
        if (snap != null) customIds.addAll(snap.referencedCustomThemeIds())
        for (t in userThemes) {
            if (t.hasCustomNotes || t.hasCustomTrack || t.hasCustomEffects || t.hasCustomBg) {
                customIds.add(t.id)
            }
        }
        return customIds
    }

    private fun rebuildThemesBundleIfChanged(ctx: Context, customIds: Set<String>): String {
        // Compute deterministic fingerprint of all custom theme files
        val fp = StringBuilder()
        val filesToPack = ArrayList<Pair<String, File>>()
        for (tid in customIds.sorted()) {
            val dir = ThemeManager.themeDir(ctx, tid)
            if (!dir.isDirectory) continue
            dir.walkTopDown().filter { it.isFile }.sortedBy { it.absolutePath }.forEach { f ->
                val rel = f.relativeTo(dir).invariantSeparatorsPath
                if (rel.isEmpty() || rel.contains("..")) return@forEach
                val zipPath = "$tid/$rel"
                filesToPack.add(zipPath to f)
                fp.append(zipPath).append(':').append(f.length()).append(':').append(f.lastModified()).append(';')
            }
        }
        val stamp = if (filesToPack.isEmpty()) "empty" else fp.toString().hashCode().toUInt().toString(16) + "_" + filesToPack.size
        val bundleFile = File(ctx.filesDir, BUNDLE_FILE)
        val stampFile = File(ctx.filesDir, BUNDLE_STAMP_FILE)
        val existingStamp = if (stampFile.exists()) runCatching { stampFile.readText(StandardCharsets.UTF_8).trim() }.getOrDefault("") else ""
        if (bundleFile.exists() && stamp == existingStamp) {
            return stamp
        }
        val tmp = File(ctx.filesDir, "$BUNDLE_FILE.tmp")
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { zos ->
                for ((zipPath, f) in filesToPack) {
                    zos.putNextEntry(ZipEntry(zipPath))
                    FileInputStream(f).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            if (bundleFile.exists()) bundleFile.delete()
            if (!tmp.renameTo(bundleFile)) {
                tmp.copyTo(bundleFile, overwrite = true)
                tmp.delete()
            }
            stampFile.writeText(stamp, StandardCharsets.UTF_8)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to rebuild custom themes bundle", t)
            runCatching { tmp.delete() }
        }
        return stamp
    }

    private fun parseRev(cfgText: String): Long {
        if (cfgText.isEmpty()) return 0L
        for (line in cfgText.lineSequence()) {
            val t = line.trim()
            if (t.startsWith(Prefs.KEY_SYNC_REV + "=")) {
                return t.substringAfter('=').trim().toLongOrNull() ?: 0L
            }
        }
        return 0L
    }

    /** Called inside the game process itself to persist an in-game toggle without root. */
    @JvmStatic
    fun writeLocalInGame(ctx: Context, snap: Snapshot): Long {
        return try {
            val f = gameFile(ctx)
            f.writeText(snap.toConfigText(), StandardCharsets.UTF_8)
            f.lastModified()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to persist in-game config", t)
            0L
        }
    }

    private fun pushCustomThemeDir(ctx: Context, pkg: String, themeId: String) {
        try {
            val srcDir = ThemeManager.themeDir(ctx, themeId)
            if (!srcDir.isDirectory) return
            val uid = execRoot("stat -c %u /data/data/$pkg")?.trim()?.toIntOrNull() ?: return
            val dstDir = "/data/data/$pkg/files/arcskin_themes/$themeId"
            val cmd = "mkdir -p '$dstDir' && rm -rf '$dstDir'/* && " +
                "cp -r '${srcDir.absolutePath}'/. '$dstDir'/ && " +
                "chown -R $uid:$uid '/data/data/$pkg/files/arcskin_themes' && " +
                "chmod -R u+rwX,go-rwx '/data/data/$pkg/files/arcskin_themes' && echo ARCSKIN_THEME_OK"
            val out = execRoot(cmd)
            if (out != null && out.contains("ARCSKIN_THEME_OK")) {
                Log.i(TAG, "Pushed custom theme '$themeId' to $dstDir")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to push custom theme '$themeId' to $pkg", t)
        }
    }

    private fun buildPresetsText(userThemes: List<SkinTheme>): String = buildString {
        for (t in userThemes) {
            if (t.builtIn) continue
            val safeName = t.name.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
            if (safeName.isEmpty()) continue
            append(t.id).append('\t')
                .append(safeName).append('\t')
                .append(t.notesSrc).append('\t')
                .append(t.trackSrc).append('\t')
                .append(t.effectsSrc).append('\t')
                .append(t.bgSrc).append('\t')
                .append(if (t.dynamicBg) '1' else '0').append('\n')
        }
    }

    private fun pushTextFileToGame(pkg: String, fileName: String, body: String): Boolean {
        return try {
            val uid = execRoot("stat -c %u /data/data/$pkg")?.trim()?.toIntOrNull()
                ?: return false
            val dir = "/data/data/$pkg/files"
            val b64 = Base64.encodeToString(body.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val cmd = "mkdir -p '$dir' && " +
                "echo '$b64' | base64 -d > '$dir/$fileName' && " +
                "chown $uid:$uid '$dir/$fileName' && " +
                "chmod 600 '$dir/$fileName' && echo ARCSKIN_OK"
            val out = execRoot(cmd)
            val good = out != null && out.contains("ARCSKIN_OK")
            if (good) Log.i(TAG, "Pushed $fileName to $dir/$fileName (uid=$uid)")
            good
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to push $fileName to $pkg", t)
            false
        }
    }

    @JvmStatic
    fun readPresetsText(ctx: Context): String {
        val f = File(ctx.filesDir, PRESETS_FILE)
        if (!f.exists() || !f.canRead()) return ""
        return try {
            f.readText(Charsets.UTF_8)
        } catch (_: Throwable) {
            ""
        }
    }

    @JvmStatic
    fun presetsModifiedAfter(ctx: Context, since: Long): Long = try {
        val f = File(ctx.filesDir, PRESETS_FILE)
        val m = if (f.exists()) f.lastModified() else 0L
        if (m > since) m else -1L
    } catch (_: Throwable) {
        -1L
    }

    private fun execRoot(cmd: String): String? {
        for (bin in SU_BINS) {
            var p: Process? = null
            try {
                if (!File(bin).exists()) continue
                p = ProcessBuilder(bin, "-M", "-c", cmd).redirectErrorStream(true).start()
                val text = p.inputStream.bufferedReader().use { it.readText() }
                p.waitFor()
                return text
            } catch (_: Throwable) {
            } finally {
                try {
                    p?.destroy()
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    @JvmStatic
    fun gameFile(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    @JvmStatic
    fun modifiedAfter(ctx: Context, since: Long): Long = try {
        val f = gameFile(ctx)
        val m = if (f.exists()) f.lastModified() else 0L
        if (m > since) m else -1L
    } catch (_: Throwable) {
        -1L
    }

    @JvmStatic
    fun read(ctx: Context): Snapshot? {
        val f = gameFile(ctx)
        if (!f.exists() || !f.canRead()) return null
        return try {
            val snap = Snapshot()
            var seen = 0
            f.forEachLine { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                val idx = line.indexOf('=')
                if (idx <= 0) return@forEachLine
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                when (k) {
                    Prefs.KEY_ENABLED -> v.toBooleanStrictOrNull()?.let { snap.enabled = it; seen++ }
                    Prefs.KEY_THEME_ID -> if (v.isNotEmpty()) { snap.activeThemeId = v; seen++ }
                    Prefs.KEY_NOTES_SRC -> if (v.isNotEmpty()) { snap.notesSrc = v; seen++ }
                    Prefs.KEY_TRACK_SRC -> if (v.isNotEmpty()) { snap.trackSrc = v; seen++ }
                    Prefs.KEY_EFFECTS_SRC -> if (v.isNotEmpty()) { snap.effectsSrc = v; seen++ }
                    Prefs.KEY_BG_SRC -> if (v.isNotEmpty()) { snap.bgSrc = v; seen++ }
                    Prefs.KEY_DYNAMIC_BG -> v.toBooleanStrictOrNull()?.let { snap.dynamicBg = it; seen++ }
                    Prefs.KEY_DEBUG -> v.toBooleanStrictOrNull()?.let { snap.debug = it; seen++ }
                    Prefs.KEY_SYNC_REV -> v.toLongOrNull()?.let { snap.syncRev = it; seen++ }
                    // Legacy v1 boolean fallback
                    Prefs.KEY_NOTES -> v.toBooleanStrictOrNull()?.let {
                        snap.notesSrc = if (it) Prefs.SRC_MINIMAL else Prefs.SRC_VANILLA; seen++
                    }
                    Prefs.KEY_TRACK -> v.toBooleanStrictOrNull()?.let {
                        snap.trackSrc = if (it) Prefs.SRC_MINIMAL else Prefs.SRC_VANILLA; seen++
                    }
                    Prefs.KEY_EFFECTS -> v.toBooleanStrictOrNull()?.let {
                        snap.effectsSrc = if (it) Prefs.SRC_MINIMAL else Prefs.SRC_VANILLA; seen++
                    }
                    Prefs.KEY_BG -> v.toBooleanStrictOrNull()?.let {
                        snap.bgSrc = if (it) Prefs.SRC_MINIMAL else Prefs.SRC_VANILLA; seen++
                    }
                }
            }
            if (seen == 0) null else snap
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read shared config", t)
            null
        }
    }
}
