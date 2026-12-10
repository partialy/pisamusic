package cn.partialy.pm.listening

data class ListeningTrack(
    val source: String,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val trackDurationMs: Long?,
    val coverUrl: String? = null,
)

data class ListeningFragment(
    val eventId: String,
    val playSessionId: String,
    val source: String,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val trackDurationMs: Long?,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val activeDurationMs: Long,
    val terminalReason: String?,
    val coverUrl: String? = null,
)

data class ListeningBatchRequest(
    val schemaVersion: Int = 1,
    val platform: String = "android",
    val fragments: List<ListeningFragment>,
)

data class ListeningLevel(
    val level: Int,
    val minMinutes: Long,
    val maxMinutes: Long?,
)

data class ListeningSummary(
    val totalMs: Long,
    val totalMinutes: Long,
    val level: ListeningLevel,
)

data class ListeningBatchResult(
    val accepted: List<String> = emptyList(),
    val duplicate: List<String> = emptyList(),
    val rejected: List<ListeningRejected> = emptyList(),
    val summary: ListeningSummary?,
    val serverTimeMs: Long?,
)

data class ListeningBatchResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: ListeningBatchResult,
)

data class ListeningRejected(
    val eventId: String,
    val reason: String,
)

data class ListeningSummaryResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: ListeningSummary,
)

data class ListeningTrackStatDto(
    val source: String = "",
    val songId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long? = null,
    val listenedMs: Long = 0L,
    val playCount: Int = 0,
    val completedCount: Int = 0,
    val firstListenedAt: Long = 0L,
    val lastListenedAt: Long = 0L,
    val coverUrl: String? = null,
)

data class ListeningTracksPage(
    val list: List<ListeningTrackStatDto> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
)

data class ListeningTracksResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: ListeningTracksPage? = null,
)

data class ListeningInsightsOverviewDto(
    val trackCount: Int = 0,
    val totalPlays: Int = 0,
    val totalCompleted: Int = 0,
    val completionRate: Int = 0,
    val topArtist: String? = null,
    val topTrack: ListeningTrackStatDto? = null,
    val periodTotalMs: Long = 0L,
    val dailyAvgMinutes: Int = 0,
)

data class ListeningDailyPointDto(
    val dayKey: String = "",
    val listenedMs: Long = 0L,
    val minutes: Int = 0,
)

data class ListeningTimeSlotDto(
    val key: String = "",
    val listenedMs: Long = 0L,
    val minutes: Int = 0,
    val ratio: Double = 0.0,
)

data class ListeningTimeSlotsDto(
    val peakHour: Int? = null,
    val peakSlot: String? = null,
    val slots: List<ListeningTimeSlotDto> = emptyList(),
)

data class ListeningPlatformStatsDto(
    val androidMs: Long = 0L,
    val desktopMs: Long = 0L,
    val androidRatio: Double = 0.0,
    val desktopRatio: Double = 0.0,
)

data class ListeningSourceShareDto(
    val source: String = "",
    val listenedMs: Long = 0L,
    val ratio: Double = 0.0,
)

data class ListeningInsightsDto(
    val days: Int = 7,
    val summary: ListeningSummary? = null,
    val overview: ListeningInsightsOverviewDto = ListeningInsightsOverviewDto(),
    val dailyTrend: List<ListeningDailyPointDto> = emptyList(),
    val timeSlots: ListeningTimeSlotsDto = ListeningTimeSlotsDto(),
    val platforms: ListeningPlatformStatsDto = ListeningPlatformStatsDto(),
    val sources: List<ListeningSourceShareDto> = emptyList(),
)

data class ListeningInsightsResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: ListeningInsightsDto? = null,
)

data class ListeningCheckpoint(
    val accountId: String,
    val deviceId: String,
    val playSessionId: String,
    val track: ListeningTrack,
    val startedAtMs: Long,
    val lastCheckpointAtMs: Long,
    val lastMonotonicMs: Long,
    val activeElapsedMs: Long,
)

data class PendingListeningFragment(
    val eventId: String,
    val accountId: String,
    val deviceId: String,
    val fragment: ListeningFragment,
)

fun ListeningSummary?.orEmpty(): ListeningSummary = this ?: ListeningSummary(
    totalMs = 0,
    totalMinutes = 0,
    level = ListeningLevel(level = 1, minMinutes = 0, maxMinutes = null),
)

fun formatListeningDuration(totalMinutes: Long): String {
    if (totalMinutes < 1000) return "${totalMinutes.coerceAtLeast(0)} 分钟"
    val hours = totalMinutes / 60.0
    val text = "%.1f".format(java.util.Locale.CHINA, hours).removeSuffix(".0")
    return "$text 小时"
}
