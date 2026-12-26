package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLanLinkBinding
import cn.partialy.pm.databinding.BottomSheetLanLinkConnectBinding
import cn.partialy.pm.databinding.BottomSheetLanLinkDeviceBinding
import cn.partialy.pm.databinding.BottomSheetLanLinkQrBinding
import cn.partialy.pm.databinding.BottomSheetLanLinkSyncBinding
import cn.partialy.pm.databinding.ItemLanLinkDeviceRowBinding
import cn.partialy.pm.lanlink.LanLinkManager
import cn.partialy.pm.lanlink.LanLinkQrTarget
import cn.partialy.pm.lanlink.LanLinkScanLink
import cn.partialy.pm.lanlink.LanLinkUiSnapshot
import cn.partialy.pm.lanlink.discovery.DiscoveredLanHost
import cn.partialy.pm.lanlink.protocol.LanLinkMemberSummary
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkRole
import cn.partialy.pm.lanlink.protocol.LanLinkSyncConfig
import cn.partialy.pm.lanlink.protocol.LanLinkSyncMath
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.share.ShareQrBitmapFactory
import cn.partialy.pm.ui.credentialcontribution.FireflySourceSegments
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.SongCoverRequestBinder
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import kotlin.math.min

@AndroidEntryPoint
class LanLinkActivity : BaseActivity() {
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    @Inject lateinit var localMediaCovers: LocalMediaCoverRepository

    private lateinit var binding: ActivityLanLinkBinding
    private lateinit var hostCoverRequest: SongCoverRequestBinder
    private var selectedTab: String = TAB_HOST
    private var anchoredMenu: PmAnchoredPopupHandle? = null
    private var activeSheet: BottomSheetDialog? = null
    private var draggingClientOffset = false
    private var lastRejectToastKey: String? = null
    private var lastLoadedHostCoverKey: String? = null
    private var resolvedHostSong: SongInfo? = null
    private var beforeEnterGuard: (() -> Boolean)? = null
    private var pauseFallbackRef: (() -> Unit)? = null

    private val qrScannerLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim().orEmpty()
        if (raw.isEmpty()) return@registerForActivityResult
        val parsed = LanLinkScanLink.parse(raw)
        if (parsed == null) {
            PmMessage.warning(this, "未识别到有效的内网组播二维码")
            return@registerForActivityResult
        }
        connectByQrTarget(parsed)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLanLinkBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        hostCoverRequest = SongCoverRequestBinder(binding.hostTrackCover) {}

        LanLinkManager.init(this)
        val guard: () -> Boolean = {
            if (listenTogetherManager.state.value.enabled) {
                PmMessage.warning(this, R.string.lan_link_listen_together_conflict)
                false
            } else {
                true
            }
        }
        beforeEnterGuard = guard
        LanLinkManager.onBeforeEnterLanLink = guard
        if (LanLinkManager.onPauseLocalPlayback == null) {
            val pauseFallback: () -> Unit = {
                runOnUiThread {
                    if (musicController.isPlaying.value) {
                        musicController.pauseCurrent()
                    }
                }
            }
            pauseFallbackRef = pauseFallback
            LanLinkManager.onPauseLocalPlayback = pauseFallback
        }

        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            onSystemBarsChanged = { bars ->
                binding.statusBarSpacer.updateLayoutParams { height = bars.top }
                binding.bottomDock.updatePadding(bottom = dp(16) + bars.bottom)
            },
        )

        setupControls()

        val initialRole = LanLinkManager.stateFlow.value.role
        selectedTab = if (initialRole == LanLinkRole.CLIENT) TAB_CLIENT else TAB_HOST
        renderSegment()

        handleQrIntentIfPresent(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    LanLinkManager.stateFlow.collect { snapshot ->
                        renderSnapshot(snapshot)
                    }
                }
                launch {
                    combine(musicController.currentSong, localMediaCovers.versions) { song, versions ->
                        song to (song?.takeIf { it.type == SongType.LOCAL }?.let { versions[it.id] } ?: 0L)
                    }.distinctUntilChanged()
                        .collectLatest { (song, coverVersion) ->
                            val displaySong = if (song != null && song.type == SongType.LOCAL) {
                                val songKey = songIdentityKey(song)
                                val coverBytes = localMediaCovers.read(song)
                                if (musicController.currentSong.value?.let(::songIdentityKey) != songKey ||
                                    localMediaCovers.version(song.id) != coverVersion
                                ) return@collectLatest
                                song.copy(embeddedCoverArt = coverBytes)
                            } else {
                                song
                            }
                            resolvedHostSong = displaySong
                            val snap = LanLinkManager.stateFlow.value
                            if (!snap.calibrationTone) {
                                bindHostTrackHeader(displaySong, snap.members.size, calibration = false, coverVersion = coverVersion)
                            }
                        }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleQrIntentIfPresent(intent)
    }

    override fun onResume() {
        super.onResume()
        binding.contentScroll.applyAppearanceFromPrefs()
        LanLinkManager.refreshSnapshot()
    }

    override fun onDestroy() {
        if (LanLinkManager.stateFlow.value.scanning) {
            LanLinkManager.stopScanning()
        }
        if (LanLinkManager.onBeforeEnterLanLink === beforeEnterGuard) {
            LanLinkManager.onBeforeEnterLanLink = null
        }
        if (LanLinkManager.onPauseLocalPlayback === pauseFallbackRef) {
            LanLinkManager.onPauseLocalPlayback = null
        }
        beforeEnterGuard = null
        pauseFallbackRef = null
        if (::hostCoverRequest.isInitialized) {
            hostCoverRequest.dispose()
        }
        anchoredMenu?.dismissImmediate()
        activeSheet?.dismiss()
        super.onDestroy()
    }

    private fun setupControls() {
        binding.backButton.setOnClickListener { finish() }
        binding.qrQuickButton.setOnClickListener {
            val snap = LanLinkManager.stateFlow.value
            if (snap.role == LanLinkRole.HOST && !snap.qrUri.isNullOrBlank()) {
                showQrSheet(snap)
            } else {
                launchQrScanner()
            }
        }
        binding.moreButton.setOnClickListener { showMoreMenu() }

        binding.roleSegment.setStyle(FireflySourceSegments.sheetStyle)
        binding.roleSegment.autoSelect = false
        binding.roleSegment.onItemSelected = { item ->
            if (item.id != selectedTab) {
                val currentSnap = LanLinkManager.stateFlow.value
                when {
                    item.id == TAB_CLIENT && currentSnap.role == LanLinkRole.HOST -> {
                        PmMessage.warning(this, "请先停止主设备广播，再连接其他主设备")
                        renderSegment()
                    }
                    item.id == TAB_HOST && currentSnap.role == LanLinkRole.CLIENT -> {
                        PmMessage.warning(this, "请先断开当前连接，再切换为主设备")
                        renderSegment()
                    }
                    else -> {
                        selectedTab = item.id
                        if (selectedTab == TAB_CLIENT) {
                            LanLinkManager.startScanning()
                        } else if (currentSnap.scanning) {
                            LanLinkManager.stopScanning()
                        }
                        renderSnapshot(LanLinkManager.stateFlow.value)
                    }
                }
            }
        }

        binding.idlePinSwitch.isChecked = LanLinkManager.savedHostPinRequired()
        binding.startHostButton.setOnClickListener {
            val ok = LanLinkManager.startHost(pinRequired = binding.idlePinSwitch.isChecked)
            if (ok) PmMessage.success(this, "内网组播主设备已启动")
        }

        binding.hostPinChip.setOnClickListener {
            val snap = LanLinkManager.stateFlow.value
            if (snap.pinRequired) {
                val next = LanLinkManager.regeneratePin()
                if (next != null) PmMessage.info(this, "配对码已刷新为 $next")
            } else {
                LanLinkManager.setPinPolicy(true)
                PmMessage.info(this, "已开启配对码保护")
            }
        }

        binding.hostSyncParamsCard.setOnClickListener { showSyncParamsSheet() }
        binding.hostCalibrationCard.setOnClickListener {
            val next = !LanLinkManager.stateFlow.value.calibrationTone
            LanLinkManager.setCalibrationTone(next)
            PmMessage.info(this, if (next) "已开启独立 4/4 节拍校准音" else "已关闭节拍校准音")
        }
        binding.hostShowQrLink.setOnClickListener { showQrSheet(LanLinkManager.stateFlow.value) }
        binding.rescanButton.setOnClickListener {
            LanLinkManager.startScanning()
            PmMessage.info(this, "已刷新附近主设备")
        }

        // 子设备本机硬件偏移调节（-300..300ms，步进 5ms，SeekBar 0..120 映射）
        binding.clientOffsetSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val offsetMs = (progress - 60) * 5
                binding.clientOffsetVal.text = formatOffset(offsetMs)
                if (fromUser) LanLinkManager.setLocalClientOffset(offsetMs)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                draggingClientOffset = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                draggingClientOffset = false
            }
        })
        binding.clientNudgeMinus10.setOnClickListener { nudgeLocalOffset(-10) }
        binding.clientNudgeMinus5.setOnClickListener { nudgeLocalOffset(-5) }
        binding.clientNudgeZero.setOnClickListener { LanLinkManager.setLocalClientOffset(0) }
        binding.clientNudgePlus5.setOnClickListener { nudgeLocalOffset(5) }
        binding.clientNudgePlus10.setOnClickListener { nudgeLocalOffset(10) }
        binding.clientMuteSwitch.setOnCheckedChangeListener { buttonView, isChecked ->
            if (buttonView.isPressed) LanLinkManager.setLocalClientMuted(isChecked)
        }
    }

    private fun renderSegment() {
        binding.roleSegment.submitItems(
            listOf(
                PmSegmentItem(TAB_HOST, getString(R.string.lan_link_role_host)),
                PmSegmentItem(TAB_CLIENT, getString(R.string.lan_link_role_client)),
            ),
            selectedTab,
        )
    }

    private fun renderSnapshot(snap: LanLinkUiSnapshot) {
        if (snap.role == LanLinkRole.HOST && selectedTab != TAB_HOST) {
            selectedTab = TAB_HOST
        } else if (snap.role == LanLinkRole.CLIENT && selectedTab != TAB_CLIENT) {
            selectedTab = TAB_CLIENT
        }
        renderSegment()

        val isHostActive = snap.role == LanLinkRole.HOST
        val isClientConnected = snap.role == LanLinkRole.CLIENT && snap.clientState.connected

        binding.hostIdleContainer.isVisible = selectedTab == TAB_HOST && !isHostActive
        binding.hostActiveContainer.isVisible = selectedTab == TAB_HOST && isHostActive
        binding.clientScanContainer.isVisible = selectedTab == TAB_CLIENT && !isClientConnected
        binding.clientConnectedContainer.isVisible = selectedTab == TAB_CLIENT && isClientConnected

        // 1. 主设备空闲态
        binding.hostIdleIpText.text = snap.localIp?.let { "本机局域网 IP：$it" } ?: "请先连接家庭 Wi-Fi"

        // 2. 主设备运行态
        if (isHostActive) {
            val ip = snap.localIp ?: "0.0.0.0"
            binding.hostLiveStatus.text = "● 广播中 · $ip:${snap.wsPort}"
            binding.hostPinChip.text = if (snap.pinRequired) "PIN ${snap.pinCode}" else "免密直连"
            binding.hostSyncParamsSub.text = "容差 ${snap.syncConfig.driftToleranceMs}ms · 缓冲 ${snap.syncConfig.syncBufferMs}ms"
            if (snap.calibrationTone) {
                binding.hostCalibrationCard.setBackgroundResource(R.drawable.bg_mine_card_emerald)
                binding.hostCalibrationIconBox.setBackgroundResource(R.drawable.bg_mine_icon_emerald)
                binding.hostCalibrationTitle.setText(R.string.lan_link_calibration_on)
                binding.hostCalibrationSub.text = "4/4 拍独立校准中 · 点此关闭"
                bindHostTrackHeader(null, snap.members.size, calibration = true)
            } else {
                binding.hostCalibrationCard.setBackgroundResource(R.drawable.bg_mine_card_amber)
                binding.hostCalibrationIconBox.setBackgroundResource(R.drawable.bg_mine_icon_amber)
                binding.hostCalibrationTitle.setText(R.string.lan_link_calibration)
                binding.hostCalibrationSub.text = "免播歌 4/4 节拍对齐"
                val rawSong = musicController.currentSong.value
                val displaySong = if (rawSong != null &&
                    resolvedHostSong?.let(::songIdentityKey) == songIdentityKey(rawSong)
                ) {
                    resolvedHostSong
                } else {
                    rawSong
                }
                val coverVersion = displaySong?.takeIf { it.type == SongType.LOCAL }
                    ?.let { localMediaCovers.version(it.id) } ?: 0L
                bindHostTrackHeader(displaySong, snap.members.size, calibration = false, coverVersion = coverVersion)
            }
            binding.hostMembersHeading.text = "已连接设备（${snap.members.size}/8）"
            renderConnectedMembers(snap.members, snap.syncConfig.driftToleranceMs)
        }

        // 3. 子设备扫描态
        if (selectedTab == TAB_CLIENT && !isClientConnected) {
            binding.nearbyHostsHeading.text = "附近主设备（${snap.discoveredHosts.size}）"
            renderDiscoveredHosts(snap.discoveredHosts)
            val rejectCode = snap.clientState.lastRejectCode
            val rejectMsg = snap.clientState.lastRejectMessage
            if (!rejectCode.isNullOrBlank() && rejectCode != lastRejectToastKey) {
                lastRejectToastKey = rejectCode
                PmMessage.error(this, rejectMsg?.ifBlank { "连接被主设备拒绝" } ?: "连接被主设备拒绝")
            } else if (rejectCode.isNullOrBlank()) {
                lastRejectToastKey = null
            }
        }

        // 4. 子设备已连接同步态
        if (isClientConnected) {
            val cs = snap.clientState
            val tol = cs.syncConfig.driftToleranceMs
            val syncState = cs.syncState
            val isSteady = syncState == cn.partialy.pm.lanlink.protocol.LanLinkSyncState.SYNCED ||
                syncState == cn.partialy.pm.lanlink.protocol.LanLinkSyncState.RESYNCING
            binding.clientHostTitle.text = "● 已连接 · ${cs.hostName ?: "主设备"}"
            binding.clientSyncBadge.text = when (syncState) {
                cn.partialy.pm.lanlink.protocol.LanLinkSyncState.CALIBRATING -> "校时中"
                cn.partialy.pm.lanlink.protocol.LanLinkSyncState.BUFFERING -> "缓冲中"
                else -> driftLabel(snap.clientDriftMs, tol)
            }
            if (snap.calibrationTone) {
                binding.clientTrackTitle.text = "独立节拍校准模式"
                binding.clientTrackSub.text = "4/4 拍 1Hz 校准音 · 微调下方滑块对齐（自动记忆）"
            } else {
                binding.clientTrackTitle.text = cs.track?.title?.ifBlank { "等待主设备播放" } ?: "等待主设备播放"
                binding.clientTrackSub.text = cs.track?.artist?.ifBlank { "单调时钟已锁定" } ?: "主设备统一解码推送中"
            }
            binding.clientRttVal.text = if (cs.clock.sampleCount > 0) {
                String.format(Locale.ROOT, "%.1f ms", cs.clock.bestRttUs / 1000.0)
            } else {
                "-- ms"
            }
            binding.clientDriftVal.text = if (isSteady && kotlin.math.abs(snap.clientDriftMs) < 10_000.0) {
                String.format(Locale.ROOT, "%+.1f ms", snap.clientDriftMs)
            } else {
                "-- ms"
            }
            binding.clientBufferVal.text = "${snap.clientBufferFillMs} / $tol"
            if (!draggingClientOffset) {
                binding.clientOffsetVal.text = formatOffset(cs.deviceOffsetMs)
                binding.clientOffsetSeekBar.progress = ((cs.deviceOffsetMs / 5) + 60).coerceIn(0, 120)
            }
            if (binding.clientMuteSwitch.isChecked != cs.muted) {
                binding.clientMuteSwitch.isChecked = cs.muted
            }
        }

        // 底部按需操作条
        when {
            selectedTab == TAB_HOST && isHostActive -> {
                binding.bottomDock.isVisible = true
                binding.bottomSecondaryButton.setText(R.string.lan_link_stop_host)
                binding.bottomSecondaryButton.setTextColor(ContextCompat.getColor(this, R.color.pm_dialog_danger))
                binding.bottomSecondaryButton.setOnClickListener {
                    LanLinkManager.stopAll()
                    PmMessage.info(this, "已停止主设备广播")
                }
            }
            selectedTab == TAB_CLIENT && !isClientConnected -> {
                binding.bottomDock.isVisible = true
                binding.bottomSecondaryButton.setText(R.string.lan_link_scan_qr_connect)
                binding.bottomSecondaryButton.setTextColor(ContextCompat.getColor(this, R.color.search_brand))
                binding.bottomSecondaryButton.setOnClickListener { launchQrScanner() }
            }
            selectedTab == TAB_CLIENT && isClientConnected -> {
                binding.bottomDock.isVisible = true
                binding.bottomSecondaryButton.setText(R.string.lan_link_disconnect)
                binding.bottomSecondaryButton.setTextColor(ContextCompat.getColor(this, R.color.pm_dialog_danger))
                binding.bottomSecondaryButton.setOnClickListener {
                    LanLinkManager.stopAll()
                    PmMessage.info(this, "已断开内网组播")
                }
            }
            else -> binding.bottomDock.isVisible = false
        }
    }

    private fun renderConnectedMembers(members: List<LanLinkMemberSummary>, driftToleranceMs: Int) {
        binding.hostMembersEmpty.isVisible = members.isEmpty()
        val container = binding.hostMembersList
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (member in members) {
            val row = ItemLanLinkDeviceRowBinding.inflate(inflater, container, false)
            row.deviceTitle.text = member.deviceName
            row.deviceBadge.text = driftLabel(member.driftMs, driftToleranceMs)
            row.deviceSubtitle.text = String.format(
                Locale.ROOT,
                "%s · RTT %.1fms · 误差 %+.1fms",
                member.ip,
                member.rttMs,
                member.driftMs,
            )
            row.deviceOffsetChip.isVisible = true
            row.deviceOffsetChip.text = formatOffset(member.deviceOffsetMs)
            row.deviceMuteButton.isVisible = true
            row.deviceMuteButton.setColorFilter(
                ContextCompat.getColor(
                    this,
                    if (member.muted) R.color.pm_dialog_danger else R.color.text_secondary,
                ),
            )
            row.deviceMuteButton.setOnClickListener {
                LanLinkManager.controlClient(member.clientId, muted = !member.muted)
            }
            row.root.setOnClickListener { showDeviceControlSheet(member) }
            container.addView(row.root)
        }
    }

    private fun renderDiscoveredHosts(hosts: List<DiscoveredLanHost>) {
        binding.nearbyHostsEmpty.isVisible = hosts.isEmpty()
        val container = binding.nearbyHostsList
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (host in hosts) {
            val row = ItemLanLinkDeviceRowBinding.inflate(inflater, container, false)
            row.deviceTitle.text = host.deviceName
            row.deviceBadge.text = if (host.pinRequired) "需 PIN" else "免密"
            val playingText = host.nowPlaying?.title?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            row.deviceSubtitle.text = "${host.ip}:${host.wsPort} · ${host.clientCount}/${host.maxClients} 台$playingText"
            row.devicePrimaryAction.isVisible = true
            row.devicePrimaryAction.text = "连接"
            val connectAction = {
                if (host.pinRequired) {
                    showConnectSheet(
                        title = "输入配对码",
                        hint = "连接「${host.deviceName}」需要主设备上的 4 位配对码",
                        presetIp = host.ip,
                        presetPort = host.wsPort,
                        hideEndpoint = true,
                        presetHostId = host.hostId,
                    )
                } else {
                    LanLinkManager.connectToHost(host.ip, host.wsPort, pin = null, hostIdHint = host.hostId)
                }
            }
            row.devicePrimaryAction.setOnClickListener { connectAction() }
            row.root.setOnClickListener { connectAction() }
            container.addView(row.root)
        }
    }

    private fun showMoreMenu() {
        val snap = LanLinkManager.stateFlow.value
        val items = buildList {
            if (snap.role == LanLinkRole.HOST) {
                add(PmAnchoredMenuItem("同步容差与缓冲", R.drawable.ic_play_speed_24) { showSyncParamsSheet() })
                add(PmAnchoredMenuItem("展示直连二维码", R.drawable.ic_qr_code_24) { showQrSheet(LanLinkManager.stateFlow.value) })
            } else {
                add(PmAnchoredMenuItem("扫码直连主设备", R.drawable.ic_scan_qrcode_24) { launchQrScanner() })
                add(
                    PmAnchoredMenuItem("手动输入 IP 直连", R.drawable.ic_link_24) {
                        showConnectSheet(
                            title = "手动直连主设备",
                            hint = "当路由器拦截局域网广播时，输入主设备 IP 与端口直连",
                            presetIp = "",
                            presetPort = LanLinkProtocol.DEFAULT_WS_PORT,
                            hideEndpoint = false,
                        )
                    },
                )
            }
        }
        anchoredMenu = PmAnchoredMenu.show(binding.moreButton, items)
    }

    private fun showSyncParamsSheet() {
        activeSheet?.dismiss()
        val dialog = PmBottomSheet.createDialog(this)
        val sheet = BottomSheetLanLinkSyncBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(sheet.root)
        PmBottomSheet.applyNavigationBarInsetPadding(sheet.root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }

        val current = LanLinkManager.stateFlow.value
        var tol = current.syncConfig.driftToleranceMs
        var buf = current.syncConfig.syncBufferMs

        fun updateLabels() {
            val deadband = min(LanLinkProtocol.DEADBAND_MAX_MS, tol * LanLinkProtocol.DEADBAND_TOLERANCE_RATIO)
            sheet.toleranceLabel.text = String.format(Locale.ROOT, "同步误差容差（死区 ≤ %.2fms）", deadband)
            sheet.toleranceValue.text = "${tol}ms"
            sheet.bufferValue.text = "${buf}ms"
            val snap = LanLinkManager.stateFlow.value
            sheet.sheetPinSwitch.isChecked = snap.pinRequired
            sheet.sheetPinSummary.text = if (snap.pinRequired) "当前配对码：${snap.pinCode}" else "同一局域网设备可直接加入"
        }

        sheet.toleranceSeekBar.progress = ((tol - 5) / 5).coerceIn(0, 9)
        sheet.bufferSeekBar.progress = ((buf - 40) / 10).coerceIn(0, 36)
        updateLabels()

        sheet.toleranceSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tol = 5 + progress * 5
                updateLabels()
                if (fromUser) LanLinkManager.updateSyncConfig(LanLinkSyncConfig(tol, buf))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        sheet.bufferSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                buf = 40 + progress * 10
                updateLabels()
                if (fromUser) LanLinkManager.updateSyncConfig(LanLinkSyncConfig(tol, buf))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        sheet.sheetPinSwitch.setOnCheckedChangeListener { buttonView, isChecked ->
            if (buttonView.isPressed) {
                LanLinkManager.setPinPolicy(isChecked)
                updateLabels()
            }
        }
        sheet.resetButton.setOnClickListener {
            tol = LanLinkProtocol.DRIFT_TOLERANCE_DEFAULT_MS
            buf = LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS
            sheet.toleranceSeekBar.progress = ((tol - 5) / 5).coerceIn(0, 9)
            sheet.bufferSeekBar.progress = ((buf - 40) / 10).coerceIn(0, 36)
            LanLinkManager.updateSyncConfig(LanLinkSyncConfig(tol, buf))
            updateLabels()
            PmMessage.info(this, "已恢复推荐同步参数")
        }
        sheet.doneButton.setOnClickListener { dialog.dismiss() }

        activeSheet = dialog
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun showDeviceControlSheet(member: LanLinkMemberSummary) {
        activeSheet?.dismiss()
        val dialog = PmBottomSheet.createDialog(this)
        val sheet = BottomSheetLanLinkDeviceBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(sheet.root)
        PmBottomSheet.applyNavigationBarInsetPadding(sheet.root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }

        var offset = member.deviceOffsetMs
        sheet.sheetDeviceName.text = member.deviceName
        sheet.sheetDeviceTelemetry.text = String.format(
            Locale.ROOT,
            "%s · RTT %.1fms · 误差 %+.1fms",
            member.ip,
            member.rttMs,
            member.driftMs,
        )
        sheet.sheetMuteSwitch.isChecked = member.muted

        fun applyOffset(next: Int, push: Boolean) {
            offset = next.coerceIn(LanLinkProtocol.DEVICE_OFFSET_MIN_MS, LanLinkProtocol.DEVICE_OFFSET_MAX_MS)
            sheet.sheetOffsetValue.text = formatOffset(offset)
            sheet.sheetOffsetSeekBar.progress = ((offset / 5) + 60).coerceIn(0, 120)
            if (push) LanLinkManager.controlClient(member.clientId, deviceOffsetMs = offset)
        }

        applyOffset(offset, push = false)

        sheet.sheetOffsetSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val next = (progress - 60) * 5
                offset = next
                sheet.sheetOffsetValue.text = formatOffset(next)
                if (fromUser) LanLinkManager.controlClient(member.clientId, deviceOffsetMs = next)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        sheet.nudgeMinus10.setOnClickListener { applyOffset(offset - 10, push = true) }
        sheet.nudgeMinus5.setOnClickListener { applyOffset(offset - 5, push = true) }
        sheet.nudgeZero.setOnClickListener { applyOffset(0, push = true) }
        sheet.nudgePlus5.setOnClickListener { applyOffset(offset + 5, push = true) }
        sheet.nudgePlus10.setOnClickListener { applyOffset(offset + 10, push = true) }
        sheet.sheetMuteSwitch.setOnCheckedChangeListener { buttonView, isChecked ->
            if (buttonView.isPressed) LanLinkManager.controlClient(member.clientId, muted = isChecked)
        }
        sheet.kickButton.setOnClickListener {
            LanLinkManager.kickClient(member.clientId)
            PmMessage.info(this, "已断开 ${member.deviceName}")
            dialog.dismiss()
        }
        sheet.closeButton.setOnClickListener { dialog.dismiss() }

        activeSheet = dialog
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun showConnectSheet(
        title: String,
        hint: String,
        presetIp: String,
        presetPort: Int,
        hideEndpoint: Boolean,
        presetHostId: String? = null,
    ) {
        activeSheet?.dismiss()
        val dialog = PmBottomSheet.createDialog(this)
        val sheet = BottomSheetLanLinkConnectBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(sheet.root)
        PmBottomSheet.applyNavigationBarInsetPadding(sheet.root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }

        sheet.connectTitle.text = title
        sheet.connectHint.text = hint
        sheet.ipInput.setText(presetIp)
        sheet.portInput.setText(presetPort.toString())
        sheet.ipInputLayout.isVisible = !hideEndpoint
        sheet.portInputLayout.isVisible = !hideEndpoint

        sheet.cancelConnectButton.setOnClickListener { dialog.dismiss() }
        sheet.confirmConnectButton.setOnClickListener {
            val ip = sheet.ipInput.text?.toString()?.trim().orEmpty()
            val port = sheet.portInput.text?.toString()?.trim()?.toIntOrNull() ?: LanLinkProtocol.DEFAULT_WS_PORT
            val pin = sheet.pinInput.text?.toString()?.trim().orEmpty().takeIf { it.isNotEmpty() }
            if (ip.isBlank()) {
                PmMessage.warning(this, "请输入主设备 IP 地址")
                return@setOnClickListener
            }
            dialog.dismiss()
            LanLinkManager.connectToHost(ip, port, pin = pin, hostIdHint = presetHostId)
        }

        activeSheet = dialog
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun showQrSheet(snap: LanLinkUiSnapshot) {
        val uri = snap.qrUri
        if (uri.isNullOrBlank()) {
            PmMessage.warning(this, "请先开启主设备并连接局域网 Wi-Fi")
            return
        }
        activeSheet?.dismiss()
        val dialog = PmBottomSheet.createDialog(this)
        val sheet = BottomSheetLanLinkQrBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(sheet.root)
        PmBottomSheet.applyNavigationBarInsetPadding(sheet.root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }

        val qrBitmap = runCatching { ShareQrBitmapFactory.create(uri, dp(220)) }.getOrNull()
        sheet.qrImageView.setImageBitmap(qrBitmap)
        sheet.qrHostTitle.text = "${snap.localIp}:${snap.wsPort}"
        sheet.qrEndpointText.text = if (snap.pinRequired) "配对码 ${snap.pinCode} · 扫码自动填充" else "免密直连"
        sheet.qrCloseButton.setOnClickListener { dialog.dismiss() }

        activeSheet = dialog
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun launchQrScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("扫描内网组播主设备上的二维码")
            setBeepEnabled(false)
            setOrientationLocked(true)
            setCaptureActivity(PortraitCaptureActivity::class.java)
        }
        qrScannerLauncher.launch(options)
    }

    private fun bindHostTrackHeader(
        song: SongInfo?,
        memberCount: Int,
        calibration: Boolean,
        coverVersion: Long = 0L,
    ) {
        if (calibration) {
            binding.hostTrackCover.isVisible = false
            binding.hostCalibrationCoverBadge.isVisible = true
            binding.hostTrackTitle.text = "独立节拍校准模式"
            binding.hostTrackSub.text = "4/4 拍 1Hz 校准音 · 正在向 $memberCount 台设备推流"
            return
        }
        binding.hostTrackCover.isVisible = true
        binding.hostCalibrationCoverBadge.isVisible = false
        binding.hostTrackTitle.text = song?.name?.ifBlank { "等待播放曲目" } ?: "等待播放曲目"
        val artist = song?.artist.orEmpty()
        binding.hostTrackSub.text = if (artist.isNotBlank()) {
            "$artist · 正在向 $memberCount 台设备推流"
        } else {
            "播放任意歌曲即可同步推流（已连 $memberCount 台）"
        }

        val coverKey = when {
            song == null -> "__none__"
            song.type == SongType.LOCAL ->
                "${songIdentityKey(song)}:v$coverVersion:art=${song.embeddedCoverArt != null}"
            else -> "${songIdentityKey(song)}:${song.coverUrl}"
        }
        if (coverKey == lastLoadedHostCoverKey) return
        lastLoadedHostCoverKey = coverKey
        hostCoverRequest.bind(song, crossfade = false)
    }

    private fun handleQrIntentIfPresent(intent: Intent?) {
        val raw = intent?.getStringExtra(EXTRA_QR_URI)?.trim().orEmpty()
        if (raw.isEmpty()) return
        intent?.removeExtra(EXTRA_QR_URI)
        LanLinkScanLink.parse(raw)?.let(::connectByQrTarget)
    }

    private fun connectByQrTarget(target: LanLinkQrTarget) {
        selectedTab = TAB_CLIENT
        LanLinkManager.connectToHost(target.hostIp, target.wsPort, pin = target.pin, hostIdHint = target.hostId)
        PmMessage.info(this, "正在直连 ${target.hostIp}:${target.wsPort}")
    }

    private fun nudgeLocalOffset(delta: Int) {
        val current = LanLinkManager.stateFlow.value.clientState.deviceOffsetMs
        LanLinkManager.setLocalClientOffset(current + delta)
    }

    private fun driftLabel(driftMs: Double, tol: Int): String = when (LanLinkSyncMath.classifyDriftZone(driftMs, tol)) {
        cn.partialy.pm.lanlink.protocol.LanLinkDriftZone.DEADBAND -> "死区直通"
        cn.partialy.pm.lanlink.protocol.LanLinkDriftZone.SOFT_RESAMPLE -> "微调追赶"
        cn.partialy.pm.lanlink.protocol.LanLinkDriftZone.HARD_RESYNC -> "超差硬纠"
    }

    private fun formatOffset(ms: Int): String = if (ms > 0) "+${ms}ms" else "${ms}ms"

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).toInt()

    companion object {
        private const val TAB_HOST = "host"
        private const val TAB_CLIENT = "client"
        private const val EXTRA_QR_URI = "cn.partialy.pm.extra.LAN_LINK_QR_URI"

        fun start(context: Context, qrUri: String? = null) {
            val intent = Intent(context, LanLinkActivity::class.java).apply {
                if (!qrUri.isNullOrBlank()) putExtra(EXTRA_QR_URI, qrUri)
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = false)
        }
    }
}
