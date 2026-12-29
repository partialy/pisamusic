package cn.partialy.pm.localmedia

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.StructStat
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import java.io.File
import java.util.Locale

enum class LocalSourceTagState(val code: Int) {
    UNKNOWN(0), PRESENT(1), ABSENT(2), INVALID(3), UNREADABLE(4);
    companion object {
        fun fromCode(code: Int) = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

data class LocalSourceTag(
    val state: LocalSourceTagState = LocalSourceTagState.UNKNOWN,
    val source: SongType? = null,
    val songId: String? = null,
    val checkedAt: Long = 0,
    val signature: String? = null,
) {
    companion object {
        fun parse(raw: String?, checkedAt: Long = 0, signature: String? = null): LocalSourceTag {
            if (raw == null) return LocalSourceTag(LocalSourceTagState.ABSENT, checkedAt = checkedAt, signature = signature)
            val sourceName = raw.substringBefore(':').trim()
            val type = SongType.fromCanonicalSourceOrNull(sourceName)
                ?: SongType.entries.firstOrNull { it.name == sourceName.uppercase(Locale.ROOT) }
            val id = raw.substringAfter(':', "").trim()
            if (type == null || type == SongType.LOCAL || id.isEmpty() || id.length > 1024 || id.any { it.isISOControl() }) {
                return LocalSourceTag(LocalSourceTagState.INVALID, checkedAt = checkedAt, signature = signature)
            }
            return LocalSourceTag(LocalSourceTagState.PRESENT, type, id, checkedAt, signature)
        }
    }
}

internal object LocalFileSignature {
    fun fromStat(stat: StructStat): String? = if (stat.st_ino > 0 && stat.st_size > 0 && stat.st_mtime > 0)
        "${stat.st_dev}:${stat.st_ino}:${stat.st_size}:${stat.st_mtime}:${stat.st_ctime}" else null

    fun file(file: File): String? = runCatching { fromStat(Os.stat(file.absolutePath)) }.getOrNull()
    fun reference(context: Context, reference: String): String? = runCatching {
        if (reference.startsWith("content:")) {
            context.contentResolver.openFileDescriptor(Uri.parse(reference), "r")?.use {
                fromStat(Os.fstat(it.fileDescriptor))
            }
        } else {
            val path = if (reference.startsWith("file:")) Uri.parse(reference).path else reference
            path?.let { file(File(it)) }
        }
    }.getOrNull()
}
