package cn.partialy.pm.ui.player.font

import android.content.Context
import android.graphics.Typeface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

internal class LyricFontStore(private val context: Context) {
    val rootDir: File = File(context.filesDir, ROOT_DIR_REL).apply { mkdirs() }
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val installedFile = File(rootDir, "installed_fonts.json")
    private val catalogCacheFile = File(rootDir, "catalog_cache.json")

    fun readActiveFontId(): String = prefs.getString(KEY_ACTIVE_FONT_ID, "").orEmpty()

    fun writeActiveFontId(id: String) {
        prefs.edit().putString(KEY_ACTIVE_FONT_ID, id).apply()
    }

    fun fontDir(fontId: String): File = File(rootDir, sanitizeId(fontId))

    fun regularFile(record: InstalledLyricFontRecord): File = File(fontDir(record.id), record.regularFileName)

    fun boldFile(record: InstalledLyricFontRecord): File? =
        record.boldFileName?.takeIf { it.isNotBlank() }?.let { File(fontDir(record.id), it) }

    @Synchronized
    fun readInstalledRecords(): List<InstalledLyricFontRecord> {
        if (!installedFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(installedFile.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val regName = obj.optString("regularFileName").trim()
                    if (id.isEmpty() || regName.isEmpty()) continue
                    val source = runCatching {
                        LyricFontSource.valueOf(obj.optString("source", LyricFontSource.REMOTE.name))
                    }.getOrDefault(LyricFontSource.REMOTE)
                    val boldName = obj.optString("boldFileName").trim().takeIf { it.isNotEmpty() }
                    val record = InstalledLyricFontRecord(
                        id = id,
                        name = obj.optString("name", id),
                        author = obj.optString("author"),
                        license = obj.optString("license"),
                        description = obj.optString("description"),
                        previewText = obj.optString("previewText"),
                        source = source,
                        regularFileName = regName,
                        regularSha256 = obj.optString("regularSha256"),
                        regularSizeBytes = obj.optLong("regularSizeBytes", 0L),
                        boldFileName = boldName,
                        boldSha256 = obj.optString("boldSha256").trim().takeIf { it.isNotEmpty() },
                        boldSizeBytes = obj.optLong("boldSizeBytes", 0L),
                        installedAt = obj.optLong("installedAt", 0L),
                    )
                    if (regularFile(record).isFile) {
                        add(record)
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveInstalledRecord(record: InstalledLyricFontRecord) {
        val list = readInstalledRecords().filterNot { it.id == record.id }.toMutableList()
        list.add(0, record)
        writeInstalledRecords(list)
    }

    @Synchronized
    fun deleteInstalledRecord(fontId: String) {
        val list = readInstalledRecords().filterNot { it.id == fontId }
        writeInstalledRecords(list)
        runCatching {
            val dir = fontDir(fontId)
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    @Synchronized
    private fun writeInstalledRecords(list: List<InstalledLyricFontRecord>) {
        val arr = JSONArray()
        list.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("name", rec.name)
                    put("author", rec.author)
                    put("license", rec.license)
                    put("description", rec.description)
                    put("previewText", rec.previewText)
                    put("source", rec.source.name)
                    put("regularFileName", rec.regularFileName)
                    put("regularSha256", rec.regularSha256)
                    put("regularSizeBytes", rec.regularSizeBytes)
                    put("boldFileName", rec.boldFileName.orEmpty())
                    put("boldSha256", rec.boldSha256.orEmpty())
                    put("boldSizeBytes", rec.boldSizeBytes)
                    put("installedAt", rec.installedAt)
                },
            )
        }
        val tmp = File(rootDir, "installed_fonts.json.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(installedFile)) {
            installedFile.writeText(arr.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    @Synchronized
    fun readCatalogCache(): List<RemoteLyricFontDto> {
        if (!catalogCacheFile.isFile) return emptyList()
        return runCatching {
            decodeCatalogList(JSONArray(catalogCacheFile.readText(Charsets.UTF_8)))
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun writeCatalogCache(items: List<RemoteLyricFontDto>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("author", item.author)
                    put("license", item.license)
                    put("description", item.description)
                    put("previewText", item.previewText)
                    put("sortOrder", item.sortOrder)
                    put("updatedAt", item.updatedAt)
                    put("regular", encodeFontFile(item.regular))
                    item.bold?.let { put("bold", encodeFontFile(it)) }
                },
            )
        }
        runCatching {
            catalogCacheFile.writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    private fun encodeFontFile(file: RemoteLyricFontFile): JSONObject = JSONObject().apply {
        put("url", file.url)
        put("sha256", file.sha256)
        put("sizeBytes", file.sizeBytes)
        put("format", file.format)
    }

    private fun decodeFontFile(obj: JSONObject?): RemoteLyricFontFile? {
        if (obj == null) return null
        val url = obj.optString("url").trim()
        if (url.isEmpty()) return null
        return RemoteLyricFontFile(
            url = url,
            sha256 = obj.optString("sha256").trim(),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            format = obj.optString("format", "ttf").trim().lowercase(),
        )
    }

    private fun decodeCatalogList(arr: JSONArray): List<RemoteLyricFontDto> = buildList(arr.length()) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val reg = decodeFontFile(obj.optJSONObject("regular")) ?: continue
            if (id.isEmpty()) continue
            add(
                RemoteLyricFontDto(
                    id = id,
                    name = obj.optString("name", id),
                    author = obj.optString("author"),
                    license = obj.optString("license"),
                    description = obj.optString("description"),
                    previewText = obj.optString("previewText"),
                    sortOrder = obj.optInt("sortOrder", 0),
                    updatedAt = obj.optLong("updatedAt", 0L),
                    regular = reg,
                    bold = decodeFontFile(obj.optJSONObject("bold")),
                ),
            )
        }
    }

    companion object {
        const val ROOT_DIR_REL = "lyric_fonts"
        const val MAX_FONT_BYTES = 25L * 1024L * 1024L
        private const val PREFS_NAME = "pm_lyric_font_prefs"
        private const val KEY_ACTIVE_FONT_ID = "active_font_id"

        fun sanitizeId(raw: String): String =
            raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifEmpty { "font" }

        fun detectFontFormat(header: ByteArray): String? {
            if (header.size < 4) return null
            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            val b2 = header[2].toInt() and 0xFF
            val b3 = header[3].toInt() and 0xFF
            if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return "ttf"
            val tag = String(header, 0, 4, Charsets.US_ASCII)
            return when (tag) {
                "true" -> "ttf"
                "OTTO" -> "otf"
                else -> null
            }
        }

        fun detectFontFormat(file: File): String? {
            if (!file.isFile || file.length() < 4L) return null
            val buf = ByteArray(4)
            return runCatching {
                FileInputStream(file).use { input ->
                    val read = input.read(buf)
                    if (read < 4) null else detectFontFormat(buf)
                }
            }.getOrNull()
        }

        fun computeSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun verifyDecodableTypeface(file: File): Boolean = runCatching {
            Typeface.createFromFile(file) != null
        }.getOrDefault(false)
    }
}
