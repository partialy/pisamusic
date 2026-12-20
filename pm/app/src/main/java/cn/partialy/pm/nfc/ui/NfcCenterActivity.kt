package cn.partialy.pm.nfc.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.nfc.NfcAdapter
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import cn.partialy.pm.R
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.SubSettingsActivity
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.roundToInt

@AndroidEntryPoint
class NfcCenterActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence = "NFC 音乐贴纸"
    private var infoDialog: BottomSheetDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openPendingWrite(intent)
    }

    override fun onDestroy() {
        infoDialog?.dismiss()
        infoDialog = null
        super.onDestroy()
    }

    override fun onConfigureToolbar(toolbar: MaterialToolbar) {
        val density = resources.displayMetrics.density
        val sizePx = (44f * density).roundToInt()
        val padPx = (10f * density).roundToInt()
        val marginEndPx = (8f * density).roundToInt()
        val rippleAttr = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, rippleAttr, true)
        val tintColor = MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface)
        val button = ImageButton(this).apply {
            layoutParams = Toolbar.LayoutParams(sizePx, sizePx, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = marginEndPx
            }
            setBackgroundResource(rippleAttr.resourceId)
            setPadding(padPx, padPx, padPx, padPx)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(R.drawable.ic_detail_24)
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(tintColor))
            contentDescription = NFC_INTRO_TITLE
            setOnClickListener { showIntroSheet() }
        }
        toolbar.addView(button)
    }

    private fun showIntroSheet() {
        if (isFinishing || isDestroyed) return
        infoDialog?.dismiss()
        infoDialog = PmBottomSheet.showInfoSheet(
            activity = this,
            title = NFC_INTRO_TITLE,
            message = NFC_INTRO_CONTENT,
            onDismiss = { infoDialog = null },
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openPendingWrite(intent)
    }

    private fun openPendingWrite(intent: Intent) {
        val raw = intent.getStringExtra(NfcUiLauncher.EXTRA_TARGET_URI) ?: return
        val title = intent.getStringExtra(NfcUiLauncher.EXTRA_TARGET_TITLE).orEmpty()
        val subtitle = intent.getStringExtra(NfcUiLauncher.EXTRA_TARGET_SUBTITLE).orEmpty()
        // Consume once; recreating the center must not reopen the writer.
        intent.removeExtra(NfcUiLauncher.EXTRA_TARGET_URI)
        intent.removeExtra(NfcUiLauncher.EXTRA_TARGET_TITLE)
        intent.removeExtra(NfcUiLauncher.EXTRA_TARGET_SUBTITLE)
        NfcActionProtocol.parse(raw)?.let { NfcUiLauncher.openWriter(this, it, title, subtitle) }
    }

    override fun createRefreshedHeaderView(parent: ViewGroup): View =
        layoutInflater.inflate(R.layout.view_nfc_center_header_refreshed, parent, false)

    override fun bindRefreshedHeaderView(view: View) {
        val adapter = NfcAdapter.getDefaultAdapter(this)
        val card = view.findViewById<View>(R.id.nfcHeroCard)
        val iconBg = view.findViewById<View>(R.id.nfcHeroIconBg)
        val title = view.findViewById<TextView>(R.id.nfcHeroTitle)
        val badge = view.findViewById<TextView>(R.id.nfcHeroBadge)
        val summary = view.findViewById<TextView>(R.id.nfcHeroSummary)
        val actionBtn = view.findViewById<TextView>(R.id.nfcHeroActionBtn)

        when {
            adapter == null -> {
                card.setBackgroundResource(R.drawable.bg_mine_card_rose)
                iconBg.setBackgroundResource(R.drawable.bg_mine_icon_rose)
                title.text = "当前设备不支持 NFC"
                badge.text = "不支持"
                badge.setBackgroundResource(R.drawable.bg_settings_pill_btn_danger_soft)
                badge.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_rose_fg))
                summary.text = "未检测到近场通信硬件，无法读写或碰触音乐贴纸。"
                actionBtn.isVisible = false
                card.setOnClickListener(null)
                card.isClickable = false
            }
            adapter.isEnabled -> {
                card.setBackgroundResource(R.drawable.bg_mine_card_sky)
                iconBg.setBackgroundResource(R.drawable.bg_mine_icon_sky)
                title.text = "NFC 已就绪"
                badge.text = "已开启"
                badge.setBackgroundResource(R.drawable.bg_settings_pill_emerald_soft)
                badge.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_emerald_fg))
                summary.text = "碰一碰，即刻听。建议在亮屏解锁状态下使用。"
                actionBtn.isVisible = true
                actionBtn.text = "系统设置"
                actionBtn.setBackgroundResource(R.drawable.bg_settings_pill_btn_brand_soft)
                actionBtn.setTextColor(ContextCompat.getColor(this, R.color.search_brand))
                val openSettings = View.OnClickListener { startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
                actionBtn.setOnClickListener(openSettings)
                card.setOnClickListener(openSettings)
            }
            else -> {
                card.setBackgroundResource(R.drawable.bg_mine_card_amber)
                iconBg.setBackgroundResource(R.drawable.bg_mine_icon_amber)
                title.text = "请先开启系统 NFC"
                badge.text = "未开启"
                badge.setBackgroundResource(R.drawable.bg_settings_icon_pill_amber)
                badge.setTextColor(ContextCompat.getColor(this, R.color.settings_tone_amber_fg))
                summary.text = "开启 NFC 后即可碰一碰播放或读写音乐贴纸。"
                actionBtn.isVisible = true
                actionBtn.text = "去开启"
                actionBtn.setBackgroundResource(R.drawable.bg_settings_pill_btn_brand)
                actionBtn.setTextColor(ContextCompat.getColor(this, R.color.settings_pill_brand_text))
                val openSettings = View.OnClickListener { startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
                actionBtn.setOnClickListener(openSettings)
                card.setOnClickListener(openSettings)
            }
        }
    }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val adapter = NfcAdapter.getDefaultAdapter(this)
        val sections = mutableListOf<SubSettingsSection>()
        if (!isRefreshedLayout) {
            sections += SubSettingsSection(
                id = "nfc_status",
                title = "设备状态",
                tone = SettingsTone.SKY,
                items = listOf(
                    SubSettingsItem.Navigation(
                        id = "hardware",
                        title = "NFC 状态",
                        value = if (adapter == null) "设备不支持" else if (adapter.isEnabled) "已开启" else "未开启",
                        summary = "碰一碰，即刻听。建议在亮屏解锁状态下使用。",
                        iconRes = R.drawable.ic_nfc_24,
                        iconTone = SettingsTone.SKY,
                    ),
                ),
            )
        }
        sections += SubSettingsSection(
            id = "nfc_actions",
            title = "音乐贴纸",
            tone = SettingsTone.VIOLET,
            items = listOf(
                SubSettingsItem.Navigation(id = "song", title = "播放单曲", summary = "在搜索结果的更多菜单中选择写入 NFC", iconRes = R.drawable.ic_play_24, iconTone = SettingsTone.SKY),
                SubSettingsItem.Navigation(id = "playlist", title = "播放歌单", summary = "在歌单的更多菜单中选择写入 NFC", iconRes = R.drawable.ic_playlist_24, iconTone = SettingsTone.VIOLET),
                SubSettingsItem.Navigation(id = "favorites", title = "播放收藏", summary = "播放碰触手机的最新收藏", iconRes = R.drawable.ic_library_24, iconTone = SettingsTone.ROSE),
                SubSettingsItem.Navigation(id = "read", title = "读取标签", summary = "查看绑定内容，不触发播放", iconRes = R.drawable.ic_nfc_24, iconTone = SettingsTone.EMERALD),
            ),
        )
        return sections
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            "hardware" -> if (NfcAdapter.getDefaultAdapter(this) != null) startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
            "song" -> SearchActivity.start(this)
            "playlist" -> SearchActivity.start(this, preferPlaylist = true)
            "favorites" -> NfcUiLauncher.openWriter(this, NfcAction.PlayFavorites, "我的收藏", "播放本机最新收藏")
            "read" -> NfcUiLauncher.read(this)
        }
    }

    companion object {
        private const val NFC_INTRO_TITLE = "NFC 音乐贴纸介绍"
        private const val NFC_INTRO_CONTENT =
            "NFC 音乐贴纸可以把你喜欢的歌曲、歌单或收藏写进实体 NFC 贴纸，手机轻轻一碰就能直接播放。\n\n" +
                "• 支持写入的内容\n" +
                "支持写入单曲（在搜索结果的更多菜单中选择写入）、歌单（在歌单的更多菜单中选择写入），以及本页的「播放收藏」。\n\n" +
                "• 碰一碰即刻听\n" +
                "开启手机系统 NFC 后，在亮屏解锁状态下将手机背面靠近贴纸，即可自动打开并开始播放。\n\n" +
                "• 查看与重复使用\n" +
                "点击本页「读取标签」可查看贴纸里绑定的内容，不会打断当前播放；普通可擦写 NFC 贴纸支持反复覆盖写入新内容。\n\n" +
                "• 使用前准备\n" +
                "需要手机本身支持 NFC 功能，并准备常见的空白 NFC 贴纸或卡片即可使用。"

        fun start(context: android.content.Context) {
            cn.partialy.pm.activity.AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, NfcCenterActivity::class.java),
            )
        }
    }
}