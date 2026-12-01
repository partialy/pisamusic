package cn.partialy.pm.download.storage

enum class DownloadPublishState {
    INTENT, CREATED, WRITTEN, VERIFIED, PUBLISHING, PUBLISHED, COMMITTED, CLEANED, UNKNOWN,
}

data class DownloadPublishEntry(
    val taskId: String,
    val generation: Long,
    val artifactId: String,
    val destination: DownloadDestination,
    val state: DownloadPublishState,
    val temporaryName: String,
    val expectedName: String,
    val expectedSize: Long,
    val sha256: String,
    val ref: DownloadArtifactRef? = null,
    val cleanupPending: Boolean = false,
)

/** Each method returns only after a durable database write. */
interface DownloadSaveJournal {
    fun entries(taskId: String, generation: Long): List<DownloadPublishEntry>
    fun insertIntent(entry: DownloadPublishEntry)
    fun transition(previous: DownloadPublishEntry, next: DownloadPublishEntry)
}

object DownloadPublishTransitions {
    fun allows(from: DownloadPublishState, to: DownloadPublishState): Boolean = when (from) {
        DownloadPublishState.INTENT -> to in setOf(DownloadPublishState.CREATED, DownloadPublishState.UNKNOWN)
        DownloadPublishState.CREATED -> to in setOf(DownloadPublishState.WRITTEN, DownloadPublishState.UNKNOWN)
        DownloadPublishState.WRITTEN -> to in setOf(DownloadPublishState.VERIFIED, DownloadPublishState.UNKNOWN)
        DownloadPublishState.VERIFIED -> to in setOf(DownloadPublishState.PUBLISHING, DownloadPublishState.UNKNOWN)
        DownloadPublishState.PUBLISHING -> to in setOf(DownloadPublishState.PUBLISHED, DownloadPublishState.UNKNOWN)
        DownloadPublishState.PUBLISHED -> to in setOf(DownloadPublishState.COMMITTED, DownloadPublishState.UNKNOWN)
        DownloadPublishState.COMMITTED -> to == DownloadPublishState.CLEANED
        DownloadPublishState.CLEANED, DownloadPublishState.UNKNOWN -> false
    }
}
