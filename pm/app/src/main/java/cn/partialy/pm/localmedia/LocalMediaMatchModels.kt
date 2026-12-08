package cn.partialy.pm.localmedia

data class LocalMediaMatchOptions(val lyrics: Boolean = true, val covers: Boolean = true,
    val preferWord: Boolean = true, val refreshAuto: Boolean = false) {
    init { require(lyrics || covers) }
}

enum class LocalMediaJobState {
    QUEUED, RUNNING, WAITING_NETWORK, PAUSED, COMPLETED, PARTIAL_COMPLETED, CANCELLED;
    val active get() = this in setOf(QUEUED, RUNNING, WAITING_NETWORK, PAUSED)
    val runnable get() = active && this != PAUSED
}

enum class LocalMediaItemState {
    PENDING, RUNNING, WAITING_CONFIRMATION, SUCCESS, PARTIAL_SUCCESS, SKIPPED, FAILED, CANCELLED;
    val processed get() = this != PENDING && this != RUNNING
}

enum class LocalMediaResourceState {
    PENDING, SUCCESS, SKIPPED, FAILED, WAITING_CONFIRMATION;
    val done get() = this == SUCCESS || this == SKIPPED
}

data class LocalMediaMatchJob(val id: String, val scopeType: String, val scopeLabel: String,
    val options: LocalMediaMatchOptions, val state: LocalMediaJobState, val generation: Long,
    val total: Int, val createdAt: Long, val error: String? = null)

data class LocalMediaMatchItem(val jobId: String, val recordId: String, val songKey: String,
    val signature: String?, val state: LocalMediaItemState, val lyric: LocalMediaResourceState,
    val cover: LocalMediaResourceState, val attempt: Int, val nextRetryAt: Long?, val error: String?,
    val generation: Long)

data class LocalMediaJobProgress(val job: LocalMediaMatchJob, val counts: Map<LocalMediaItemState, Int>) {
    val processed get() = counts.filterKeys { it.processed }.values.sum()
    val running get() = counts[LocalMediaItemState.RUNNING] ?: 0
}

internal enum class LocalMediaDrainResult { DONE, CONTINUE, RETRY }

internal object LocalMediaTaskPolicy {
    const val MAX_RETRIES = 2
    const val CONCURRENCY = 3
    fun finalState(lyric: LocalMediaResourceState, cover: LocalMediaResourceState): LocalMediaItemState {
        val states = listOf(lyric, cover)
        if (LocalMediaResourceState.WAITING_CONFIRMATION in states) return LocalMediaItemState.WAITING_CONFIRMATION
        if (states.all { it.done }) return if (LocalMediaResourceState.SUCCESS in states)
            LocalMediaItemState.SUCCESS else LocalMediaItemState.SKIPPED
        if (LocalMediaResourceState.SUCCESS in states) return LocalMediaItemState.PARTIAL_SUCCESS
        return LocalMediaItemState.FAILED
    }
    fun retryAt(now: Long, attempt: Int, retryAfter: Long = 0): Long =
        now + maxOf(30_000L * (1L shl attempt.coerceIn(0, 4)), retryAfter.coerceAtLeast(0))
}
