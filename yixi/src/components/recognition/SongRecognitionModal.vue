<template>
  <AppModal
    :show="show"
    title="听歌识曲"
    :icon="MicIcon"
    :width="780"
    @update:show="handleModalShowChange"
  >
    <div class="rec-toolbar">
      <div class="rec-seg">
        <button
          type="button"
          class="rec-seg-btn"
          :class="{ active: captureSource === 'system' }"
          :disabled="isListening || isStarting"
          @click="selectCaptureSource('system')"
        >
          系统声音 (默认)
        </button>
        <button
          type="button"
          class="rec-seg-btn"
          :class="{ active: captureSource === 'mic' }"
          :disabled="isListening || isStarting"
          @click="selectCaptureSource('mic')"
        >
          麦克风
        </button>
      </div>

      <div class="rec-seg">
        <button
          type="button"
          class="rec-seg-btn"
          :class="{ active: rightTab === 'result' }"
          @click="rightTab = 'result'"
        >
          识别结果
        </button>
        <button
          type="button"
          class="rec-seg-btn"
          :class="{ active: rightTab === 'history' }"
          @click="rightTab = 'history'"
        >
          识别历史 ({{ historyList.length }})
        </button>
      </div>
    </div>

    <div class="rec-body">
      <!-- 左侧：声波脉冲雷达舞台 -->
      <div class="rec-left">
        <div class="radar-box">
          <canvas ref="radarCanvas" class="radar-canvas" width="440" height="440" />
          <button
            type="button"
            class="radar-orb"
            :class="{ listening: isListening }"
            :disabled="isStarting"
            @click="toggleListening"
          >
            <component :is="isListening ? SquareIcon : MicIcon" :size="26" />
            <span class="radar-orb-text">
              {{ isStarting ? "准备中" : isListening ? "停止" : primaryTrack ? "重新识别" : "开始识曲" }}
            </span>
          </button>
        </div>

        <div class="radar-title">{{ statusTitle }}</div>
        <div class="radar-sub">{{ statusSubtitle }}</div>

        <div class="probe-row">
          <span class="probe-chip" :class="wyProbeState">
            <span class="src-badge y">Y</span>
            <span>{{ wyProbeLabel }}</span>
          </span>
          <span class="probe-chip" :class="kgProbeState">
            <span class="src-badge k">K</span>
            <span>{{ kgProbeLabel }}</span>
          </span>
        </div>
      </div>

      <!-- 右侧：结果 / 候选 / 未识别 / 历史 -->
      <div class="rec-right">
        <template v-if="rightTab === 'history'">
          <div class="panel-head">
            <span>最近识别 ({{ historyList.length }} / 50)</span>
            <button
              v-if="historyList.length"
              type="button"
              class="link-btn danger"
              @click="handleClearHistory"
            >
              清空记录
            </button>
          </div>
          <div v-if="!historyList.length" class="empty-card">
            <div class="empty-title">暂无识别历史</div>
            <div class="empty-desc">识别成功的歌曲会自动保存在本地，最多保留 50 条。</div>
          </div>
          <div v-else class="track-list">
            <div
              v-for="item in historyList"
              :key="item.recordId"
              class="track-row"
              @click="handlePlayTrack(item.track)"
            >
              <img :src="resolveCover(item.track)" class="track-cover sm" alt="" />
              <div class="track-info">
                <div class="track-name-line">
                  <span class="track-name">{{ item.track.name }}</span>
                  <span class="src-badge" :class="item.track.source === 'kg' ? 'k' : 'y'">
                    {{ item.track.source === "kg" ? "K" : "Y" }}
                  </span>
                </div>
                <div class="track-sub">
                  {{ formatTrackSub(item.track, item.recognizedAt) }}
                </div>
              </div>
              <div class="track-actions" @click.stop>
                <button type="button" class="mini-icon-btn" title="播放" @click="handlePlayTrack(item.track)">
                  <PlayIcon :size="15" />
                </button>
                <button
                  type="button"
                  class="mini-icon-btn"
                  title="删除"
                  @click="handleRemoveHistory(item.recordId)"
                >
                  <TrashIcon :size="15" />
                </button>
              </div>
            </div>
          </div>
        </template>

        <template v-else-if="primaryTrack">
          <div class="hero-card">
            <div class="hero-top">
              <img :src="resolveCover(primaryTrack, 480)" class="track-cover lg" alt="" />
              <div class="hero-meta">
                <div class="track-name-line">
                  <span class="hero-title">{{ primaryTrack.name }}</span>
                  <span class="src-badge" :class="primaryTrack.source === 'kg' ? 'k' : 'y'">
                    {{ primaryTrack.source === "kg" ? "K" : "Y" }}
                  </span>
                </div>
                <div class="hero-artist">
                  {{ [primaryTrack.artist, primaryTrack.album].filter(Boolean).join(" · ") || "未知歌手" }}
                </div>
                <div class="hero-tags">
                  <span v-if="formattedPrimaryOffset" class="offset-pill">
                    匹配于 {{ formattedPrimaryOffset }} · 默认从头播放
                  </span>
                  <span v-else class="offset-pill muted">默认从头播放</span>
                </div>
              </div>
            </div>

            <div class="hero-actions">
              <button type="button" class="primary-pill-btn" @click="handlePlayTrack(primaryTrack)">
                <PlayIcon :size="15" />
                <span>立即播放</span>
              </button>
              <button
                type="button"
                class="circle-btn"
                :class="{ loved: isPrimaryLoved }"
                title="收藏"
                @click="handleToggleLove(primaryTrack)"
              >
                <HeartIcon :size="17" :fill="isPrimaryLoved ? 'currentColor' : 'none'" />
              </button>
              <button
                type="button"
                class="circle-btn"
                title="搜索更多版本"
                @click="handleSearchMore(primaryTrack)"
              >
                <SearchIcon :size="17" />
              </button>
            </div>
          </div>

          <template v-if="candidateTracks.length">
            <div class="panel-head" style="margin-top: 14px">
              <span>其他候选 ({{ candidateTracks.length }})</span>
              <span class="panel-tip">双源合并去重</span>
            </div>
            <div class="track-list">
              <div
                v-for="(cand, idx) in candidateTracks"
                :key="`${cand.source}-${cand.id}-${idx}`"
                class="track-row"
                @click="handlePlayTrack(cand)"
              >
                <img :src="resolveCover(cand)" class="track-cover sm" alt="" />
                <div class="track-info">
                  <div class="track-name-line">
                    <span class="track-name">{{ cand.name }}</span>
                    <span class="src-badge" :class="cand.source === 'kg' ? 'k' : 'y'">
                      {{ cand.source === "kg" ? "K" : "Y" }}
                    </span>
                  </div>
                  <div class="track-sub">{{ formatTrackSub(cand) }}</div>
                </div>
                <div class="track-actions" @click.stop>
                  <button type="button" class="mini-icon-btn" title="播放" @click="handlePlayTrack(cand)">
                    <PlayIcon :size="15" />
                  </button>
                </div>
              </div>
            </div>
          </template>
        </template>

        <template v-else-if="pendingTracks.length">
          <div class="status-banner">
            <span class="live-dot" />
            <span>{{ pendingStatus }}</span>
          </div>
          <div class="panel-head">
            <span>已命中候选 ({{ pendingTracks.length }})</span>
            <span class="panel-tip">等待 {{ pendingSource }} 源完成</span>
          </div>
          <div class="track-list">
            <div
              v-for="(cand, idx) in pendingTracks"
              :key="`pending-${cand.source}-${cand.id}-${idx}`"
              class="track-row"
              @click="handlePlayTrack(cand)"
            >
              <img :src="resolveCover(cand)" class="track-cover sm" alt="" />
              <div class="track-info">
                <div class="track-name-line">
                  <span class="track-name">{{ cand.name }}</span>
                  <span class="src-badge" :class="cand.source === 'kg' ? 'k' : 'y'">
                    {{ cand.source === "kg" ? "K" : "Y" }}
                  </span>
                </div>
                <div class="track-sub">{{ formatTrackSub(cand) }}</div>
              </div>
              <div class="track-actions" @click.stop>
                <button type="button" class="mini-icon-btn" title="播放" @click="handlePlayTrack(cand)">
                  <PlayIcon :size="15" />
                </button>
              </div>
            </div>
          </div>
        </template>

        <template v-else-if="unmatched">
          <div class="empty-card">
            <div class="empty-title">暂未识别出这首歌</div>
            <div class="empty-desc">
              {{ errorMessage || "周围噪音较大或音乐片段较短，建议靠近音源或切换采集源后重试。" }}
            </div>
            <button type="button" class="primary-pill-btn compact" @click="startListening">
              重新识别
            </button>
          </div>
        </template>

        <template v-else>
          <div class="status-banner">
            <span class="live-dot" :class="{ idle: !isListening }" />
            <span>
              {{
                isListening
                  ? "识别中 · 命中后将在此展示结果大卡"
                  : "待机就绪 · 点击左侧脉冲球开始听歌识曲"
              }}
            </span>
          </div>
          <div class="panel-head">
            <span>最近识别 ({{ historyList.length }} / 50)</span>
            <button
              v-if="historyList.length"
              type="button"
              class="link-btn danger"
              @click="handleClearHistory"
            >
              清空记录
            </button>
          </div>
          <div v-if="!historyList.length" class="empty-card">
            <div class="empty-title">暂无识别历史</div>
            <div class="empty-desc">支持采集系统正在播放的声音或麦克风环境音，3 秒即可极速出结果。</div>
          </div>
          <div v-else class="track-list">
            <div
              v-for="item in historyList.slice(0, 6)"
              :key="item.recordId"
              class="track-row"
              @click="handlePlayTrack(item.track)"
            >
              <img :src="resolveCover(item.track)" class="track-cover sm" alt="" />
              <div class="track-info">
                <div class="track-name-line">
                  <span class="track-name">{{ item.track.name }}</span>
                  <span class="src-badge" :class="item.track.source === 'kg' ? 'k' : 'y'">
                    {{ item.track.source === "kg" ? "K" : "Y" }}
                  </span>
                </div>
                <div class="track-sub">
                  {{ formatTrackSub(item.track, item.recognizedAt) }}
                </div>
              </div>
              <div class="track-actions" @click.stop>
                <button type="button" class="mini-icon-btn" title="播放" @click="handlePlayTrack(item.track)">
                  <PlayIcon :size="15" />
                </button>
                <button
                  type="button"
                  class="mini-icon-btn"
                  title="删除"
                  @click="handleRemoveHistory(item.recordId)"
                >
                  <TrashIcon :size="15" />
                </button>
              </div>
            </div>
          </div>
        </template>
      </div>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from "vue";
import { useRouter } from "vue-router";
import {
  Heart as HeartIcon,
  Mic as MicIcon,
  Play as PlayIcon,
  Search as SearchIcon,
  Square as SquareIcon,
  Trash2 as TrashIcon,
} from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import electronAPI from "@/utils/electron";
import { DesktopPcmRecorder, PCM_BYTES_PER_SECOND, type DesktopCaptureSource } from "@/utils/audioMatchRecorder";
import { getKgImageUrl, getWyCoverSizeUrl } from "@/utils/songCoverUrl";
import { useAudioStore, useCollectStore } from "@/store";
import defaultCover from "@/assets/pisamusic_icon_1024.png";
import type {
  AudioMatchHistoryItem,
  AudioMatchResult,
  AudioMatchTrack,
} from "@/types/audioMatch";
import type { Song } from "@/types/song";

const props = defineProps<{
  show: boolean;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
}>();

const router = useRouter();
const audioStore = useAudioStore();
const collectStore = useCollectStore();

const captureSource = ref<DesktopCaptureSource>("system");
const rightTab = ref<"result" | "history">("result");
const isStarting = ref(false);
const isListening = ref(false);
const elapsedSec = ref(0);
const unmatched = ref(false);
const errorMessage = ref("");

const primaryTrack = ref<AudioMatchTrack | null>(null);
const candidateTracks = ref<AudioMatchTrack[]>([]);
const pendingTracks = ref<AudioMatchTrack[]>([]);
const historyList = ref<AudioMatchHistoryItem[]>([]);

type ProbeState = "idle" | "active" | "done" | "miss";
const wyProbeState = ref<ProbeState>("idle");
const kgProbeState = ref<ProbeState>("idle");

const radarCanvas = ref<HTMLCanvasElement | null>(null);
let recorder: DesktopPcmRecorder | null = null;

type SourceProbe = {
  source: "wy" | "kg";
  windowSeconds: number;
  state: typeof wyProbeState;
  tracks: AudioMatchTrack[];
  lastAttemptSecond: number;
  inFlight: boolean;
};
const wyProbe: SourceProbe = {
  source: "wy",
  windowSeconds: 3,
  state: wyProbeState,
  tracks: [],
  lastAttemptSecond: 0,
  inFlight: false,
};
const kgProbe: SourceProbe = {
  source: "kg",
  windowSeconds: 10,
  state: kgProbeState,
  tracks: [],
  lastAttemptSecond: 0,
  inFlight: false,
};
const probes = [wyProbe, kgProbe];
const PROBE_SECONDS = [12, 10, 8, 5, 3];
const PROBE_TIMEOUT_MS = 4_000;
const RECOGNITION_TIMEOUT_MS = 15_000;

let sessionGeneration = 0;
let tickTimer: ReturnType<typeof setInterval> | null = null;
let rafId: number | null = null;
let targetAmplitude = 0;
let smoothedAmplitude = 0;

const pendingSource = computed(() => wyProbeState.value === "done" ? "K" : "Y");
const pendingStatus = computed(() => `${pendingSource.value === "K" ? "Y" : "K"} 已命中 · 正在继续匹配 ${pendingSource.value}`);

const statusTitle = computed(() => {
  if (isListening.value) {
    return `正在聆听音乐 ${elapsedSec.value.toFixed(1)}s`;
  }
  if (isStarting.value) return "正在准备音频采集";
  if (primaryTrack.value) return "已为你找到这首歌";
  if (unmatched.value) return "暂未识别出歌曲";
  return "轻触开始听歌识曲";
});

const statusSubtitle = computed(() => {
  if (isListening.value) {
    const srcText = captureSource.value === "system" ? "系统声音 (WASAPI)" : "麦克风";
    if (pendingTracks.value.length > 0) {
      return pendingStatus.value;
    }
    return elapsedSec.value < 3.0
      ? `正在采集${srcText} · 3 秒后双源识别`
      : "正在双源识别";
  }
  return "3 秒发起双源识别，最多识别 15 秒";
});

const wyProbeLabel = computed(() => {
  if (wyProbeState.value === "active") return "匹配中";
  if (wyProbeState.value === "done") return "已命中";
  if (wyProbeState.value === "miss") return "未命中";
  return "待识别";
});

const kgProbeLabel = computed(() => {
  if (kgProbeState.value === "active") return "匹配中";
  if (kgProbeState.value === "done") return "已命中";
  if (kgProbeState.value === "miss") return "未命中";
  return "待识别";
});

const formattedPrimaryOffset = computed(() => formatOffsetMs(primaryTrack.value?.startTimeMs));

const isPrimaryLoved = computed(() => {
  if (!primaryTrack.value) return false;
  return collectStore.containsSong(toDesktopSong(primaryTrack.value));
});

function formatOffsetMs(ms?: number | null): string {
  if (!ms || ms <= 0) return "";
  const totalSec = Math.floor(ms / 1000);
  const min = Math.floor(totalSec / 60);
  const sec = totalSec % 60;
  return `${String(min).padStart(2, "0")}:${String(sec).padStart(2, "0")}`;
}

function resolveCover(track: AudioMatchTrack, size = 240): string {
  if (!track.coverUrl) return defaultCover;
  if (track.source === "kg") return getKgImageUrl(track.coverUrl, size, defaultCover) || defaultCover;
  return getWyCoverSizeUrl(track.coverUrl, size, defaultCover) || defaultCover;
}

function formatTrackSub(track: AudioMatchTrack, recognizedAt?: number): string {
  const parts: string[] = [];
  if (track.artist) parts.push(track.artist);
  if (track.album) parts.push(track.album);
  if (recognizedAt) {
    const d = new Date(recognizedAt);
    const mm = String(d.getMonth() + 1).padStart(2, "0");
    const dd = String(d.getDate()).padStart(2, "0");
    const hh = String(d.getHours()).padStart(2, "0");
    const mi = String(d.getMinutes()).padStart(2, "0");
    parts.push(`${mm}/${dd} ${hh}:${mi}`);
  } else {
    const offset = formatOffsetMs(track.startTimeMs);
    if (offset) parts.push(`匹配于 ${offset}`);
    else if (track.dist) parts.push(`dist ${track.dist}`);
  }
  return parts.join(" · ") || "未知歌手";
}

function toDesktopSong(track: AudioMatchTrack): Song {
  const cover = resolveCover(track, 480);
  return {
    id: track.id,
    urlParam: track.id,
    name: track.name,
    singer: track.artist || track.artists.join(" / ") || "未知歌手",
    album: track.album || "",
    cover,
    d_cover: cover,
    duration: track.durationMs ?? 0,
    durationMs: track.durationMs ?? undefined,
    source: track.source,
    playable: true,
    kgMixSongId: track.kgMixSongId ?? undefined,
  };
}

async function loadHistory() {
  try {
    historyList.value = await electronAPI.listAudioMatchHistory();
  } catch {
    historyList.value = [];
  }
}

function selectCaptureSource(next: DesktopCaptureSource) {
  if (isStarting.value || isListening.value) return;
  captureSource.value = next;
}

function stopListening(resetProbes = false) {
  isStarting.value = false;
  isListening.value = false;
  targetAmplitude = 0;
  if (tickTimer) {
    clearInterval(tickTimer);
    tickTimer = null;
  }
  recorder?.stop();
  recorder = null;
  for (const probe of probes) {
    probe.inFlight = false;
  }
  if (resetProbes) {
    pendingTracks.value = [];
    wyProbeState.value = "idle";
    kgProbeState.value = "idle";
  }
}

function mergeUniqueTracks(list: AudioMatchTrack[]): AudioMatchTrack[] {
  const seen = new Set<string>();
  const out: AudioMatchTrack[] = [];
  for (const item of list) {
    const key = `${item.source}:${item.id}`;
    if (seen.has(key)) continue;
    seen.add(key);
    out.push(item);
  }
  return out;
}

function buildMergedSessionCandidates(): AudioMatchTrack[] {
  const sessionWyTracks = wyProbe.tracks;
  const sessionKgTracks = kgProbe.tracks;
  const ordered: AudioMatchTrack[] = [];
  if (sessionWyTracks.length > 0) ordered.push(sessionWyTracks[0]);
  if (sessionKgTracks.length > 0) ordered.push(sessionKgTracks[0]);
  if (sessionWyTracks.length > 1) ordered.push(...sessionWyTracks.slice(1));
  if (sessionKgTracks.length > 1) ordered.push(...sessionKgTracks.slice(1));
  return mergeUniqueTracks(ordered);
}

function finalizeRecognitionSession(gen: number) {
  if (!isCurrentSession(gen)) return;
  const merged = buildMergedSessionCandidates();
  const primary = merged[0];
  if (!primary) return;
  stopListening(false);
  pendingTracks.value = [];
  primaryTrack.value = primary;
  candidateTracks.value = merged.slice(1);
  unmatched.value = false;
  errorMessage.value = "";
  rightTab.value = "result";
  wyProbeState.value = wyProbe.tracks.length > 0 ? "done" : "miss";
  kgProbeState.value = kgProbe.tracks.length > 0 ? "done" : "miss";

  void electronAPI
    .addAudioMatchHistory(primary)
    .then((list) => {
      historyList.value = list;
    })
    .catch(() => {});
  window.$message?.success?.(`识别成功：${primary.name}`);
}

function isCurrentSession(gen: number): boolean {
  return gen === sessionGeneration && isListening.value;
}

async function launchProbe(
  probe: SourceProbe,
  stage: number,
  pcmBase64: string,
  gen: number,
  deadline: number,
) {
  probe.lastAttemptSecond = stage;
  probe.inFlight = true;
  probe.state.value = "active";
  let result: AudioMatchResult | null = null;
  try {
    result = await electronAPI.matchAudioPcm({
      pcmBase64,
      mode: probe.source,
      timeoutMs: Math.min(PROBE_TIMEOUT_MS, Math.max(1, Math.ceil(deadline - performance.now()))),
    });
  } catch {
    // 本轮请求失败后仍可在下一采样阶段重试。
  }
  if (!isCurrentSession(gen)) return;
  probe.inFlight = false;
  if (performance.now() >= deadline) {
    finishAtDeadline(gen);
    return;
  }

  const candidates = [
    ...(result?.primary ? [result.primary] : []),
    ...(Array.isArray(result?.candidates) ? result.candidates : []),
  ];
  probe.tracks = mergeUniqueTracks(candidates.filter((item) => item.source === probe.source));
  probe.state.value = probe.tracks.length > 0 ? "done" : "miss";
  pendingTracks.value = buildMergedSessionCandidates();
  if (probes.every((item) => item.tracks.length > 0)) {
    finalizeRecognitionSession(gen);
  }
}

function finishAtDeadline(gen: number) {
  if (!isCurrentSession(gen)) return;
  if (probes.some((probe) => probe.tracks.length > 0)) {
    finalizeRecognitionSession(gen);
    return;
  }
  stopListening(false);
  pendingTracks.value = [];
  wyProbeState.value = "miss";
  kgProbeState.value = "miss";
  unmatched.value = true;
  errorMessage.value = "15 秒内未识别出歌曲，请靠近音源或切换采集源后重试。";
  rightTab.value = "result";
}

async function startListening() {
  if (isStarting.value) return;
  stopListening(true);
  const gen = ++sessionGeneration;
  primaryTrack.value = null;
  candidateTracks.value = [];
  pendingTracks.value = [];
  for (const probe of probes) {
    probe.tracks = [];
    probe.lastAttemptSecond = 0;
  }
  unmatched.value = false;
  errorMessage.value = "";
  rightTab.value = "result";
  elapsedSec.value = 0;

  if (audioStore.isPlaying) {
    audioStore.pause();
  }

  const capture = new DesktopPcmRecorder();
  recorder = capture;
  isStarting.value = true;
  try {
    await capture.start(captureSource.value, (amp) => {
      if (isCurrentSession(gen)) {
        targetAmplitude = amp;
      }
    });
  } catch (err) {
    capture.stop();
    if (gen !== sessionGeneration) return;
    recorder = null;
    isStarting.value = false;
    const msg = err instanceof Error ? err.message : "音频采集启动失败";
    errorMessage.value = msg;
    unmatched.value = true;
    window.$message?.warning?.(msg);
    return;
  }

  if (gen !== sessionGeneration) {
    capture.stop();
    return;
  }

  isStarting.value = false;
  isListening.value = true;
  const startedAt = performance.now();
  const deadline = startedAt + RECOGNITION_TIMEOUT_MS;

  tickTimer = setInterval(() => {
    if (!isCurrentSession(gen)) return;
    const now = performance.now();
    if (now >= deadline) {
      finishAtDeadline(gen);
      return;
    }
    elapsedSec.value = Math.max(0, (now - startedAt) / 1000);
    const byteLength = capture.getByteLength();
    const stage = PROBE_SECONDS.find((second) =>
      elapsedSec.value >= second && byteLength >= second * PCM_BYTES_PER_SECOND,
    );
    if (stage === undefined) return;
    for (const probe of probes) {
      if (probe.tracks.length > 0 || probe.inFlight || probe.lastAttemptSecond >= stage) continue;
      const pcmBase64 = capture.snapshotBase64(probe.windowSeconds);
      void launchProbe(probe, stage, pcmBase64, gen, deadline);
    }
  }, 100);
}

function toggleListening() {
  if (isListening.value) {
    if (probes.some((probe) => probe.tracks.length > 0)) {
      finalizeRecognitionSession(sessionGeneration);
    } else {
      sessionGeneration++;
      stopListening(true);
      window.$message?.info?.("已停止识曲");
    }
  } else {
    void startListening();
  }
}

function handlePlayTrack(track: AudioMatchTrack) {
  const song = toDesktopSong(track);
  void audioStore.play(song);
  window.$message?.success?.(`开始播放：${song.name}`);
}

function handleToggleLove(track: AudioMatchTrack) {
  const song = toDesktopSong(track);
  if (collectStore.containsSong(song)) {
    collectStore.removeSong(song);
    window.$message?.info?.("已取消收藏");
  } else {
    collectStore.collectSong(song);
    window.$message?.success?.("已添加到我的收藏");
  }
}

function handleSearchMore(track: AudioMatchTrack) {
  const keyword = [track.name, track.artist].filter(Boolean).join(" ").trim();
  if (!keyword) return;
  emit("update:show", false);
  void router.push({
    path: "/search",
    query: { key: keyword, tab: track.source, type: "song" },
  });
}

async function handleRemoveHistory(recordId: string) {
  historyList.value = await electronAPI.removeAudioMatchHistory(recordId);
}

async function handleClearHistory() {
  historyList.value = await electronAPI.clearAudioMatchHistory();
  window.$message?.success?.("已清空识别历史");
}

function handleModalShowChange(next: boolean) {
  if (!next) {
    sessionGeneration++;
    stopListening(true);
  }
  emit("update:show", next);
}

function startRadarLoop() {
  stopRadarLoop();
  const draw = (ts: number) => {
    const canvas = radarCanvas.value;
    if (canvas) {
      const ctx = canvas.getContext("2d");
      if (ctx) {
        ctx.clearRect(0, 0, canvas.width, canvas.height);
        const cx = canvas.width / 2;
        const cy = canvas.height / 2;
        const t = ts * 0.001;
        smoothedAmplitude += (targetAmplitude - smoothedAmplitude) * 0.22;

        const isDark = document.documentElement.classList.contains("dark");
        const rgb = isDark ? "56, 189, 248" : "0, 119, 255";
        const active = isListening.value;
        const rings = active ? 3 : 2;
        const speed = active ? 0.55 : 0.22;

        for (let i = 0; i < rings; i++) {
          const p = (t * speed + i / rings) % 1;
          const r = 96 + p * (active ? 116 : 74);
          const alpha = (1 - p) * (active ? 0.34 : 0.16);
          ctx.beginPath();
          ctx.arc(cx, cy, r, 0, Math.PI * 2);
          ctx.strokeStyle = `rgba(${rgb}, ${alpha.toFixed(3)})`;
          ctx.lineWidth = active ? 3 : 2;
          ctx.stroke();
        }

        if (active) {
          const bars = 36;
          const ampBoost = 0.35 + smoothedAmplitude * 0.95;
          for (let i = 0; i < bars; i++) {
            const angle = (i / bars) * Math.PI * 2 + t * 0.45;
            const wave = Math.sin(t * 7 + i * 0.9) * 0.5 + Math.cos(t * 4.2 - i * 0.5) * 0.5;
            const len = 10 + Math.abs(wave) * 34 * ampBoost;
            const r1 = 106;
            const r2 = r1 + len;
            ctx.beginPath();
            ctx.moveTo(cx + Math.cos(angle) * r1, cy + Math.sin(angle) * r1);
            ctx.lineTo(cx + Math.cos(angle) * r2, cy + Math.sin(angle) * r2);
            ctx.strokeStyle = `rgba(${rgb}, 0.54)`;
            ctx.lineWidth = 4;
            ctx.lineCap = "round";
            ctx.stroke();
          }
        }
      }
    }
    rafId = requestAnimationFrame(draw);
  };
  rafId = requestAnimationFrame(draw);
}

function stopRadarLoop() {
  if (rafId !== null) {
    cancelAnimationFrame(rafId);
    rafId = null;
  }
}

watch(
  () => props.show,
  async (visible) => {
    if (visible) {
      await loadHistory();
      await nextTick();
      startRadarLoop();
    } else {
      sessionGeneration++;
      stopListening(true);
      stopRadarLoop();
    }
  },
);

onBeforeUnmount(() => {
  sessionGeneration++;
  stopListening(true);
  stopRadarLoop();
});
</script>

<style scoped lang="scss">
.rec-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--border-color, rgba(128, 128, 128, 0.14));
}

.rec-seg {
  display: inline-flex;
  align-items: center;
  padding: 3px;
  border-radius: 999px;
  background: var(--surface-muted, rgba(128, 128, 128, 0.09));
}

.rec-seg-btn {
  padding: 5px 12px;
  border: none;
  border-radius: 999px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.2s ease;

  &.active {
    background: var(--surface-solid, #fff);
    color: var(--text-primary);
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);
  }

  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}

.rec-body {
  display: grid;
  grid-template-columns: 296px minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  height: min(468px, calc(100vh - 220px));
  min-height: 360px;
  overflow: hidden;
}

.rec-left {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 0;
  padding: 16px 18px 8px 4px;
  border-right: 1px solid var(--border-color, rgba(128, 128, 128, 0.14));
}

.radar-box {
  position: relative;
  width: 220px;
  height: 220px;
  display: grid;
  place-items: center;
}

.radar-canvas {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
}

.radar-orb {
  position: relative;
  z-index: 2;
  width: 98px;
  height: 98px;
  border: none;
  border-radius: 50%;
  background: linear-gradient(145deg, #38bdf8, #0077ff);
  color: #fff;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  cursor: pointer;
  box-shadow: 0 12px 28px rgba(0, 119, 255, 0.32);
  transition: transform 0.2s ease;

  &:hover {
    transform: scale(1.04);
  }

  &:active {
    transform: scale(0.95);
  }

  &.listening {
    animation: orb-breath 1.6s ease-in-out infinite;
  }
}

@keyframes orb-breath {
  0%,
  100% {
    transform: scale(1);
  }
  50% {
    transform: scale(1.06);
  }
}

.radar-orb-text {
  font-size: 11.5px;
  font-weight: 600;
}

.radar-title {
  margin-top: 8px;
  font-size: 15.5px;
  font-weight: 700;
  color: var(--text-primary);
  text-align: center;
}

.radar-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-secondary);
  text-align: center;
  min-height: 18px;
}

.probe-row {
  margin-top: 14px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.probe-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  background: var(--surface-muted, rgba(128, 128, 128, 0.09));
  color: var(--text-secondary);

  &.active {
    background: rgba(0, 119, 255, 0.12);
    color: #0077ff;
  }

  &.done {
    background: rgba(16, 185, 129, 0.14);
    color: #10b981;
  }
}

.src-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 17px;
  min-width: 17px;
  padding: 0 4px;
  border-radius: 5px;
  font-size: 10px;
  font-weight: 700;

  &.k {
    background: rgba(0, 119, 255, 0.14);
    color: #0077ff;
  }

  &.y {
    background: rgba(239, 68, 68, 0.14);
    color: #e11d48;
  }
}

.rec-right {
  min-width: 0;
  min-height: 0;
  height: 100%;
  padding: 14px 8px 12px 18px;
  overflow-y: auto;
  overflow-x: hidden;
  overscroll-behavior: contain;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;

  > * {
    flex-shrink: 0;
  }
}

.status-banner {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  align-self: flex-start;
  padding: 5px 11px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-secondary);
  background: var(--surface-muted, rgba(128, 128, 128, 0.08));
  margin-bottom: 10px;
}

.live-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #0077ff;

  &.idle {
    background: #10b981;
  }
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
  font-size: 12.5px;
  font-weight: 700;
  color: var(--text-secondary);
}

.panel-tip {
  font-weight: 500;
  font-size: 11.5px;
  opacity: 0.72;
}

.link-btn {
  border: none;
  background: transparent;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;

  &.danger {
    color: #ef4444;
  }
}

.hero-card {
  padding: 14px;
  border-radius: 16px;
  background: var(--surface-muted, rgba(128, 128, 128, 0.08));
}

.hero-top {
  display: flex;
  align-items: center;
  gap: 12px;
}

.track-cover {
  object-fit: cover;
  flex-shrink: 0;
  background: rgba(128, 128, 128, 0.14);

  &.lg {
    width: 72px;
    height: 72px;
    border-radius: 14px;
  }

  &.sm {
    width: 40px;
    height: 40px;
    border-radius: 9px;
  }
}

.hero-meta {
  flex: 1;
  min-width: 0;
}

.hero-title {
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hero-artist {
  margin-top: 3px;
  font-size: 12.5px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hero-tags {
  margin-top: 7px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.offset-pill {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  background: rgba(0, 119, 255, 0.12);
  color: #0077ff;

  &.muted {
    background: rgba(128, 128, 128, 0.12);
    color: var(--text-secondary);
  }
}

.hero-actions {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.primary-pill-btn {
  flex: 1;
  height: 36px;
  border: none;
  border-radius: 999px;
  background: linear-gradient(315deg, #38bdf8, #0077ff);
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  cursor: pointer;

  &.compact {
    flex: none;
    padding: 0 22px;
    margin-top: 12px;
  }
}

.circle-btn {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  border: 1px solid var(--border-color, rgba(128, 128, 128, 0.18));
  background: transparent;
  color: var(--text-primary);
  display: grid;
  place-items: center;
  cursor: pointer;

  &.loved {
    color: #f43f5e;
    border-color: rgba(244, 63, 94, 0.35);
    background: rgba(244, 63, 94, 0.1);
  }
}

.track-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.track-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 12px;
  background: var(--surface-muted, rgba(128, 128, 128, 0.06));
  cursor: pointer;
  transition: background 0.16s ease;

  &:hover {
    background: var(--surface-hover, rgba(0, 119, 255, 0.08));
  }
}

.track-info {
  flex: 1;
  min-width: 0;
}

.track-name-line {
  display: flex;
  align-items: center;
  gap: 6px;
}

.track-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.track-sub {
  margin-top: 2px;
  font-size: 11.5px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.track-actions {
  display: flex;
  align-items: center;
  gap: 2px;
}

.mini-icon-btn {
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 50%;
  background: transparent;
  color: var(--text-secondary);
  display: grid;
  place-items: center;
  cursor: pointer;

  &:hover {
    background: rgba(128, 128, 128, 0.14);
    color: var(--text-primary);
  }
}

.empty-card {
  padding: 28px 16px;
  border-radius: 16px;
  background: var(--surface-muted, rgba(128, 128, 128, 0.06));
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.empty-title {
  font-size: 14.5px;
  font-weight: 700;
  color: var(--text-primary);
}

.empty-desc {
  margin-top: 6px;
  font-size: 12px;
  color: var(--text-secondary);
  line-height: 1.5;
  max-width: 280px;
}
</style>
