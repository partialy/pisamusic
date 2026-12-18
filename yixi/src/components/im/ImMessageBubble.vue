<template>
  <div class="im-bubble-wrap">
    <div v-if="showTimeDivider && timeDividerText" class="im-time-divider">
      <span>{{ timeDividerText }}</span>
    </div>

    <div
      class="im-row"
      :class="{
        'is-self': isSelf,
        'is-hidden-for-user': isHiddenForUser,
      }"
    >
      <n-avatar
        round
        :size="34"
        :src="avatarUrl"
        class="im-avatar"
      />

      <div class="im-col">
        <div v-if="isHiddenForUser" class="im-hidden-tag">已对用户隐藏</div>

        <div class="im-bubble-line">
          <button
            v-if="isSelf && menuOptions.length"
            type="button"
            class="im-more-btn"
            title="更多操作"
            @click.stop="openMenuAtButton"
          >
            <n-icon :component="Ellipsis" :size="15" />
          </button>

          <!-- 文本消息 -->
          <div
            v-if="message.messageType === 'text'"
            class="im-bubble im-bubble-text"
            :class="{ 'is-self': isSelf }"
            @contextmenu.prevent="openMenuAtEvent"
          >
            {{ message.content }}
          </div>

          <!-- 图片消息 -->
          <div
            v-else-if="message.messageType === 'image'"
            class="im-bubble im-bubble-image"
            :class="{ 'is-self': isSelf }"
            @click="handleImageClick"
            @contextmenu.prevent="openMenuAtEvent"
          >
            <img
              v-if="imageSrc"
              :src="imageSrc"
              :alt="message.payload?.fileName || '图片'"
              class="im-image-thumb"
              loading="lazy"
            />
            <div v-else class="im-image-placeholder">图片不可用</div>

            <span v-if="message.payload?.isOriginal" class="im-original-badge">原图</span>

            <div v-if="isSending" class="im-upload-mask">
              <n-spin size="small" />
              <span class="im-upload-percent">{{ uploadPercent }}%</span>
            </div>
          </div>

          <!-- 文件消息 -->
          <div
            v-else-if="message.messageType === 'file'"
            class="im-bubble im-bubble-file"
            :class="{ 'is-self': isSelf, 'is-clickable': Boolean(message.payload?.url) && !isSending }"
            @click="handleFileCardClick"
            @contextmenu.prevent="openMenuAtEvent"
          >
            <div class="file-icon-box">
              <n-icon :component="fileIconComponent" :size="22" />
            </div>
            <div class="file-info">
              <div class="file-name" :title="fileDisplayName">{{ fileDisplayName }}</div>
              <div class="file-meta">
                <span>{{ formattedFileSize }}</span>
                <span v-if="fileExtLabel" class="file-ext">{{ fileExtLabel }}</span>
                <span v-if="isSending" class="file-progress-text">{{ uploadPercent }}%</span>
              </div>
              <div v-if="isSending" class="file-progress-track">
                <div class="file-progress-bar" :style="{ width: `${uploadPercent}%` }" />
              </div>
            </div>
            <div v-if="message.payload?.url && !isSending" class="file-quick-actions" @click.stop>
              <button
                type="button"
                class="file-mini-btn"
                title="打开所在位置"
                @click="emit('fileAction', message, 'reveal')"
              >
                <n-icon :component="FolderOpen" :size="14" />
              </button>
              <button
                type="button"
                class="file-mini-btn"
                title="另存为"
                @click="emit('fileAction', message, 'save-as')"
              >
                <n-icon :component="Download" :size="14" />
              </button>
            </div>
          </div>

          <!-- 兜底未知类型 -->
          <div
            v-else
            class="im-bubble im-bubble-text"
            :class="{ 'is-self': isSelf }"
            @contextmenu.prevent="openMenuAtEvent"
          >
            {{ message.content || "[暂不支持的消息类型]" }}
          </div>

          <button
            v-if="!isSelf && menuOptions.length"
            type="button"
            class="im-more-btn"
            title="更多操作"
            @click.stop="openMenuAtButton"
          >
            <n-icon :component="Ellipsis" :size="15" />
          </button>
        </div>

        <div class="im-meta-row">
          <span class="im-time-text">{{ clockText }}</span>

          <template v-if="isSelf">
            <span v-if="isSending" class="im-status is-sending">
              <n-spin :size="11" />
              <span>发送中</span>
            </span>

            <n-tooltip v-else-if="isFailed" trigger="hover">
              <template #trigger>
                <button
                  type="button"
                  class="im-status is-failed"
                  @click="emit('retry', message)"
                >
                  <n-icon :component="CircleAlert" :size="13" />
                  <span>发送失败 · 重发</span>
                </button>
              </template>
              <span>{{ message.localError || "发送失败，点击重试" }}</span>
            </n-tooltip>

            <span v-else-if="isReadByPeer" class="im-status is-read" title="已读">
              <n-icon :component="CheckCheck" :size="14" />
            </span>
            <span v-else-if="message.seq > 0" class="im-status is-sent" title="已发送">
              <n-icon :component="Check" :size="14" />
            </span>
          </template>
        </div>
      </div>
    </div>

    <n-dropdown
      class="im-msg-menu"
      to="body"
      :z-index="2600"
      :flip="true"
      :placement="menuPlacement"
      trigger="manual"
      style="border-radius: var(--radius-control); min-width: 148px"
      :x="menuX"
      :y="menuY"
      :show="menuShow"
      :options="menuOptions"
      @select="menuShow = false"
      @clickoutside="menuShow = false"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { NAvatar, NDropdown, NIcon, NSpin, NTooltip, type DropdownOption } from "naive-ui";
import {
  Check,
  CheckCheck,
  CircleAlert,
  Copy,
  Download,
  Ellipsis,
  ExternalLink,
  Eye,
  EyeOff,
  File,
  FileArchive,
  FileAudio,
  FileImage,
  FileText,
  FileVideo,
  FolderOpen,
  Maximize2,
  RotateCw,
  Trash2,
} from "lucide-vue-next";
import {
  extractImExtension,
  formatImFileSize,
  type ImMessageDto,
  type ImMessageModerationAction,
} from "@/types/im";
import { renderIcon } from "@/utils/common";
import defaultAvatarImg from "@/assets/pisamusic_icon_1024.png";

defineOptions({ name: "ImMessageBubble" });

const props = defineProps<{
  message: ImMessageDto;
  isSelf: boolean;
  isAuthor: boolean;
  peerLastReadSeq: number;
  peerAvatar?: string;
  selfAvatar?: string;
  showTimeDivider?: boolean;
  timeDividerText?: string;
}>();

const emit = defineEmits<{
  retry: [message: ImMessageDto];
  previewImage: [message: ImMessageDto];
  moderate: [message: ImMessageDto, action: ImMessageModerationAction];
  fileAction: [message: ImMessageDto, action: "open" | "reveal" | "save-as"];
  copyText: [text: string];
}>();

const menuShow = ref(false);
const menuX = ref(0);
const menuY = ref(0);
const menuPlacement = ref<"bottom-start" | "bottom-end">("bottom-start");

const avatarUrl = computed(() =>
  props.isSelf
    ? props.selfAvatar || defaultAvatarImg
    : props.peerAvatar || defaultAvatarImg,
);

const isSending = computed(() => props.message.localStatus === "sending");
const isFailed = computed(() => props.message.localStatus === "failed");
const isReadByPeer = computed(
  () => props.isSelf && props.message.seq > 0 && props.peerLastReadSeq >= props.message.seq,
);
const isHiddenForUser = computed(
  () => props.isAuthor && props.message.visibility === "hidden",
);
const uploadPercent = computed(() =>
  Math.min(100, Math.max(0, Math.round(props.message.localUploadPercent ?? 0))),
);

const imageSrc = computed(
  () => props.message.payload?.url || props.message.localPreviewUrl || "",
);

const fileDisplayName = computed(
  () => props.message.payload?.fileName || "未命名文件",
);

const fileExt = computed(() =>
  extractImExtension(props.message.payload?.fileName, props.message.payload?.mimeType) ||
  props.message.payload?.ext ||
  "",
);

const fileExtLabel = computed(() => (fileExt.value ? fileExt.value.toUpperCase() : ""));

const formattedFileSize = computed(() =>
  formatImFileSize(props.message.payload?.fileSize || 0),
);

const fileIconComponent = computed(() => {
  const ext = fileExt.value.toLowerCase();
  if (["zip", "rar", "7z", "tar", "gz"].includes(ext)) return FileArchive;
  if (["mp3", "flac", "wav", "m4a", "ogg", "aac"].includes(ext)) return FileAudio;
  if (["mp4", "mov", "mkv", "avi", "webm"].includes(ext)) return FileVideo;
  if (["jpg", "jpeg", "png", "webp", "gif", "bmp", "svg"].includes(ext)) return FileImage;
  if (["pdf", "txt", "md", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "json", "csv", "log"].includes(ext)) {
    return FileText;
  }
  return File;
});

const clockText = computed(() => {
  const ts = props.message.createdAt;
  if (!ts) return "";
  const d = new Date(ts);
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  return `${hh}:${mm}`;
});

const menuOptions = computed<DropdownOption[]>(() => {
  const msg = props.message;
  const opts: DropdownOption[] = [];

  if (msg.messageType === "text" && msg.content) {
    opts.push({
      label: "复制",
      key: "copy",
      icon: renderIcon(Copy, {}, { size: 16 }),
      props: {
        onClick: () => emit("copyText", msg.content),
      },
    });
  }

  if (msg.messageType === "image") {
    if (imageSrc.value) {
      opts.push({
        label: "查看大图",
        key: "preview",
        icon: renderIcon(Maximize2, {}, { size: 16 }),
        props: {
          onClick: () => emit("previewImage", msg),
        },
      });
    }
    if (msg.payload?.url) {
      opts.push({
        label: "另存为",
        key: "save-image",
        icon: renderIcon(Download, {}, { size: 16 }),
        props: {
          onClick: () => emit("fileAction", msg, "save-as"),
        },
      });
    }
  }

  if (msg.messageType === "file" && msg.payload?.url) {
    opts.push(
      {
        label: "打开文件",
        key: "file-open",
        icon: renderIcon(ExternalLink, {}, { size: 16 }),
        props: {
          onClick: () => emit("fileAction", msg, "open"),
        },
      },
      {
        label: "打开所在位置",
        key: "file-reveal",
        icon: renderIcon(FolderOpen, {}, { size: 16 }),
        props: {
          onClick: () => emit("fileAction", msg, "reveal"),
        },
      },
      {
        label: "另存为",
        key: "file-save",
        icon: renderIcon(Download, {}, { size: 16 }),
        props: {
          onClick: () => emit("fileAction", msg, "save-as"),
        },
      },
    );
  }

  if (isFailed.value) {
    opts.push({
      label: "重新发送",
      key: "retry",
      icon: renderIcon(RotateCw, {}, { size: 16 }),
      props: {
        onClick: () => emit("retry", msg),
      },
    });
  }

  if (props.isAuthor && msg.seq > 0) {
    if (opts.length) {
      opts.push({ type: "divider", key: "mod-divider" });
    }
    if (msg.visibility === "hidden") {
      opts.push({
        label: "取消隐藏",
        key: "unhide",
        icon: renderIcon(Eye, {}, { size: 16 }),
        props: {
          onClick: () => emit("moderate", msg, "unhide"),
        },
      });
    } else {
      opts.push({
        label: "对用户隐藏",
        key: "hide",
        icon: renderIcon(EyeOff, {}, { size: 16 }),
        props: {
          onClick: () => emit("moderate", msg, "hide"),
        },
      });
    }
    opts.push({
      label: "删除消息",
      key: "delete",
      icon: renderIcon(Trash2, {}, { size: 16, color: "#ef4444" }),
      props: {
        style: { color: "#ef4444" },
        onClick: () => emit("moderate", msg, "delete"),
      },
    });
  }

  return opts;
});

function clampMenuCoords(rawX: number, rawY: number, preferEnd: boolean) {
  const vw = window.innerWidth || 1280;
  const vh = window.innerHeight || 800;
  const useEnd = preferEnd || rawX > vw - 196;
  menuPlacement.value = useEnd ? "bottom-end" : "bottom-start";
  menuX.value = Math.max(12, Math.min(vw - 12, rawX));
  menuY.value = Math.max(12, Math.min(vh - 12, rawY));
}

function openMenuAtEvent(e: MouseEvent) {
  if (!menuOptions.value.length) return;
  menuShow.value = false;
  void nextTick(() => {
    clampMenuCoords(e.clientX, e.clientY, props.isSelf);
    menuShow.value = true;
  });
}

function openMenuAtButton(e: MouseEvent) {
  if (!menuOptions.value.length) return;
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect();
  menuShow.value = false;
  void nextTick(() => {
    const anchorX = props.isSelf ? rect.right : rect.left;
    clampMenuCoords(anchorX, rect.bottom + 4, props.isSelf);
    menuShow.value = true;
  });
}

function handleImageClick() {
  if (!imageSrc.value) return;
  emit("previewImage", props.message);
}

function handleFileCardClick() {
  if (!props.message.payload?.url || isSending.value) return;
  emit("fileAction", props.message, "open");
}
</script>

<style scoped lang="scss">
.im-bubble-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.im-time-divider {
  display: flex;
  justify-content: center;
  margin: 8px 0 4px;

  span {
    padding: 2px 10px;
    border-radius: var(--radius-pill);
    background: var(--surface-input);
    color: var(--text-tertiary);
    font-size: 11px;
    line-height: 1.5;
    user-select: none;
  }
}

.im-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 2px 0;

  &.is-self {
    flex-direction: row-reverse;

    .im-col {
      align-items: flex-end;
    }

    .im-meta-row {
      flex-direction: row-reverse;
    }
  }

  &.is-hidden-for-user {
    .im-bubble {
      opacity: 0.52;
      filter: saturate(0.65);
    }
  }

  &:hover .im-more-btn {
    opacity: 1;
  }
}

.im-avatar {
  flex-shrink: 0;
  border: 1px solid var(--border-subtle);

  :deep(img) {
    object-fit: cover;
  }
}

.im-col {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  max-width: min(74%, 460px);
  min-width: 0;
}

.im-hidden-tag {
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: 11px;
  color: var(--text-tertiary);
  background: var(--surface-input);
  border: 1px dashed var(--border-subtle);
  user-select: none;
}

.im-bubble-line {
  display: flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
}

.im-more-btn {
  opacity: 0;
  width: 26px;
  height: 26px;
  border: none;
  border-radius: 50%;
  background: transparent;
  color: var(--text-tertiary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  flex-shrink: 0;
  transition: opacity 0.16s ease, background-color 0.16s ease, color 0.16s ease;

  &:hover {
    background: var(--surface-control-hover);
    color: var(--text-primary);
  }
}

.im-bubble {
  border-radius: 14px;
  transition: opacity 0.18s ease, box-shadow 0.18s ease;
}

.im-bubble-text {
  padding: 9px 13px;
  font-size: 13.5px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
  user-select: text;
  background: var(--surface-card);
  color: var(--text-primary);
  border: 1px solid var(--border-subtle);

  &.is-self {
    background: var(--color-primary);
    color: var(--text-on-accent, #ffffff);
    border-color: transparent;
  }
}

.im-bubble-image {
  position: relative;
  overflow: hidden;
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  cursor: pointer;
  line-height: 0;
  max-width: 240px;

  &:hover .im-image-thumb {
    transform: scale(1.02);
  }
}

.im-image-thumb {
  display: block;
  max-width: 240px;
  max-height: 260px;
  min-width: 72px;
  min-height: 72px;
  object-fit: cover;
  transition: transform 0.2s ease;
}

.im-image-placeholder {
  width: 140px;
  height: 96px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
  font-size: 12px;
  line-height: 1.4;
}

.im-original-badge {
  position: absolute;
  top: 6px;
  left: 6px;
  padding: 1px 6px;
  border-radius: 6px;
  background: rgba(15, 23, 42, 0.62);
  backdrop-filter: blur(6px);
  color: #ffffff;
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1.45;
  pointer-events: none;
}

.im-upload-mask {
  position: absolute;
  inset: 0;
  background: rgba(15, 23, 42, 0.56);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: #ffffff;
}

.im-upload-percent {
  font-size: 12px;
  font-weight: 700;
  line-height: 1;
}

.im-bubble-file {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 220px;
  max-width: 310px;
  padding: 10px 12px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  color: var(--text-primary);

  &.is-clickable {
    cursor: pointer;

    &:hover {
      border-color: color-mix(in srgb, var(--color-primary) 42%, var(--border-subtle));
      background: var(--surface-row-hover);
    }
  }

  &.is-self {
    border-color: color-mix(in srgb, var(--color-primary) 28%, var(--border-subtle));
  }
}

.file-icon-box {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: color-mix(in srgb, var(--color-primary) 12%, transparent);
  color: var(--color-primary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.file-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.file-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.file-ext {
  padding: 0 5px;
  border-radius: 4px;
  background: var(--surface-input);
  font-size: 10px;
  font-weight: 600;
  color: var(--text-secondary);
}

.file-progress-text {
  color: var(--color-primary);
  font-weight: 600;
}

.file-progress-track {
  height: 3px;
  border-radius: 999px;
  background: var(--surface-input);
  overflow: hidden;
}

.file-progress-bar {
  height: 100%;
  border-radius: 999px;
  background: var(--color-primary);
  transition: width 0.16s ease;
}

.file-quick-actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  flex-shrink: 0;
}

.file-mini-btn {
  width: 26px;
  height: 26px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;

  &:hover {
    background: var(--surface-control-hover);
    color: var(--color-primary);
  }
}

.im-meta-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 2px;
  font-size: 11px;
  color: var(--text-tertiary);
  user-select: none;
}

.im-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;

  &.is-read {
    color: var(--color-primary);
  }

  &.is-sent,
  &.is-sending {
    color: var(--text-tertiary);
  }

  &.is-failed {
    border: none;
    padding: 0;
    background: transparent;
    color: #ef4444;
    font: inherit;
    cursor: pointer;

    &:hover {
      text-decoration: underline;
    }
  }
}
</style>
