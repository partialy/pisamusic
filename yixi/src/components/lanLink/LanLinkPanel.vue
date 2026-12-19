<template>
  <div class="lan-link-panel">
    <!-- 顶部模式切换 -->
    <div class="lan-topbar">
      <div class="seg-control">
        <button
          type="button"
          :class="{ active: activeTab === 'host' }"
          @click="switchTab('host')">
          作为主设备
        </button>
        <button
          type="button"
          :class="{ active: activeTab === 'client' }"
          @click="switchTab('client')">
          连接主设备
        </button>
      </div>

      <div class="topbar-meta">
        <span v-if="snap.localIp" class="ip-pill">{{ snap.localIp }}<template v-if="snap.wsPort">:{{ snap.wsPort }}</template></span>
        <n-tooltip v-if="snap.qrUri" trigger="click" placement="bottom-end" :show-arrow="false">
          <template #trigger>
            <n-button size="small" secondary round>
              <template #icon><QrCode :size="15" /></template>
              二维码直连
            </n-button>
          </template>
          <div class="qr-popover">
            <div class="qr-white-box">
              <qrcode-vue :value="snap.qrUri" :size="172" level="M" render-as="svg" :margin="2" />
            </div>
            <strong>{{ snap.deviceName }}</strong>
            <span class="qr-sub">手机端 Pisa Music 扫码直连，无需广播</span>
          </div>
        </n-tooltip>
      </div>
    </div>

    <!-- ==================== 主设备模式 ==================== -->
    <template v-if="activeTab === 'host'">
      <div v-if="!lanLink.isHost" class="idle-hero">
        <div class="hero-icon">
          <Radio :size="26" />
        </div>
        <div class="hero-copy">
          <h3>开启内网组播主设备</h3>
          <p>本机统一解码并向同一 Wi-Fi 下的手机和电脑低延迟推送 48kHz PCM 音频流。</p>
        </div>
        <div class="idle-options">
          <div class="option-row">
            <span>启用 4 位配对码保护</span>
            <n-switch v-model:value="hostPinRequired" size="small" />
          </div>
          <n-button
            type="primary"
            round
            block
            size="large"
            class="brand-grad-btn"
            :loading="lanLink.busy"
            @click="handleStartHost">
            启动主设备广播
          </n-button>
        </div>
      </div>

      <div v-else class="host-layout">
        <!-- 左列：状态 + 同步参数 + 校准音 -->
        <div class="host-col">
          <div class="hero-card">
            <div class="hero-row">
              <span class="live-status"><i class="live-dot"></i>广播中 · {{ snap.members.length }}/8 台</span>
              <div class="pin-actions">
                <button type="button" class="pin-chip" @click="toggleHostPin">
                  {{ snap.pinRequired ? `PIN ${snap.pinCode}` : "免密直连" }}
                </button>
                <button
                  v-if="snap.pinRequired"
                  type="button"
                  class="icon-chip"
                  title="刷新配对码"
                  @click="lanLink.regeneratePin()">
                  <RefreshCw :size="13" />
                </button>
              </div>
            </div>
            <div class="hero-track">
              <div class="track-badge">{{ snap.calibrationTone ? "独立节拍校准模式" : currentSongTitle }}</div>
              <span class="track-sub">
                {{ snap.calibrationTone ? "4/4 拍 1Hz 校准音 · 免播歌对齐中" : `${currentSongArtist} · 本机采样对齐 ${snap.syncConfig.syncBufferMs}ms` }}
              </span>
            </div>
          </div>

          <div class="section-box">
            <div class="section-head">
              <strong>同步容差与缓冲</strong>
              <span class="muted-tag">死区 ≤ {{ deadbandText }}ms</span>
            </div>

            <div class="slider-item">
              <div class="slider-label">
                <span>同步误差容差</span>
                <b>{{ driftToleranceModel }} ms</b>
              </div>
              <n-slider
                v-model:value="driftToleranceModel"
                :min="5"
                :max="50"
                :step="5"
                @update:value="commitSyncConfig" />
              <div class="slider-hints"><span>5ms 同屋精准</span><span>默认 15ms</span><span>50ms 宽松</span></div>
            </div>

            <div class="slider-item">
              <div class="slider-label">
                <span>局域网缓冲延迟</span>
                <b>{{ syncBufferModel }} ms</b>
              </div>
              <n-slider
                v-model:value="syncBufferModel"
                :min="40"
                :max="400"
                :step="10"
                @update:value="commitSyncConfig" />
              <div class="slider-hints"><span>40ms 极速</span><span>默认 80ms</span><span>400ms 缓冲</span></div>
            </div>

            <div class="cal-row">
              <div>
                <div class="cal-title">独立节拍校准</div>
                <div class="cal-sub">暂停音乐，每秒 1 拍（4/4 拍重音），免播歌辅助对齐各设备延迟</div>
              </div>
              <n-switch
                :value="snap.calibrationTone"
                size="small"
                @update:value="(v) => lanLink.setCalibrationTone(v)" />
            </div>
          </div>

          <n-button secondary round type="error" block :loading="lanLink.busy" @click="lanLink.stopAll()">
            <template #icon><LogOut :size="15" /></template>
            停止主设备广播
          </n-button>
        </div>

        <!-- 右列：已连接子设备列表 -->
        <div class="host-col">
          <div class="section-box members-box">
            <div class="section-head">
              <strong>已连接子设备（{{ snap.members.length }}/8）</strong>
              <span class="muted-tag">单连接背压隔离</span>
            </div>

            <div v-if="snap.members.length === 0" class="empty-tip">
              暂无子设备加入，在其他设备打开「内网组播 → 连接主设备」即可扫描配对
            </div>

            <div v-else class="member-list">
              <div v-for="m in snap.members" :key="m.clientId" class="member-card">
                <div class="member-top">
                  <div class="member-id">
                    <span class="dev-ico">
                      <Smartphone v-if="m.platform === 'android'" :size="16" />
                      <Monitor v-else :size="16" />
                    </span>
                    <div class="member-meta">
                      <div class="member-name-row">
                        <strong>{{ m.deviceName }}</strong>
                        <n-tag size="tiny" round :type="driftTagType(m.driftMs)">
                          {{ driftLabel(m.driftMs) }}
                        </n-tag>
                      </div>
                      <span class="member-sub">
                        {{ m.ip }} · {{ m.transport }} · RTT {{ m.rttMs.toFixed(1) }}ms · 误差 {{ formatSigned(m.driftMs) }}ms
                      </span>
                    </div>
                  </div>
                  <div class="member-ops">
                    <n-button
                      text
                      size="small"
                      :title="m.muted ? '取消静音' : '静音'"
                      @click="lanLink.controlClient({ clientId: m.clientId, muted: !m.muted })">
                      <VolumeX v-if="m.muted" :size="16" />
                      <Volume2 v-else :size="16" />
                    </n-button>
                    <n-button
                      text
                      size="small"
                      type="error"
                      title="移出连接"
                      @click="lanLink.kickClient(m.clientId)">
                      <LogOut :size="15" />
                    </n-button>
                  </div>
                </div>

                <div class="offset-block">
                  <div class="slider-label small">
                    <span>硬件延迟补偿</span>
                    <b>{{ formatOffset(m.deviceOffsetMs) }}</b>
                  </div>
                  <n-slider
                    :value="m.deviceOffsetMs"
                    :min="-300"
                    :max="300"
                    :step="5"
                    @update:value="(v) => lanLink.controlClient({ clientId: m.clientId, deviceOffsetMs: v })" />
                  <div class="nudge-row">
                    <button type="button" class="nudge-btn" @click="nudgeMember(m.clientId, m.deviceOffsetMs - 5)">-5ms</button>
                    <button type="button" class="nudge-btn" @click="nudgeMember(m.clientId, 0)">归零</button>
                    <button type="button" class="nudge-btn" @click="nudgeMember(m.clientId, m.deviceOffsetMs + 5)">+5ms</button>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </template>

    <!-- ==================== 子设备模式 ==================== -->
    <template v-else>
      <!-- 已连接主设备 -->
      <div v-if="lanLink.isClient && snap.clientState?.connected" class="client-connected">
        <div class="hero-card">
          <div class="hero-row">
            <span class="live-status"><i class="live-dot"></i>已连接 · {{ snap.clientState.hostName }}</span>
            <n-tag size="small" round :type="clientBadgeType">
              {{ clientBadgeLabel }}
            </n-tag>
          </div>
          <div class="hero-track">
            <div class="track-badge">{{ snap.calibrationTone ? "独立节拍校准模式" : (snap.clientState.track?.title || "等待主设备播放") }}</div>
            <span class="track-sub">
              {{ snap.calibrationTone ? "4/4 拍 1Hz 校准音 · 微调下方滑块对齐（自动记忆）" : `${snap.clientState.track?.artist || "连接已建立"} · ${snap.clientState.transport} 低延迟同步` }}
            </span>
          </div>
        </div>

        <div class="stats-3">
          <div class="stat-tile">
            <span>局域网 RTT</span>
            <strong>{{ snap.clientState.clock.sampleCount > 0 ? `${(snap.clientState.clock.bestRttUs / 1000).toFixed(1)} ms` : "-- ms" }}</strong>
          </div>
          <div class="stat-tile">
            <span>实时误差</span>
            <strong>{{ clientIsSteady ? `${formatSigned(lanLink.localMetrics.driftMs)} ms` : "-- ms" }}</strong>
          </div>
          <div class="stat-tile">
            <span>缓冲 / 容差</span>
            <strong>{{ lanLink.localMetrics.bufferFillMs }} / {{ snap.clientState.syncConfig.driftToleranceMs }} ms</strong>
          </div>
        </div>

        <div class="section-box">
          <div class="slider-item">
            <div class="slider-label">
              <span>本机硬件延迟微调</span>
              <b>{{ formatOffset(snap.clientState.deviceOffsetMs) }}</b>
            </div>
            <n-slider
              :value="snap.clientState.deviceOffsetMs"
              :min="-300"
              :max="300"
              :step="5"
              @update:value="(v) => lanLink.setLocalClientOffset(v)" />
            <div class="nudge-row">
              <button type="button" class="nudge-btn" @click="lanLink.setLocalClientOffset(snap.clientState!.deviceOffsetMs - 10)">-10ms</button>
              <button type="button" class="nudge-btn" @click="lanLink.setLocalClientOffset(snap.clientState!.deviceOffsetMs - 5)">-5ms</button>
              <button type="button" class="nudge-btn" @click="lanLink.setLocalClientOffset(0)">归零</button>
              <button type="button" class="nudge-btn" @click="lanLink.setLocalClientOffset(snap.clientState!.deviceOffsetMs + 5)">+5ms</button>
              <button type="button" class="nudge-btn" @click="lanLink.setLocalClientOffset(snap.clientState!.deviceOffsetMs + 10)">+10ms</button>
            </div>
          </div>

          <div class="cal-row">
            <div>
              <div class="cal-title">本机静音</div>
              <div class="cal-sub">保持单调时钟同步，仅静音本机声卡输出</div>
            </div>
            <n-switch
              :value="snap.clientState.muted"
              size="small"
              @update:value="(v) => lanLink.setLocalClientMuted(v)" />
          </div>
        </div>

        <n-button secondary round type="error" block @click="lanLink.disconnect()">
          <template #icon><LogOut :size="15" /></template>
          断开内网组播
        </n-button>
      </div>

      <!-- 扫描附近主设备 + 手动直连 -->
      <div v-else class="client-scan">
        <div class="section-box">
          <div class="section-head">
            <strong>附近主设备（{{ snap.discoveredHosts.length }}）</strong>
            <n-button text size="small" type="primary" @click="lanLink.startScan()">
              <template #icon><RefreshCw :size="14" /></template>
              重新扫描
            </n-button>
          </div>

          <div v-if="snap.discoveredHosts.length === 0" class="empty-tip">
            正在通过 UDP 41234 搜索同一局域网主设备…（请确认两端在同一路由器且 Windows 防火墙放行专用网络）
          </div>

          <div v-else class="host-list">
            <div v-for="h in snap.discoveredHosts" :key="h.hostId" class="host-row">
              <div class="member-id">
                <span class="dev-ico">
                  <Smartphone v-if="h.platform === 'android'" :size="16" />
                  <Monitor v-else :size="16" />
                </span>
                <div class="member-meta">
                  <div class="member-name-row">
                    <strong>{{ h.deviceName }}</strong>
                    <n-tag size="tiny" round :type="h.pinRequired ? 'default' : 'success'">
                      {{ h.pinRequired ? "需 PIN" : "免密" }}
                    </n-tag>
                  </div>
                  <span class="member-sub">
                    {{ h.ip }}:{{ h.wsPort }} · {{ h.clientCount }}/{{ h.maxClients }} 台
                    <template v-if="h.nowPlaying"> · {{ h.nowPlaying.title }}</template>
                  </span>
                </div>
              </div>
              <n-button
                size="small"
                type="primary"
                round
                class="brand-grad-btn"
                @click="connectDiscovered(h.ip, h.wsPort, h.pinRequired, h.hostId)">
                连接
              </n-button>
            </div>
          </div>

          <div v-if="snap.clientState?.lastReject" class="reject-tip">
            连接被拒绝：{{ snap.clientState.lastReject.message }}
          </div>
        </div>

        <div class="section-box">
          <div class="section-head">
            <strong>配对码 / 手动直连兜底</strong>
            <span class="muted-tag">路由器禁广播时使用</span>
          </div>
          <div class="manual-row">
            <n-input
              v-model:value="manualIp"
              placeholder="主设备 IP（如 192.168.1.118）"
              size="small"
              @update:value="manualHostId = undefined" />
            <n-input v-model:value="manualPort" placeholder="端口" size="small" style="width: 84px;" />
            <n-input v-model:value="pinInput" placeholder="4位PIN" maxlength="4" size="small" style="width: 92px;" />
            <n-button
              size="small"
              type="primary"
              round
              class="brand-grad-btn"
              :disabled="!manualIp.trim()"
              @click="handleManualConnect">
              直连
            </n-button>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { NButton, NInput, NSlider, NSwitch, NTag, NTooltip } from "naive-ui";
import { LogOut, Monitor, QrCode, Radio, RefreshCw, Smartphone, Volume2, VolumeX } from "lucide-vue-next";
import QrcodeVue from "qrcode.vue";
import { useAudioStore, useLanLinkStore } from "@/store";

const lanLink = useLanLinkStore();
const audioStore = useAudioStore();

const snap = computed(() => lanLink.snapshot);
const activeTab = ref<"host" | "client">(lanLink.isClient ? "client" : "host");
const hostPinRequired = ref(true);
const driftToleranceModel = ref(15);
const syncBufferModel = ref(80);
const manualIp = ref("");
const manualPort = ref("41235");
const manualHostId = ref<string | undefined>(undefined);
const pinInput = ref("");

const clientIsSteady = computed(() => {
  const s = lanLink.localMetrics.syncState;
  return (s === "SYNCED" || s === "RESYNCING") && Math.abs(lanLink.localMetrics.driftMs) < 10_000;
});

const clientBadgeLabel = computed(() => {
  const s = lanLink.localMetrics.syncState;
  if (s === "CALIBRATING") return "校时中";
  if (s === "BUFFERING") return "缓冲中";
  return driftLabel(lanLink.localMetrics.driftMs);
});

const clientBadgeType = computed<"default" | "success" | "info" | "error">(() => {
  const s = lanLink.localMetrics.syncState;
  if (s === "CALIBRATING" || s === "BUFFERING") return "default";
  return driftTagType(lanLink.localMetrics.driftMs);
});

const currentSongTitle = computed(() => (audioStore.currentSong as any)?.name || "当前暂无播放曲目");
const currentSongArtist = computed(() => {
  const s: any = audioStore.currentSong;
  if (!s) return "播放任意歌曲即可同步推流";
  if (typeof s.singer === "string" && s.singer) return s.singer;
  if (Array.isArray(s.artists)) return s.artists.map((a: any) => a?.name).filter(Boolean).join(" / ");
  return s.artist || "未知歌手";
});

const deadbandText = computed(() => {
  const d = Math.min(0.5, driftToleranceModel.value * 0.05);
  return d.toFixed(2);
});

watch(
  () => snap.value.syncConfig,
  (cfg) => {
    driftToleranceModel.value = cfg.driftToleranceMs;
    syncBufferModel.value = cfg.syncBufferMs;
  },
  { immediate: true, deep: true },
);

watch(
  () => snap.value.pinRequired,
  (required) => {
    hostPinRequired.value = required;
  },
  { immediate: true },
);

watch(
  () => snap.value.role,
  (role) => {
    if (role === "HOST") activeTab.value = "host";
    else if (role === "CLIENT") activeTab.value = "client";
  },
);

function switchTab(tab: "host" | "client"): void {
  if (tab === "client" && lanLink.isHost) {
    window.$message?.warning?.("请先停止主设备广播，再连接其他主设备");
    return;
  }
  if (tab === "host" && lanLink.isClient) {
    window.$message?.warning?.("请先断开当前连接，再切换为主设备");
    return;
  }
  activeTab.value = tab;
  if (tab === "client" && !lanLink.isClient) {
    void lanLink.startScan();
  } else if (tab === "host" && snap.value.scanning) {
    void lanLink.stopScan();
  }
}

async function handleStartHost(): Promise<void> {
  const ok = await lanLink.startHost(hostPinRequired.value);
  if (ok) window.$message?.success?.("内网组播主设备已启动");
}

function toggleHostPin(): void {
  void lanLink.setPinPolicy(!snap.value.pinRequired);
}

function commitSyncConfig(): void {
  void lanLink.updateSyncConfig({
    driftToleranceMs: driftToleranceModel.value,
    syncBufferMs: syncBufferModel.value,
  });
}

function nudgeMember(clientId: string, nextOffset: number): void {
  const clamped = Math.max(-300, Math.min(300, nextOffset));
  void lanLink.controlClient({ clientId, deviceOffsetMs: clamped });
}

function connectDiscovered(ip: string, wsPort: number, pinRequired: boolean, hostId: string): void {
  if (pinRequired && !/^\d{4}$/.test(pinInput.value.trim())) {
    manualIp.value = ip;
    manualPort.value = String(wsPort);
    manualHostId.value = hostId;
    window.$message?.info?.("该主设备开启了配对码，请在下方输入 4 位 PIN 后点击直连");
    return;
  }
  void lanLink.connectToHost({
    hostIp: ip,
    wsPort,
    pin: pinRequired ? pinInput.value.trim() : null,
    hostIdHint: hostId,
  });
}

function handleManualConnect(): void {
  const ip = manualIp.value.trim();
  const port = Number(manualPort.value) || 41235;
  if (!ip) return;
  void lanLink.connectToHost({
    hostIp: ip,
    wsPort: port,
    pin: pinInput.value.trim() || null,
    hostIdHint: manualHostId.value,
  });
}

function driftTagType(driftMs: number): "success" | "info" | "error" {
  const tol = snap.value.syncConfig.driftToleranceMs;
  const abs = Math.abs(driftMs);
  if (abs <= Math.min(0.5, tol * 0.05)) return "success";
  if (abs <= tol) return "info";
  return "error";
}

function driftLabel(driftMs: number): string {
  const tol = snap.value.syncConfig.driftToleranceMs;
  const abs = Math.abs(driftMs);
  if (abs <= Math.min(0.5, tol * 0.05)) return "死区直通";
  if (abs <= tol) return "微调追赶";
  return "超差硬纠";
}

function formatSigned(v: number): string {
  return `${v >= 0 ? "+" : ""}${v.toFixed(1)}`;
}

function formatOffset(ms: number): string {
  return `${ms > 0 ? "+" : ""}${ms}ms`;
}

onMounted(() => {
  void lanLink.init().then(() => {
    if (activeTab.value === "client" && !lanLink.isClient) {
      void lanLink.startScan();
    }
  });
});

onBeforeUnmount(() => {
  if (snap.value.scanning) {
    void lanLink.stopScan();
  }
});
</script>

<style scoped>
.lan-link-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.lan-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.seg-control {
  display: inline-flex;
  padding: 3px;
  border-radius: 999px;
  background: var(--color-bg-hover, rgba(128, 128, 128, 0.12));
  gap: 2px;
}

.seg-control button {
  border: 0;
  background: transparent;
  padding: 6px 14px;
  border-radius: 999px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--color-text-secondary);
  cursor: pointer;
  transition: 0.18s ease;
}

.seg-control button.active {
  background: var(--color-bg-default, #fff);
  color: var(--color-text-primary);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);
}

.topbar-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ip-pill {
  font-size: 12px;
  color: var(--color-text-secondary);
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--color-bg-hover, rgba(128, 128, 128, 0.1));
  font-variant-numeric: tabular-nums;
}

.brand-grad-btn {
  background: linear-gradient(315deg, #0077ff 0%, #38bdf8 100%) !important;
  border: none !important;
  color: #fff !important;
}

.idle-hero {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 12px;
  padding: 20px 18px;
  border-radius: 16px;
  background: linear-gradient(135deg, rgba(56, 189, 248, 0.12), rgba(0, 119, 255, 0.04));
  border: 1px solid rgba(0, 119, 255, 0.16);
}

.hero-icon {
  width: 52px;
  height: 52px;
  border-radius: 16px;
  background: linear-gradient(315deg, #0077ff 0%, #38bdf8 100%);
  color: #fff;
  display: grid;
  place-items: center;
}

.hero-copy h3 {
  margin: 0 0 4px;
  font-size: 16px;
}

.hero-copy p {
  margin: 0;
  font-size: 12.5px;
  color: var(--color-text-secondary);
}

.idle-options {
  width: 100%;
  max-width: 320px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.option-row,
.cal-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 13px;
}

.host-layout {
  display: grid;
  grid-template-columns: 1fr 1.12fr;
  gap: 14px;
  align-items: start;
}

.host-col,
.client-connected,
.client-scan {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.hero-card {
  padding: 14px;
  border-radius: 16px;
  background: linear-gradient(135deg, rgba(56, 189, 248, 0.14), rgba(0, 119, 255, 0.05));
  border: 1px solid rgba(0, 119, 255, 0.18);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hero-row,
.section-head,
.member-top,
.slider-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.live-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 700;
  color: var(--color-primary, #0077ff);
}

.live-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #10b981;
}

.pin-actions {
  display: flex;
  align-items: center;
  gap: 6px;
}

.pin-chip,
.icon-chip,
.nudge-btn {
  border: 1px solid var(--color-border, rgba(128, 128, 128, 0.2));
  background: var(--color-bg-default, rgba(255, 255, 255, 0.7));
  color: var(--color-text-primary);
  border-radius: 999px;
  padding: 3px 9px;
  font-size: 11.5px;
  font-weight: 600;
  cursor: pointer;
}

.icon-chip {
  padding: 4px 6px;
  display: inline-flex;
  align-items: center;
}

.hero-track {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.track-badge {
  font-size: 14.5px;
  font-weight: 700;
}

.track-sub,
.cal-sub,
.member-sub,
.muted-tag,
.slider-hints {
  font-size: 11.5px;
  color: var(--color-text-secondary);
}

.section-box {
  padding: 13px 14px;
  border-radius: 14px;
  border: 1px solid var(--color-border, rgba(128, 128, 128, 0.16));
  display: flex;
  flex-direction: column;
  gap: 11px;
}

.slider-item,
.offset-block {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.slider-label {
  font-size: 12.5px;
}

.slider-label.small {
  font-size: 11.5px;
}

.slider-label b {
  color: var(--color-primary, #0077ff);
  font-variant-numeric: tabular-nums;
}

.slider-hints {
  display: flex;
  justify-content: space-between;
  font-size: 10.5px;
}

.cal-row {
  padding-top: 8px;
  border-top: 1px solid var(--color-border, rgba(128, 128, 128, 0.14));
}

.cal-title {
  font-size: 12.5px;
  font-weight: 700;
}

.member-list,
.host-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 360px;
  overflow-y: auto;
}

.member-card,
.host-row {
  padding: 10px 0;
  border-bottom: 1px solid var(--color-border, rgba(128, 128, 128, 0.14));
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.host-row {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
}

.member-card:last-child,
.host-row:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.member-id {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}

.dev-ico {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: rgba(0, 119, 255, 0.1);
  color: #0077ff;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}

.member-meta {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.member-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.member-ops,
.nudge-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.stats-3 {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}

.stat-tile {
  padding: 10px 12px;
  border-radius: 12px;
  background: var(--color-bg-hover, rgba(128, 128, 128, 0.08));
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.stat-tile span {
  font-size: 11px;
  color: var(--color-text-secondary);
}

.stat-tile strong {
  font-size: 14px;
  font-variant-numeric: tabular-nums;
}

.manual-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.empty-tip {
  padding: 20px 10px;
  text-align: center;
  font-size: 12.5px;
  color: var(--color-text-secondary);
}

.reject-tip {
  font-size: 12px;
  color: #e11d48;
}

.qr-popover {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 6px;
}

.qr-white-box {
  background: #ffffff;
  padding: 8px;
  border-radius: 12px;
}

.qr-sub {
  font-size: 11.5px;
  color: var(--color-text-secondary);
}
</style>
