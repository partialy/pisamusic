package cn.partialy.pm.download.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.FileNotFoundException

internal class SafDownloadBackend(context: Context, override val destination: DownloadDestination.SafTree) : DownloadStorageBackend {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val treeUri = Uri.parse(destination.treeUri)

    private fun hasGrant() = resolver.persistedUriPermissions.any {
        it.uri == treeUri && it.isReadPermission && it.isWritePermission
    }

    private fun root(): DocumentFile {
        require(DocumentsContract.isTreeUri(treeUri)) { "无效的文件夹授权" }
        if (!hasGrant()) throw SecurityException("需要重新授权下载文件夹")
        return checkNotNull(DocumentFile.fromTreeUri(app, treeUri)) { "无法打开下载文件夹" }
    }

    override fun checkDirectory() {
        val root = root()
        check(root.isDirectory && root.canRead() && root.canWrite()) { "下载文件夹不可读写" }
    }

    override fun listNames(): Set<String> {
        checkDirectory()
        return root().listFiles().mapNotNull { it.name }.toSet()
    }

    private fun uri(ref: DownloadArtifactRef): Uri {
        require(ref.kind == DownloadArtifactKind.SAF_DOCUMENT)
        val uri = Uri.parse(ref.reference)
        require(uri.scheme == "content" && uri.authority == treeUri.authority &&
            DocumentsContract.isDocumentUri(app, uri) &&
            DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getTreeDocumentId(treeUri)) { "文档引用不属于授权目录" }
        if (!hasGrant()) throw SecurityException("需要重新授权下载文件夹")
        return uri
    }

    override fun create(name: String, mimeType: String): DownloadArtifactRef {
        checkDirectory()
        DownloadStorageNames.requireSafe(name)
        val parent = root().uri
        val created = checkNotNull(DocumentsContract.createDocument(resolver, parent, mimeType, name)) { "无法创建下载文件" }
        return DownloadArtifactRef(DownloadArtifactKind.SAF_DOCUMENT, created.toString(), name, mimeType)
    }

    override fun openInput(ref: DownloadArtifactRef) =
        resolver.openInputStream(uri(ref)) ?: throw FileNotFoundException("无法读取下载文件")

    override fun openOutput(ref: DownloadArtifactRef) =
        resolver.openOutputStream(uri(ref), "wt") ?: throw FileNotFoundException("无法写入下载文件")

    override fun stat(ref: DownloadArtifactRef): DownloadArtifactStat = try {
        val target = uri(ref)
        val directory = root()
        check(directory.isDirectory && directory.canRead()) { "存储目录暂不可用" }
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE)
        val result = resolver.query(target, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) {
                // Only the system's local external-storage provider offers a reliable direct-directory listing.
                val local = treeUri.authority == "com.android.externalstorage.documents"
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                val absent = local && resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { child ->
                    val id = DocumentsContract.getDocumentId(target)
                    var found = false
                    while (child.moveToNext()) if (child.getString(0) == id) found = true
                    !found
                } == true
                DownloadArtifactStat(if (absent) DownloadArtifactAvailability.MISSING else DownloadArtifactAvailability.UNKNOWN)
            }
            else DownloadArtifactStat(DownloadArtifactAvailability.AVAILABLE,
                if (cursor.isNull(1)) null else cursor.getLong(1), cursor.getString(0))
        } ?: DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
        if (result.availability == DownloadArtifactAvailability.AVAILABLE) openInput(ref).use { }
        result
    } catch (_: SecurityException) {
        DownloadArtifactStat(DownloadArtifactAvailability.PERMISSION_REQUIRED)
    } catch (_: Exception) {
        DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
    }

    override fun publish(ref: DownloadArtifactRef, finalName: String): DownloadArtifactRef {
        DownloadStorageNames.requireSafe(finalName)
        val oldUri = uri(ref)
        val current = stat(ref)
        if (current.displayName == finalName) return ref.copy(displayName = finalName)
        check(finalName !in listNames()) { "目标文件已存在" }
        val renamed = checkNotNull(DocumentsContract.renameDocument(resolver, oldUri, finalName)) { "当前文件夹不支持重命名" }
        // Return the new URI before querying it; caller persists the rename result first.
        return ref.copy(reference = renamed.toString(), displayName = finalName)
    }

    override fun delete(ref: DownloadArtifactRef): Boolean = DocumentsContract.deleteDocument(resolver, uri(ref))
}
