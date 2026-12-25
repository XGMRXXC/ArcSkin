package io.github.arcskin

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class SkinTheme(
    val id: String,
    val name: String,
    val description: String,
    val author: String = "",
    val builtIn: Boolean = false,
    val notesSrc: String = Prefs.SRC_MINIMAL,
    val trackSrc: String = Prefs.SRC_MINIMAL,
    val effectsSrc: String = Prefs.SRC_MINIMAL,
    val bgSrc: String = Prefs.SRC_MINIMAL,
    val dynamicBg: Boolean = true,
    val hasCustomNotes: Boolean = false,
    val hasCustomTrack: Boolean = false,
    val hasCustomEffects: Boolean = false,
    val hasCustomBg: Boolean = false,
    val createdAt: Long = 0L,
)

enum class SkinSlot(val dirName: String, val label: String) {
    NOTES("notes", "音符"),
    TRACK("track", "轨道与判定线"),
    EFFECTS("effects", "蛇与打击特效"),
    BG("bg", "游戏背景"),
}

data class SlotOption(
    val sourceId: String,
    val label: String,
)

internal object ThemeManager {

    private const val TAG = "ArcSkinThemes"
    private const val DIR_THEMES = "themes"
    private const val FILE_INDEX = "themes.json"
    private const val MAX_IMPORT_BYTES = 64L * 1024L * 1024L

    val BUILTIN_MINIMAL = SkinTheme(
        id = Prefs.SRC_MINIMAL,
        name = "简约",
        description = "冰白发光音符、深蓝通透轨道、紧凑高亮扩散光环打击特效、GPU 实时动态深空星空背景",
        author = "ArcSkin 内置",
        builtIn = true,
        notesSrc = Prefs.SRC_MINIMAL,
        trackSrc = Prefs.SRC_MINIMAL,
        effectsSrc = Prefs.SRC_MINIMAL,
        bgSrc = Prefs.SRC_MINIMAL,
        dynamicBg = true,
    )

    val BUILTIN_OFFICIAL_DARK = SkinTheme(
        id = Prefs.SRC_OFFICIAL_DARK,
        name = "官方全暗",
        description = "全官方 Conflict 暗侧主题：所有浅色音符、轨道、打击粒子与浅色曲绘背景自动切换为官方深色暗侧版本",
        author = "ArcSkin 内置",
        builtIn = true,
        notesSrc = Prefs.SRC_OFFICIAL_DARK,
        trackSrc = Prefs.SRC_OFFICIAL_DARK,
        effectsSrc = Prefs.SRC_OFFICIAL_DARK,
        bgSrc = Prefs.SRC_OFFICIAL_DARK,
        dynamicBg = false,
    )

    val BUILTIN_OFFICIAL_LIGHT = SkinTheme(
        id = Prefs.SRC_OFFICIAL_LIGHT,
        name = "官方全亮",
        description = "全官方 Light 亮侧主题：所有深色音符、暗侧轨道、打击粒子与暗侧曲绘背景自动切换为官方浅色亮侧版本",
        author = "ArcSkin 内置",
        builtIn = true,
        notesSrc = Prefs.SRC_OFFICIAL_LIGHT,
        trackSrc = Prefs.SRC_OFFICIAL_LIGHT,
        effectsSrc = Prefs.SRC_OFFICIAL_LIGHT,
        bgSrc = Prefs.SRC_OFFICIAL_LIGHT,
        dynamicBg = false,
    )

    val BUILTINS: List<SkinTheme> = listOf(BUILTIN_MINIMAL, BUILTIN_OFFICIAL_DARK, BUILTIN_OFFICIAL_LIGHT)

    fun themesRoot(ctx: Context): File = File(ctx.filesDir, DIR_THEMES).apply { mkdirs() }

    fun themeDir(ctx: Context, themeId: String): File = File(themesRoot(ctx), sanitizeId(themeId))

    fun loadAllThemes(ctx: Context): List<SkinTheme> {
        val user = loadUserThemes(ctx)
        return BUILTINS + user
    }

    fun loadUserThemes(ctx: Context): List<SkinTheme> {
        val indexFile = File(themesRoot(ctx), FILE_INDEX)
        if (!indexFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(indexFile.readText(StandardCharsets.UTF_8))
            val out = ArrayList<SkinTheme>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                if (id.isEmpty() || id == Prefs.SRC_MINIMAL ||
                    id == Prefs.SRC_OFFICIAL_DARK || id == Prefs.SRC_OFFICIAL_LIGHT
                ) continue
                val dir = themeDir(ctx, id)
                out += SkinTheme(
                    id = id,
                    name = o.optString("name", id),
                    description = o.optString("description", ""),
                    author = o.optString("author", "自定义"),
                    builtIn = false,
                    notesSrc = o.optString("notesSrc", Prefs.SRC_MINIMAL),
                    trackSrc = o.optString("trackSrc", Prefs.SRC_MINIMAL),
                    effectsSrc = o.optString("effectsSrc", Prefs.SRC_MINIMAL),
                    bgSrc = o.optString("bgSrc", Prefs.SRC_MINIMAL),
                    dynamicBg = o.optBoolean("dynamicBg", false),
                    hasCustomNotes = dirHasFiles(File(dir, "notes")),
                    hasCustomTrack = dirHasFiles(File(dir, "track")),
                    hasCustomEffects = dirHasFiles(File(dir, "effects")),
                    hasCustomBg = dirHasFiles(File(dir, "bg")),
                    createdAt = o.optLong("createdAt", 0L),
                )
            }
            out
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to parse themes index", t)
            emptyList()
        }
    }

    private fun saveUserThemes(ctx: Context, themes: List<SkinTheme>) {
        val arr = JSONArray()
        for (t in themes) {
            if (t.builtIn) continue
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("description", t.description)
                    put("author", t.author)
                    put("notesSrc", t.notesSrc)
                    put("trackSrc", t.trackSrc)
                    put("effectsSrc", t.effectsSrc)
                    put("bgSrc", t.bgSrc)
                    put("dynamicBg", t.dynamicBg)
                    put("createdAt", t.createdAt)
                }
            )
        }
        File(themesRoot(ctx), FILE_INDEX).writeText(arr.toString(2), StandardCharsets.UTF_8)
    }

    fun saveCurrentAsTheme(
        ctx: Context,
        name: String,
        description: String,
        notesSrc: String,
        trackSrc: String,
        effectsSrc: String,
        bgSrc: String,
        dynamicBg: Boolean,
    ): SkinTheme {
        val cleanName = name.trim().ifEmpty { "自定义混搭" }
        val id = "u_" + System.currentTimeMillis().toString(36)
        val item = SkinTheme(
            id = id,
            name = cleanName,
            description = description.trim().ifEmpty {
                buildAutoSummary(notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg, loadAllThemes(ctx))
            },
            author = "本地保存",
            builtIn = false,
            notesSrc = notesSrc,
            trackSrc = trackSrc,
            effectsSrc = effectsSrc,
            bgSrc = bgSrc,
            dynamicBg = dynamicBg,
            createdAt = System.currentTimeMillis(),
        )
        val updated = loadUserThemes(ctx).toMutableList().apply { add(0, item) }
        saveUserThemes(ctx, updated)
        return item
    }

    fun deleteTheme(ctx: Context, themeId: String): Boolean {
        if (themeId == Prefs.SRC_MINIMAL ||
            themeId == Prefs.SRC_OFFICIAL_DARK ||
            themeId == Prefs.SRC_OFFICIAL_LIGHT
        ) return false
        val list = loadUserThemes(ctx).toMutableList()
        val removed = list.removeAll { it.id == themeId }
        if (!removed) return false
        saveUserThemes(ctx, list)
        runCatching { themeDir(ctx, themeId).deleteRecursively() }
        return true
    }

    fun findMatchingTheme(
        themes: List<SkinTheme>,
        notesSrc: String,
        trackSrc: String,
        effectsSrc: String,
        bgSrc: String,
        dynamicBg: Boolean,
    ): SkinTheme? {
        return themes.firstOrNull { t ->
            t.notesSrc == notesSrc &&
                t.trackSrc == trackSrc &&
                t.effectsSrc == effectsSrc &&
                t.bgSrc == bgSrc &&
                (bgSrc != Prefs.SRC_MINIMAL || t.dynamicBg == dynamicBg)
        }
    }

    fun slotOptions(slot: SkinSlot, themes: List<SkinTheme>): List<SlotOption> {
        val opts = mutableListOf(
            SlotOption(Prefs.SRC_MINIMAL, "简约（内置）"),
            SlotOption(Prefs.SRC_OFFICIAL_DARK, "官方全暗（Conflict 侧）"),
            SlotOption(Prefs.SRC_OFFICIAL_LIGHT, "官方全亮（Light 侧）"),
            SlotOption(Prefs.SRC_VANILLA, "原版（不替换）"),
        )
        for (t in themes) {
            if (t.builtIn) continue
            val hasSlot = when (slot) {
                SkinSlot.NOTES -> t.hasCustomNotes
                SkinSlot.TRACK -> t.hasCustomTrack
                SkinSlot.EFFECTS -> t.hasCustomEffects
                SkinSlot.BG -> t.hasCustomBg
            }
            if (hasSlot) {
                opts += SlotOption(Prefs.SRC_CUSTOM_PREFIX + t.id, "${t.name}（导入）")
            }
        }
        return opts
    }

    fun sourceDisplayName(src: String, themes: List<SkinTheme>): String {
        return when {
            src == Prefs.SRC_MINIMAL -> "简约"
            src == Prefs.SRC_OFFICIAL_DARK -> "官方全暗"
            src == Prefs.SRC_OFFICIAL_LIGHT -> "官方全亮"
            src == Prefs.SRC_VANILLA -> "原版"
            src.startsWith(Prefs.SRC_CUSTOM_PREFIX) -> {
                val id = src.removePrefix(Prefs.SRC_CUSTOM_PREFIX)
                themes.firstOrNull { it.id == id }?.name ?: "自定义($id)"
            }
            else -> src
        }
    }

    fun buildAutoSummary(
        notesSrc: String,
        trackSrc: String,
        effectsSrc: String,
        bgSrc: String,
        dynamicBg: Boolean,
        themes: List<SkinTheme>,
    ): String {
        val bgName = sourceDisplayName(bgSrc, themes) +
            if (bgSrc == Prefs.SRC_MINIMAL && dynamicBg) "·动态" else ""
        return "音符:${sourceDisplayName(notesSrc, themes)} / " +
            "轨道:${sourceDisplayName(trackSrc, themes)} / " +
            "特效:${sourceDisplayName(effectsSrc, themes)} / " +
            "背景:$bgName"
    }

    /**
     * Exports a theme (mix config + any referenced custom slot textures) as a portable
     * .arcskin (ZIP) archive via SAF.
     */
    fun exportThemeToUri(ctx: Context, theme: SkinTheme, uri: Uri): Result<Int> = runCatching {
        val outStream = ctx.contentResolver.openOutputStream(uri)
            ?: error("无法打开导出目标文件")
        var fileCount = 0

        fun packSlot(zos: ZipOutputStream, slot: SkinSlot, src: String): String {
            if (!src.startsWith(Prefs.SRC_CUSTOM_PREFIX)) return src
            val srcId = src.removePrefix(Prefs.SRC_CUSTOM_PREFIX)
            val srcDir = File(themeDir(ctx, srcId), slot.dirName)
            if (!srcDir.isDirectory) return Prefs.SRC_VANILLA
            val basePrefix = slot.dirName + "/"
            srcDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(srcDir).invariantSeparatorsPath
                if (rel.isEmpty() || rel.contains("..")) return@forEach
                zos.putNextEntry(ZipEntry(basePrefix + rel))
                FileInputStream(f).use { it.copyTo(zos) }
                zos.closeEntry()
                fileCount++
            }
            return "custom"
        }

        ZipOutputStream(BufferedOutputStream(outStream)).use { zos ->
            val packedNotes = packSlot(zos, SkinSlot.NOTES, theme.notesSrc)
            val packedTrack = packSlot(zos, SkinSlot.TRACK, theme.trackSrc)
            val packedEffects = packSlot(zos, SkinSlot.EFFECTS, theme.effectsSrc)
            val packedBg = packSlot(zos, SkinSlot.BG, theme.bgSrc)

            val meta = JSONObject().apply {
                put("format", 1)
                put("name", theme.name)
                put("description", theme.description)
                put("author", theme.author.ifEmpty { "ArcSkin" })
                put("notes", packedNotes)
                put("track", packedTrack)
                put("effects", packedEffects)
                put("bg", packedBg)
                put("dynamicBg", theme.dynamicBg)
            }
            zos.putNextEntry(ZipEntry("theme.json"))
            zos.write(meta.toString(2).toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            val readme = buildString {
                appendLine("ArcSkin Theme Package (.arcskin / .zip)")
                appendLine("=======================================")
                appendLine("Optional texture folders inside this ZIP:")
                appendLine("  notes/img/note.png, note_dark.png, note_hold*.png")
                appendLine("  notes/models/tap_l.png, tap_d.png")
                appendLine("  track/img/track*.png, track_critical_*.png, air_input.png, lane_hit.png")
                appendLine("  effects/particle/note_light.png, note_conflict.png, note_sfx.png, particle_arc.png")
                appendLine("  effects/img/hit_pure.png, hit_far.png, hit_lost.png, arc_body*.png, arc_cap.png")
                appendLine("  bg/bg_custom.jpg (or .png, 4:3 1920x1440 recommended), bg/bg_clear.png (optional)")
            }
            zos.putNextEntry(ZipEntry("README.txt"))
            zos.write(readme.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        fileCount
    }

    /**
     * Imports a .arcskin / .zip theme package. Supports both ArcSkin theme.json bundles
     * and raw texture-pack ZIPs (auto-classifying img/, models/, particle/, bg/).
     */
    fun importThemeFromUri(ctx: Context, uri: Uri): Result<SkinTheme> = runCatching {
        val rawName = queryDisplayName(ctx, uri)
            ?.substringBeforeLast('.')
            ?.trim()
            ?.take(32)
            .orEmpty()
            .ifEmpty { "导入主题" }

        val id = "imp_" + System.currentTimeMillis().toString(36)
        val destDir = themeDir(ctx, id)
        destDir.mkdirs()

        var metaJson: JSONObject? = null
        var totalBytes = 0L
        var extractedFiles = 0

        try {
            val ins = ctx.contentResolver.openInputStream(uri)
                ?: error("无法读取所选文件")
            ZipInputStream(BufferedInputStream(ins)).use { zis ->
                val buf = ByteArray(16384)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    val norm = normalizeZipPath(entry.name)
                    if (norm.isEmpty()) {
                        zis.closeEntry()
                        continue
                    }
                    if (norm.equals("theme.json", ignoreCase = true) ||
                        norm.endsWith("/theme.json", ignoreCase = true)
                    ) {
                        val bytes = zis.readBytes()
                        metaJson = runCatching {
                            JSONObject(String(bytes, StandardCharsets.UTF_8))
                        }.getOrNull()
                        zis.closeEntry()
                        continue
                    }

                    val mappedRel = mapImportedAssetPath(norm)
                    if (mappedRel == null) {
                        zis.closeEntry()
                        continue
                    }

                    val outFile = File(destDir, mappedRel)
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            totalBytes += r
                            if (totalBytes > MAX_IMPORT_BYTES) {
                                error("主题包解压体积超过 64 MB 限制")
                            }
                            fos.write(buf, 0, r)
                        }
                    }
                    extractedFiles++
                    zis.closeEntry()
                }
            }

            if (metaJson == null && extractedFiles == 0) {
                error("未在压缩包中找到 theme.json 或可识别的贴图资源")
            }

            val hasNotes = dirHasFiles(File(destDir, "notes"))
            val hasTrack = dirHasFiles(File(destDir, "track"))
            val hasEffects = dirHasFiles(File(destDir, "effects"))
            val hasBg = dirHasFiles(File(destDir, "bg"))

            val customTag = Prefs.SRC_CUSTOM_PREFIX + id
            fun resolveSlot(key: String, hasCustom: Boolean): String {
                val fromJson = metaJson?.optString(key, "")?.trim().orEmpty()
                return when {
                    hasCustom && (fromJson.isEmpty() || fromJson == "custom" || fromJson.startsWith(Prefs.SRC_CUSTOM_PREFIX)) -> customTag
                    fromJson == Prefs.SRC_MINIMAL || fromJson == Prefs.SRC_OFFICIAL_DARK ||
                        fromJson == Prefs.SRC_OFFICIAL_LIGHT || fromJson == Prefs.SRC_VANILLA -> fromJson
                    hasCustom -> customTag
                    else -> Prefs.SRC_VANILLA
                }
            }

            val notesSrc = resolveSlot("notes", hasNotes)
            val trackSrc = resolveSlot("track", hasTrack)
            val effectsSrc = resolveSlot("effects", hasEffects)
            val bgSrc = resolveSlot("bg", hasBg)
            val dynamicBg = metaJson?.optBoolean("dynamicBg", bgSrc == Prefs.SRC_MINIMAL)
                ?: (bgSrc == Prefs.SRC_MINIMAL)

            val name = metaJson?.optString("name", "")?.trim().orEmpty().ifEmpty { rawName }
            val author = metaJson?.optString("author", "")?.trim().orEmpty().ifEmpty { "外部导入" }
            val desc = metaJson?.optString("description", "")?.trim().orEmpty().ifEmpty {
                val parts = buildList {
                    if (hasNotes) add("音符")
                    if (hasTrack) add("轨道")
                    if (hasEffects) add("打击特效")
                    if (hasBg) add("背景")
                }
                if (parts.isNotEmpty()) {
                    "已导入自定义资源：${parts.joinToString("、")}（共 $extractedFiles 个文件）"
                } else {
                    buildAutoSummary(notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg, loadAllThemes(ctx))
                }
            }

            val imported = SkinTheme(
                id = id,
                name = name,
                description = desc,
                author = author,
                builtIn = false,
                notesSrc = notesSrc,
                trackSrc = trackSrc,
                effectsSrc = effectsSrc,
                bgSrc = bgSrc,
                dynamicBg = dynamicBg,
                hasCustomNotes = hasNotes,
                hasCustomTrack = hasTrack,
                hasCustomEffects = hasEffects,
                hasCustomBg = hasBg,
                createdAt = System.currentTimeMillis(),
            )

            val list = loadUserThemes(ctx).toMutableList().apply { add(0, imported) }
            saveUserThemes(ctx, list)
            imported
        } catch (t: Throwable) {
            runCatching { destDir.deleteRecursively() }
            throw t
        }
    }

    private fun normalizeZipPath(raw: String): String {
        var s = raw.replace('\\', '/').trimStart('/')
        while (s.startsWith("./")) s = s.substring(2)
        if (s.isEmpty() || s.contains("..") || s.startsWith("__MACOSX/")) return ""
        return s
    }

    /**
     * Maps any valid ZIP entry into our canonical per-slot layout:
     *   notes/..., track/..., effects/..., bg/...
     */
    private fun mapImportedAssetPath(norm: String): String? {
        val lower = norm.lowercase(Locale.ROOT)
        val extOk = lower.endsWith(".png") || lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") || lower.endsWith(".plist")
        if (!extOk) return null

        // Strip optional single top-level wrapper folder (e.g. "MyTheme/notes/img/note.png")
        val path = stripSingleWrapper(norm)
        val lp = path.lowercase(Locale.ROOT)

        // 1. Already organized by ArcSkin slot folders
        if (lp.startsWith("notes/") || lp.startsWith("track/") || lp.startsWith("effects/")) {
            return path
        }
        if (lp.startsWith("bg/")) {
            val fname = lp.substringAfterLast('/')
            return when {
                fname.contains("clear") && lp.endsWith(".png") -> "bg/bg_clear.png"
                lp.endsWith(".png") -> "bg/bg_custom.png"
                lp.endsWith(".jpg") || lp.endsWith(".jpeg") -> "bg/bg_custom.jpg"
                else -> null
            }
        }

        // 2. Raw Arcaea asset layout (assets/img/... or img/... or particle/... or models/...)
        val rel = if (lp.startsWith("assets/")) path.substring(7) else path
        val lr = rel.lowercase(Locale.ROOT)
        return when {
            lr.startsWith("models/") -> "notes/$rel"
            lr.startsWith("particle/") -> "effects/$rel"
            lr.startsWith("img/bg/") -> {
                if (lr.contains("clear") && lr.endsWith(".png")) "bg/bg_clear.png"
                else if (lr.endsWith(".png")) "bg/bg_custom.png"
                else "bg/bg_custom.jpg"
            }
            lr.startsWith("img/note") -> "notes/$rel"
            lr.startsWith("img/track") || lr.startsWith("img/lane_hit") ||
                lr.startsWith("img/air_input") || lr.startsWith("img/1080/air_input") ||
                lr.startsWith("img/skylabel") || lr.startsWith("img/1080/skylabel") ||
                lr.startsWith("img/bg_glow") -> "track/$rel"
            lr.startsWith("img/hit_") || lr.startsWith("img/arc_") ||
                lr.startsWith("img/1080/arc_") || lr.startsWith("img/height_indicator") ||
                lr.startsWith("img/ingame") || lr.startsWith("img/touch_effect") -> "effects/$rel"
            // Single root background image like "bg.jpg" / "background.png"
            !lr.contains('/') && (lr.startsWith("bg") || lr.startsWith("background")) -> {
                if (lr.endsWith(".png")) "bg/bg_custom.png" else "bg/bg_custom.jpg"
            }
            else -> null
        }
    }

    private fun stripSingleWrapper(p: String): String {
        val parts = p.split('/')
        if (parts.size >= 2) {
            val second = parts[1].lowercase(Locale.ROOT)
            if (second in setOf("notes", "track", "effects", "bg", "img", "models", "particle", "assets")) {
                val first = parts[0].lowercase(Locale.ROOT)
                if (first !in setOf("notes", "track", "effects", "bg", "img", "models", "particle", "assets")) {
                    return parts.drop(1).joinToString("/")
                }
            }
        }
        return p
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun dirHasFiles(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return dir.walkTopDown().any { it.isFile }
    }

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifEmpty { "custom" }
}
