package cn.partialy.pm.download.storage

import java.io.InputStream
import java.io.OutputStream

/** Blocking I/O: call from Dispatchers.IO. Mutation methods are for journal-owned artifacts only. */
interface DownloadStorageBackend {
    val destination: DownloadDestination
    fun checkDirectory()
    fun listNames(): Set<String>
    fun create(name: String, mimeType: String): DownloadArtifactRef
    fun openInput(ref: DownloadArtifactRef): InputStream
    fun openOutput(ref: DownloadArtifactRef): OutputStream
    fun stat(ref: DownloadArtifactRef): DownloadArtifactStat
    /** May return a different URI or name. Caller must persist the returned reference. */
    fun publish(ref: DownloadArtifactRef, finalName: String): DownloadArtifactRef
    /** Return only a proven, already published object with the same durable identity. */
    fun recoverPublished(ref: DownloadArtifactRef, finalName: String): DownloadArtifactRef? = null
    fun delete(ref: DownloadArtifactRef): Boolean
}
