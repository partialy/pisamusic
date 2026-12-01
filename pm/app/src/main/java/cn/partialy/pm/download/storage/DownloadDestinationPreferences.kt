package cn.partialy.pm.download.storage

import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.net.Uri
import cn.partialy.pm.utils.DownloadPathManager
import java.io.File

/** A tree grant stays valid for old songs even after selecting another destination. */
object DownloadDestinationPreferences {
    fun treePicker(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    }

    fun legacy(context: Context): DownloadDestination.LegacyFile {
        val file = File(DownloadPathManager.getDownloadPath(context))
        require(file.isAbsolute) { "历史下载目录无效，请选择自定义目录" }
        return DownloadDestination.LegacyFile(file.canonicalPath)
    }

    fun label(destination: DownloadDestination): String = when (destination) {
        DownloadDestination.MediaStoreDefault -> "自动（推荐）"
        is DownloadDestination.SafTree -> "自定义目录"
        is DownloadDestination.LegacyFile -> "兼容模式"
    }

    fun sameTarget(a: DownloadDestination, b: DownloadDestination): Boolean = when {
        a is DownloadDestination.SafTree && b is DownloadDestination.SafTree -> a.treeUri == b.treeUri
        a is DownloadDestination.LegacyFile && b is DownloadDestination.LegacyFile ->
            runCatching { File(a.directory).canonicalFile == File(b.directory).canonicalFile }.getOrDefault(a.directory == b.directory)
        else -> a == b
    }

    /** Actual picker flags, not inferred filesystem paths. */
    fun authorize(context: Context, uri: Uri, flags: Int): DownloadDestination.SafTree {
        require(DocumentsContract.isTreeUri(uri))
        return DownloadStorageRegistry(context).authorizeTree(uri, flags)
    }
}
