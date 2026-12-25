package io.github.arcskin

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import java.io.File

internal object SharedConfig {

    private const val TAG = "ArcSkinCfg"
    private const val FILE_NAME = "arcskin.cfg"
    private const val PRESETS_FILE = "arcskin_presets.cfg"

    val GAME_PACKAGES = arrayOf("moe.low.arc", "moe.low.arcdark")

    private val SU_BINS = arrayOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/debug_ramdisk/su",
        "/data/adb/ksu/bin/su",
        "/sbin/su",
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
    fun writeAndBroadcast(ctx: Context, sp: SharedPreferences): Boolean {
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
        try {
            File(ctx.filesDir, FILE_NAME).writeText(body)
        } catch (_: Throwable) {
        }

        // Build full user presets catalog so Arcaea's in-game Visual Settings can switch themes directly
        val userThemes = ThemeManager.loadUserThemes(ctx)
        val presetsBody = buildPresetsText(userThemes)
        try {
            File(ctx.filesDir, PRESETS_FILE).writeText(presetsBody)
        } catch (_: Throwable) {
        }

        val customIds = LinkedHashSet<String>()
        customIds.addAll(snap.referencedCustomThemeIds())
        for (t in userThemes) {
            if (t.hasCustomNotes || t.hasCustomTrack || t.hasCustomEffects || t.hasCustomBg) {
                customIds.add(t.id)
            }
        }

        var ok = false
        for (pkg in GAME_PACKAGES) {
            for (tid in customIds) {
                pushCustomThemeDir(ctx, pkg, tid)
            }
            pushTextFileToGame(pkg, PRESETS_FILE, presetsBody)
            if (pushTextFileToGame(pkg, FILE_NAME, body)) ok = true
        }

        // Send live broadcast AFTER custom theme files are staged so hot-swap reads fresh files
        for (pkg in GAME_PACKAGES) {
            try {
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
                }
                ctx.sendBroadcast(intent)
            } catch (_: Throwable) {
            }
        }

        return ok
    }

    /** Called inside the game process itself to persist an in-game toggle without root. */
    @JvmStatic
    fun writeLocalInGame(ctx: Context, snap: Snapshot): Long {
        return try {
            val f = gameFile(ctx)
            f.writeText(snap.toConfigText())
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
