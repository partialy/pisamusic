package cn.partialy.pm.nfc.ui

import android.content.Intent
import android.nfc.NfcAdapter
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.SubSettingsActivity
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class NfcCenterActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence = "NFC 音乐贴纸"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openPendingWrite(intent)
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
        fun start(context: android.content.Context) {
            context.startActivity(Intent(context, NfcCenterActivity::class.java))
            cn.partialy.pm.activity.AppActivityTransitions.applyForward(context)
        }
    }
}