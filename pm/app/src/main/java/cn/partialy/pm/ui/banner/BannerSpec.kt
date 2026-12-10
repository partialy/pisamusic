package cn.partialy.pm.ui.banner

enum class BannerPriority { LOW, NORMAL, HIGH }
enum class BannerDismissReason { SWIPE, CLICK, TIMEOUT, PROGRAMMATIC, HOST_DESTROYED }

data class BannerSpec(
    val id: String,
    val title: CharSequence,
    val content: CharSequence,
    val badgeCount: Int = 0,
    val durationMs: Long? = null,
    val priority: BannerPriority = BannerPriority.NORMAL,
    val swipeDismissible: Boolean = true,
    val dismissOnClick: Boolean = true,
) {
    init { require(id.isNotBlank()); require(durationMs == null || durationMs > 0) }
}

interface BannerHandle {
    fun update(spec: BannerSpec)
    fun dismiss()
    fun isShowing(): Boolean
}
