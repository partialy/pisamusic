<template>
  <n-modal
    :show="imStore.modalVisible"
    transform-origin="center"
    :auto-focus="false"
    :trap-focus="false"
    :mask-closable="true"
    :close-on-esc="true"
    @update:show="handleModalUpdate"
  >
    <section
      class="im-modal-shell"
      :class="{ 'is-author-layout': imStore.isAuthor }"
      role="dialog"
      aria-modal="true"
      aria-label="联系作者"
    >
      <div class="im-modal-surface">
      <!-- 作者端左侧会话栏 -->
      <aside v-if="imStore.isAuthor" class="im-sidebar">
        <div class="sidebar-top">
          <div class="sidebar-title-row">
            <span class="sidebar-title">会话</span>
            <span v-if="imStore.totalUnreadCount > 0" class="sidebar-unread-pill">
              {{ imStore.totalUnreadCount > 99 ? "99+" : imStore.totalUnreadCount }}
            </span>
          </div>
          <n-button
            quaternary
            circle
            size="small"
            title="刷新会话"
            :loading="imStore.conversationsLoading"
            @click="imStore.loadConversations(true)"
          >
            <template #icon>
              <n-icon :component="RefreshCw" :size="15" />
            </template>
          </n-button>
        </div>

        <div class="sidebar-controls">
          <AppSegmentedControl
            :model-value="imStore.conversationTab"
            label="会话分组"
            :options="tabOptions"
            size="compact"
            block
            @update:model-value="handleTabChange"
          />

          <div class="sidebar-search-box">
            <n-icon :component="Search" :size="14" class="sidebar-search-icon" />
            <input
              v-model="searchInput"
              type="text"
              class="sidebar-search-input"
              placeholder="搜索用户"
              autocomplete="off"
              spellcheck="false"
            />
            <button
              v-if="searchInput"
              type="button"
              class="sidebar-search-clear"
              title="清空搜索"
              @click="searchInput = ''"
            >
              <n-icon :component="X" :size="12" />
            </button>
          </div>
        </div>

        <div class="conv-list">
          <div
            v-if="imStore.conversationsLoading && !imStore.conversations.length"
            class="conv-empty"
          >
            <n-spin size="small" />
          </div>

          <template v-else-if="imStore.conversations.length">
            <button
              v-for="conv in imStore.conversations"
              :key="conv.rowKey || conv.id || conv.conversationKey"
              type="button"
              class="conv-item"
              :class="{ active: conv.id === imStore.activeConversationId }"
              @click="handleSelectConv(conv)"
              @contextmenu.prevent="openConvContextMenu($event, conv)"
            >
              <div class="conv-avatar-wrap">
                <n-avatar
                  round
                  :size="38"
                  :src="conv.peerProfile?.avatarUrl || defaultAvatarImg"
                />
                <span
                  class="presence-dot"
                  :class="{ online: Boolean(conv.presence?.online) }"
                />
              </div>

              <div class="conv-info">
                <div class="conv-line-top">
                  <span class="conv-name" :title="conv.peerProfile?.displayName || '用户'">
                    {{ conv.peerProfile?.displayName || "用户" }}
                  </span>
                  <span v-if="isConvMuted(conv)" class="conv-muted-tag">禁言</span>
                  <span class="conv-time">{{ formatConvTime(conv.lastMessage?.createdAt || conv.updatedAt) }}</span>
                </div>
                <div class="conv-line-bottom">
                  <span class="conv-preview">{{ conv.lastMessage?.preview || "暂无消息" }}</span>
                  <span v-if="conv.unreadCount > 0" class="conv-unread">
                    {{ conv.unreadCount > 99 ? "99+" : conv.unreadCount }}
                  </span>
                </div>
              </div>
            </button>

            <div v-if="imStore.conversationsHasMore" class="conv-load-more">
              <n-button
                text
                size="small"
                :loading="imStore.conversationsLoading"
                @click="imStore.loadConversations(false)"
              >
                加载更多
              </n-button>
            </div>
          </template>

          <div v-else class="conv-empty">
            <n-empty size="small" description="暂无会话" />
          </div>
        </div>
      </aside>

      <!-- 右侧聊天主区域 -->
      <div class="im-main">
        <header class="chat-header">
          <div class="chat-peer">
            <template v-if="peerProfile">
              <div class="peer-avatar-wrap">
                <n-avatar
                  round
                  :size="36"
                  :src="peerProfile.avatarUrl || defaultAvatarImg"
                />
                <span class="presence-dot" :class="{ online: peerOnline }" />
              </div>
              <div class="peer-info">
                <div class="peer-name-row">
                  <span class="peer-name">{{ peerProfile.displayName || "作者" }}</span>
                  <span v-if="peerProfile.isOfficial" class="official-badge">官方</span>
                </div>
                <span class="peer-status">{{ peerOnline ? "在线" : "离线" }}</span>
              </div>
            </template>
            <template v-else>
              <div class="peer-info">
                <span class="peer-name">联系作者</span>
              </div>
            </template>
          </div>

          <div class="chat-header-right">
            <button
              v-if="connectionBadge"
              type="button"
              class="conn-pill"
              :class="connectionBadge.cls"
              :title="imStore.connectionError || connectionBadge.label"
              @click="handleReconnect"
            >
              <n-icon v-if="connectionBadge.offline" :component="WifiOff" :size="12" />
              <span>{{ connectionBadge.label }}</span>
            </button>

            <n-dropdown
              v-if="headerMoreOptions.length"
              trigger="click"
              placement="bottom-end"
              :options="headerMoreOptions"
            >
              <n-button quaternary circle size="small" title="更多">
                <template #icon>
                  <n-icon :component="MoreHorizontal" :size="18" />
                </template>
              </n-button>
            </n-dropdown>

            <n-button quaternary circle size="small" title="关闭" @click="imStore.closeImModal()">
              <template #icon>
                <n-icon :component="X" :size="18" />
              </template>
            </n-button>
          </div>
        </header>

        <!-- 功能未开启 -->
        <div v-if="!imStore.configLoading && !imStore.isEnabled" class="chat-placeholder">
          <n-empty description="联系作者暂未开启" />
        </div>

        <!-- 作者未选择会话 -->
        <div
          v-else-if="imStore.isAuthor && !imStore.activeConversationId"
          class="chat-placeholder"
        >
          <n-icon :component="MessageCircle" :size="36" class="placeholder-icon" />
          <span>选择左侧会话开始聊天</span>
        </div>

        <!-- 消息流 + 输入区 -->
        <template v-else>
          <div class="chat-body-wrap">
            <div
              ref="messageListRef"
              class="message-stream"
              @scroll="handleStreamScroll"
            >
              <div v-if="imStore.activeMessagesMeta.hasMore" class="load-older-row">
                <n-button
                  text
                  size="tiny"
                  :loading="imStore.activeMessagesMeta.loading"
                  @click="loadOlderMessages"
                >
                  加载更早消息
                </n-button>
              </div>

              <div
                v-if="imStore.activeMessagesMeta.loading && !imStore.activeMessages.length"
                class="stream-loading"
              >
                <n-spin size="small" />
              </div>

              <div
                v-else-if="!imStore.activeMessages.length"
                class="stream-empty"
              >
                <span>发送消息开始对话</span>
              </div>

              <ImMessageBubble
                v-for="(msg, index) in imStore.activeMessages"
                :key="msg.id || msg.clientMessageId"
                :message="msg"
                :is-self="msg.senderUserId === myUserId"
                :is-author="imStore.isAuthor"
                :peer-last-read-seq="imStore.activeConversation?.peerLastReadSeq ?? 0"
                :peer-avatar="peerProfile?.avatarUrl"
                :self-avatar="myAvatar"
                :show-time-divider="shouldShowTimeDivider(index)"
                :time-divider-text="formatDividerTime(msg.createdAt)"
                @retry="handleRetry"
                @preview-image="handlePreviewImage"
                @moderate="handleModerateRequest"
                @file-action="handleFileAction"
                @copy-text="handleCopyText"
              />
            </div>

            <button
              v-if="showScrollBottomBtn"
              type="button"
              class="scroll-bottom-btn"
              @click="scrollToBottom(true)"
            >
              <n-icon :component="ArrowDown" :size="14" />
              <span>回到底部</span>
            </button>
          </div>

          <!-- 禁言态拦截 -->
          <div v-if="!imStore.isAuthor && imStore.isSelfMuted" class="composer-muted">
            <n-icon :component="ShieldAlert" :size="16" />
            <span>{{ mutedBannerText }}</span>
          </div>

          <!-- 底部输入栏 -->
          <footer v-else class="chat-composer">
            <div class="composer-toolbar">
              <button
                type="button"
                class="toolbar-icon-btn"
                title="发送图片"
                :disabled="!canSend"
                @click="handlePickImages"
              >
                <n-icon :component="ImagePlus" :size="17" />
              </button>
              <button
                type="button"
                class="toolbar-icon-btn"
                title="发送文件"
                :disabled="!canSend"
                @click="handlePickFile"
              >
                <n-icon :component="Paperclip" :size="17" />
              </button>
              <span v-if="showCharCount" class="char-counter" :class="{ over: draftText.length > maxTextLength }">
                {{ draftText.length }} / {{ maxTextLength }}
              </span>
            </div>

            <div class="composer-input-row">
              <textarea
                ref="composerTextareaRef"
                v-model="draftText"
                class="composer-textarea"
                rows="1"
                :disabled="!canSend"
                placeholder="输入消息，Enter 发送，Shift+Enter 换行"
                @input="syncComposerTextareaHeight"
                @keydown="handleTextareaKeydown"
                @paste="handlePaste"
              />
              <n-button
                type="primary"
                round
                class="send-btn"
                :disabled="!canSend || !draftText.trim() || draftText.length > maxTextLength"
                @click="handleSendText"
              >
                <template #icon>
                  <n-icon :component="Send" :size="15" />
                </template>
                发送
              </n-button>
            </div>
          </footer>
        </template>
      </div>
      </div>
    </section>
  </n-modal>

  <n-dropdown
    to="body"
    :z-index="2600"
    :flip="true"
    placement="bottom-start"
    trigger="manual"
    style="border-radius: var(--radius-control); min-width: 144px"
    :x="convMenuX"
    :y="convMenuY"
    :show="convMenuShow"
    :options="convMenuOptions"
    @select="convMenuShow = false"
    @clickoutside="convMenuShow = false"
  />

  <AppModal
    :show="muteModalVisible"
    :title="muteTargetName ? `禁言 · ${muteTargetName}` : '禁言用户'"
    :icon="ShieldBan"
    :width="400"
    :close-disabled="muteSubmitting"
    @update:show="handleMuteModalUpdate"
  >
    <div class="mute-modal-body">
      <div class="mute-field">
        <span class="mute-label">禁言时长</span>
        <div class="mute-duration-grid">
          <button
            v-for="opt in MUTE_DURATION_OPTIONS"
            :key="opt.key"
            type="button"
            class="mute-duration-pill"
            :class="{ active: muteDurationKey === opt.key }"
            :disabled="muteSubmitting"
            @click="muteDurationKey = opt.key"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <div class="mute-field">
        <span class="mute-label">原因（选填）</span>
        <input
          v-model="muteReason"
          type="text"
          class="mute-reason-input"
          maxlength="200"
          :disabled="muteSubmitting"
          placeholder="填写禁言说明"
          autocomplete="off"
        />
      </div>
    </div>

    <template #footer>
      <n-button round secondary :disabled="muteSubmitting" @click="muteModalVisible = false">
        取消
      </n-button>
      <n-button round type="error" :loading="muteSubmitting" @click="confirmMuteUser">
        确认禁言
      </n-button>
    </template>
  </AppModal>

  <!-- 作者用户详情弹窗 -->
  <AppModal
    :show="detailModalVisible"
    title="用户详情"
    :width="420"
    @update:show="handleDetailModalUpdate"
  >
    <div v-if="detailLoading && !detailData" class="user-detail-state">
      <n-spin size="small" />
    </div>
    <div v-else-if="detailError && !detailData" class="user-detail-state">
      <span class="user-detail-error">{{ detailError }}</span>
      <n-button size="small" secondary round @click="reloadUserDetail">重试</n-button>
    </div>
    <div v-else class="user-detail-list">
      <div v-for="item in detailRows" :key="item.label" class="user-detail-row">
        <div class="user-detail-meta">
          <span class="user-detail-label">{{ item.label }}</span>
          <span
            class="user-detail-value"
            :class="{ mono: item.mono, empty: !item.value }"
          >
            {{ item.value || "未绑定" }}
          </span>
        </div>
        <button
          v-if="item.value"
          type="button"
          class="user-detail-copy-btn"
          :title="`复制${item.label}`"
          @click="copyDetailField(item.label, item.value)"
        >
          <n-icon :component="Copy" :size="15" />
        </button>
      </div>
    </div>

    <template #footer>
      <n-button round secondary @click="detailModalVisible = false">关闭</n-button>
    </template>
  </AppModal>

  <AppConfirmDialog
    v-model:show="deleteConfirmVisible"
    title="删除消息"
    content="删除后双方均不可见，确定要删除这条消息吗？"
    confirm-text="删除"
    confirm-type="error"
    @confirm="confirmDeleteMessage"
  />
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from "vue";
import { NAvatar, NButton, NDropdown, NEmpty, NIcon, NModal, NSpin, type DropdownOption } from "naive-ui";
import {
  ArrowDown,
  Copy,
  ImagePlus,
  MessageCircle,
  MoreHorizontal,
  Paperclip,
  RefreshCw,
  Search,
  Send,
  ShieldAlert,
  ShieldBan,
  ShieldCheck,
  User,
  WifiOff,
  X,
} from "lucide-vue-next";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import AppModal from "@/components/common/AppModal.vue";
import ImMessageBubble from "./ImMessageBubble.vue";
import { openImageEditor, pickAndEditImages } from "@/components/imageEditor/useImageEditor";
import { useImStore, useUserStore } from "@/store";
import type { ImConversationDto, ImMessageDto, ImMessageModerationAction, ImUserDetailDto } from "@/types/im";
import { renderIcon } from "@/utils/common";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import defaultAvatarImg from "@/assets/pisamusic_icon_1024.png";
import electronAPI from "@/utils/electron";

defineOptions({ name: "ImChatModal" });

const MUTE_DURATION_OPTIONS = [
  { key: "1h", label: "1 小时", ms: 60 * 60 * 1000 },
  { key: "24h", label: "24 小时", ms: 24 * 60 * 60 * 1000 },
  { key: "7d", label: "7 天", ms: 7 * 24 * 60 * 60 * 1000 },
  { key: "forever", label: "永久", ms: null },
] as const;

type MuteDurationKey = (typeof MUTE_DURATION_OPTIONS)[number]["key"];

const imStore = useImStore();
const userStore = useUserStore();

const messageListRef = ref<HTMLElement | null>(null);
const composerTextareaRef = ref<HTMLTextAreaElement | null>(null);
const draftText = ref("");
const searchInput = ref("");
const showScrollBottomBtn = ref(false);
const deleteConfirmVisible = ref(false);
const pendingDeleteMsg = ref<ImMessageDto | null>(null);

const convMenuShow = ref(false);
const convMenuX = ref(0);
const convMenuY = ref(0);
const convMenuTarget = ref<ImConversationDto | null>(null);

const muteModalVisible = ref(false);
const muteSubmitting = ref(false);
const muteTargetUserId = ref("");
const muteTargetName = ref("");
const muteDurationKey = ref<MuteDurationKey>("24h");
const muteReason = ref("");

const detailModalVisible = ref(false);
const detailLoading = ref(false);
const detailError = ref("");
const detailData = ref<ImUserDetailDto | null>(null);
const detailTargetUserId = ref("");
let detailRequestSeq = 0;

let searchDebounceTimer: ReturnType<typeof setTimeout> | null = null;
let loadingOlderGuard = false;

const myUserId = computed(() => userStore.userInfo.id || "");
const myAvatar = computed(
  () => userStore.userInfo.avatarUrl || userStore.userInfo.avatar || defaultAvatarImg,
);
const maxTextLength = computed(() => imStore.config?.maxTextLength || 2000);
const showCharCount = computed(() => draftText.value.length >= Math.floor(maxTextLength.value * 0.8));
const canSend = computed(
  () =>
    Boolean(imStore.activeConversationId) &&
    imStore.isEnabled &&
    (imStore.isAuthor || !imStore.isSelfMuted),
);

const peerProfile = computed(
  () => imStore.activeConversation?.peerProfile ?? (!imStore.isAuthor ? imStore.config?.author ?? null : null),
);
const peerOnline = computed(() => Boolean(imStore.activeConversation?.presence?.online));

const tabOptions = computed(() => [
  {
    value: "active" as const,
    label: "活跃",
    badge: imStore.unread.activeUnreadCount > 0 ? imStore.unread.activeUnreadCount : undefined,
  },
  {
    value: "archived" as const,
    label: "归档",
    badge: imStore.unread.archivedUnreadCount > 0 ? imStore.unread.archivedUnreadCount : undefined,
  },
]);

const connectionBadge = computed(() => {
  const state = imStore.connectionState;
  if (state === "connected") return null;
  if (state === "connecting") return { label: "连接中", cls: "is-warn", offline: false };
  if (state === "reconnecting") return { label: "重连中", cls: "is-warn", offline: false };
  return { label: "未连接", cls: "is-off", offline: true };
});

const mutedBannerText = computed(() => {
  const mute = imStore.config?.mute;
  if (!mute?.muted) return "";
  const timePart = mute.forever
    ? "永久禁言"
    : mute.mutedUntil
      ? `禁言至 ${formatFullDateTime(mute.mutedUntil)}`
      : "当前已被禁言";
  return mute.reason ? `${timePart} · ${mute.reason}` : timePart;
});

function handleModalUpdate(val: boolean) {
  if (!val) imStore.closeImModal();
}

function isConvMuted(conv: ImConversationDto | null | undefined): boolean {
  const mute = conv?.muted;
  if (!mute?.muted) return false;
  if (mute.forever) return true;
  return typeof mute.mutedUntil === "number" ? mute.mutedUntil > Date.now() : true;
}

function buildAuthorPeerMenuOptions(conv: ImConversationDto | null | undefined): DropdownOption[] {
  const targetUserId = conv?.peerProfile?.userId;
  if (!imStore.isAuthor || !conv || !targetUserId || targetUserId === myUserId.value) return [];
  const opts: DropdownOption[] = [
    {
      label: "用户详情",
      key: "user-detail",
      icon: renderIcon(User, {}, { size: 16 }),
      props: {
        onClick: () => openUserDetailModal(conv),
      },
    },
  ];
  if (!conv.archived) {
    const muted = isConvMuted(conv);
    if (muted) {
      opts.push(
        {
          label: "调整禁言",
          key: "mute-edit",
          icon: renderIcon(ShieldBan, {}, { size: 16 }),
          props: {
            onClick: () => openMuteModal(conv),
          },
        },
        {
          label: "解除禁言",
          key: "unmute",
          icon: renderIcon(ShieldCheck, {}, { size: 16, color: "#18a058" }),
          props: {
            style: { color: "#18a058" },
            onClick: () => void imStore.unmuteUser(targetUserId),
          },
        },
      );
    } else {
      opts.push({
        label: "禁言用户",
        key: "mute",
        icon: renderIcon(ShieldBan, {}, { size: 16, color: "#ef4444" }),
        props: {
          style: { color: "#ef4444" },
          onClick: () => openMuteModal(conv),
        },
      });
    }
  }
  return opts;
}

const convMenuOptions = computed<DropdownOption[]>(() => buildAuthorPeerMenuOptions(convMenuTarget.value));
const headerMoreOptions = computed<DropdownOption[]>(() => buildAuthorPeerMenuOptions(imStore.activeConversation));

const detailRows = computed(() => [
  { label: "用户名", value: detailData.value?.username?.trim() || "", mono: false },
  { label: "手机号", value: detailData.value?.phone?.trim() || "", mono: false },
  { label: "邮箱", value: detailData.value?.email?.trim() || "", mono: false },
  { label: "用户 ID", value: detailData.value?.userId?.trim() || detailTargetUserId.value, mono: true },
]);

async function fetchUserDetail(userId: string) {
  const reqId = ++detailRequestSeq;
  detailLoading.value = true;
  detailError.value = "";
  try {
    const data = await imStore.getUserDetail(userId);
    if (reqId === detailRequestSeq) {
      detailData.value = data;
    }
  } catch (error) {
    if (reqId === detailRequestSeq) {
      detailError.value = getUserErrorMessage(error);
    }
  } finally {
    if (reqId === detailRequestSeq) {
      detailLoading.value = false;
    }
  }
}

function openUserDetailModal(conv: ImConversationDto) {
  const userId = conv.peerProfile?.userId;
  if (!userId) return;
  detailTargetUserId.value = userId;
  detailData.value = null;
  detailError.value = "";
  detailModalVisible.value = true;
  void fetchUserDetail(userId);
}

function reloadUserDetail() {
  if (!detailTargetUserId.value) return;
  void fetchUserDetail(detailTargetUserId.value);
}

function handleDetailModalUpdate(val: boolean) {
  detailModalVisible.value = val;
  if (!val) {
    detailRequestSeq += 1;
    detailLoading.value = false;
  }
}

async function copyDetailField(label: string, value: string) {
  try {
    await navigator.clipboard.writeText(value);
    window.$message?.success(`已复制${label}`);
  } catch {
    window.$message?.error("复制失败");
  }
}

function openConvContextMenu(e: MouseEvent, conv: ImConversationDto) {
  if (!imStore.isAuthor || !conv.peerProfile?.userId) return;
  convMenuShow.value = false;
  convMenuTarget.value = conv;
  void nextTick(() => {
    const vw = window.innerWidth || 1280;
    const vh = window.innerHeight || 800;
    convMenuX.value = Math.max(12, Math.min(vw - 12, e.clientX));
    convMenuY.value = Math.max(12, Math.min(vh - 12, e.clientY));
    convMenuShow.value = true;
  });
}

function openMuteModal(conv: ImConversationDto) {
  const userId = conv.peerProfile?.userId;
  if (!userId) return;
  muteTargetUserId.value = userId;
  muteTargetName.value = conv.peerProfile?.displayName || "用户";
  muteDurationKey.value = conv.muted?.forever ? "forever" : "24h";
  muteReason.value = conv.muted?.reason || "";
  muteModalVisible.value = true;
}

function handleMuteModalUpdate(val: boolean) {
  if (!muteSubmitting.value) muteModalVisible.value = val;
}

async function confirmMuteUser() {
  if (!muteTargetUserId.value || muteSubmitting.value) return;
  const preset = MUTE_DURATION_OPTIONS.find((item) => item.key === muteDurationKey.value);
  const mutedUntil = preset?.ms ? Date.now() + preset.ms : null;
  muteSubmitting.value = true;
  try {
    const ok = await imStore.muteUser(muteTargetUserId.value, {
      mutedUntil,
      reason: muteReason.value.trim(),
    });
    if (ok) muteModalVisible.value = false;
  } finally {
    muteSubmitting.value = false;
  }
}

function handleTabChange(tab: "active" | "archived") {
  void imStore.setConversationTab(tab);
}

watch(searchInput, (val) => {
  if (searchDebounceTimer) clearTimeout(searchDebounceTimer);
  searchDebounceTimer = setTimeout(() => {
    void imStore.searchConversations(val);
  }, 260);
});

function handleSelectConv(conv: ImConversationDto) {
  if (!conv.id || conv.id === imStore.activeConversationId) return;
  void imStore.selectConversation(conv.id);
}

function handleReconnect() {
  if (imStore.connectionState === "disconnected" && !imStore.fatalErrorCode) {
    void electronAPI.connectImSocket();
  }
}

function isNearBottom(): boolean {
  const el = messageListRef.value;
  if (!el) return true;
  return el.scrollHeight - el.scrollTop - el.clientHeight < 140;
}

function scrollToBottom(smooth = false) {
  const el = messageListRef.value;
  if (!el) return;
  el.scrollTo({
    top: el.scrollHeight,
    behavior: smooth ? "smooth" : "auto",
  });
  showScrollBottomBtn.value = false;
}

async function loadOlderMessages() {
  const convId = imStore.activeConversationId;
  const el = messageListRef.value;
  if (!convId || !el || loadingOlderGuard || !imStore.activeMessagesMeta.hasMore) return;
  loadingOlderGuard = true;
  const prevHeight = el.scrollHeight;
  const prevTop = el.scrollTop;
  try {
    await imStore.loadMessages(convId, { older: true });
    await nextTick();
    const diff = el.scrollHeight - prevHeight;
    el.scrollTop = prevTop + diff;
  } finally {
    loadingOlderGuard = false;
  }
}

function handleStreamScroll() {
  const el = messageListRef.value;
  if (!el) return;
  showScrollBottomBtn.value = !isNearBottom();
  if (el.scrollTop <= 24 && imStore.activeMessagesMeta.hasMore && !imStore.activeMessagesMeta.loading) {
    void loadOlderMessages();
  }
}

function shouldShowTimeDivider(index: number): boolean {
  const list = imStore.activeMessages;
  const cur = list[index];
  if (!cur?.createdAt) return false;
  if (index === 0) return true;
  const prev = list[index - 1];
  if (!prev?.createdAt) return true;
  return cur.createdAt - prev.createdAt >= 5 * 60 * 1000;
}

function formatDividerTime(ts: number): string {
  if (!ts) return "";
  const d = new Date(ts);
  const now = new Date();
  const sameDay =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate();
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  if (sameDay) return `${hh}:${mm}`;
  const sameYear = d.getFullYear() === now.getFullYear();
  const md = `${d.getMonth() + 1}月${d.getDate()}日 ${hh}:${mm}`;
  return sameYear ? md : `${d.getFullYear()}年${md}`;
}

function formatConvTime(ts?: number): string {
  if (!ts) return "";
  const d = new Date(ts);
  const now = new Date();
  const sameDay =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate();
  if (sameDay) {
    return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
  }
  return `${d.getMonth() + 1}/${d.getDate()}`;
}

function formatFullDateTime(ts: number): string {
  const d = new Date(ts);
  const yyyy = d.getFullYear();
  const mo = String(d.getMonth() + 1).padStart(2, "0");
  const dd = String(d.getDate()).padStart(2, "0");
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  return `${yyyy}-${mo}-${dd} ${hh}:${mm}`;
}

const COMPOSER_MAX_ROWS = 5;

function syncComposerTextareaHeight() {
  const el = composerTextareaRef.value;
  if (!el) return;
  el.style.height = "auto";
  const style = window.getComputedStyle(el);
  const lineHeight = parseFloat(style.lineHeight) || 20;
  const paddingY = (parseFloat(style.paddingTop) || 0) + (parseFloat(style.paddingBottom) || 0);
  const borderY = (parseFloat(style.borderTopWidth) || 0) + (parseFloat(style.borderBottomWidth) || 0);
  const minHeight = Math.ceil(lineHeight + paddingY + borderY);
  const maxHeight = Math.ceil(lineHeight * COMPOSER_MAX_ROWS + paddingY + borderY);
  const targetHeight = Math.min(maxHeight, Math.max(minHeight, el.scrollHeight));
  el.style.height = `${targetHeight}px`;
  el.style.overflowY = el.scrollHeight > maxHeight ? "auto" : "hidden";
}

function handleTextareaKeydown(e: KeyboardEvent) {
  if (e.key === "Enter" && !e.shiftKey && !e.isComposing) {
    e.preventDefault();
    void handleSendText();
  }
}

watch(draftText, () => {
  void nextTick(syncComposerTextareaHeight);
});

async function handleSendText() {
  if (!canSend.value) return;
  const text = draftText.value.trim();
  if (!text) return;
  if (text.length > maxTextLength.value) {
    window.$message?.warning(`单条消息最多 ${maxTextLength.value} 字`);
    return;
  }
  draftText.value = "";
  await imStore.sendTextMessage(text);
  await nextTick();
  scrollToBottom();
}

async function handlePickImages() {
  if (!canSend.value) return;
  const edited = await pickAndEditImages({
    allowOriginalToggle: true,
    maxCount: 9,
    allowAdd: true,
    confirmText: "发送",
    accept: "image/*",
  });
  if (!edited?.items.length) return;
  await imStore.sendImageFiles(
    edited.items.map((item) => item.file),
    edited.sendOriginal,
  );
  await nextTick();
  scrollToBottom();
}

async function handlePickFile() {
  if (!canSend.value) return;
  await imStore.pickAndSendFile();
  await nextTick();
  scrollToBottom();
}

async function handlePaste(e: ClipboardEvent) {
  if (!canSend.value) return;
  const items = Array.from(e.clipboardData?.items ?? []);
  const imageFiles: File[] = [];
  for (const item of items) {
    if (item.kind === "file" && item.type.startsWith("image/")) {
      const f = item.getAsFile();
      if (f && f.size > 0) imageFiles.push(f);
    }
  }
  if (!imageFiles.length) return;
  e.preventDefault();
  const edited = await openImageEditor({
    files: imageFiles,
    allowOriginalToggle: true,
    maxCount: 9,
    allowAdd: true,
    confirmText: "发送",
    accept: "image/*",
  });
  if (!edited?.items.length) return;
  await imStore.sendImageFiles(
    edited.items.map((item) => item.file),
    edited.sendOriginal,
  );
  await nextTick();
  scrollToBottom();
}

function handleRetry(msg: ImMessageDto) {
  if (!imStore.activeConversationId) return;
  void imStore.retryFailedMessage(imStore.activeConversationId, msg.clientMessageId);
}

function handlePreviewImage(msg: ImMessageDto) {
  if (!imStore.activeConversationId) return;
  imStore.openImagePreview(imStore.activeConversationId, msg.id || msg.clientMessageId);
}

function handleModerateRequest(msg: ImMessageDto, action: ImMessageModerationAction) {
  if (!imStore.activeConversationId || !msg.id) return;
  if (action === "delete") {
    pendingDeleteMsg.value = msg;
    deleteConfirmVisible.value = true;
    return;
  }
  void imStore.moderateMessage(imStore.activeConversationId, msg.id, action);
}

function confirmDeleteMessage() {
  const msg = pendingDeleteMsg.value;
  pendingDeleteMsg.value = null;
  if (!msg || !imStore.activeConversationId) return;
  void imStore.moderateMessage(imStore.activeConversationId, msg.id, "delete");
}

async function handleFileAction(msg: ImMessageDto, action: "open" | "reveal" | "save-as") {
  const url = msg.payload?.url;
  if (!url) return;
  try {
    const res = await electronAPI.handleImAttachmentFileAction({
      url,
      fileName: msg.payload?.fileName || `attachment_${msg.seq || Date.now()}`,
      fileId: msg.payload?.fileId,
      action,
    });
    if (action === "save-as" && res?.ok && !res.canceled) {
      window.$message?.success("已保存文件");
    }
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  }
}

async function handleCopyText(text: string) {
  try {
    await navigator.clipboard.writeText(text);
    window.$message?.success("已复制");
  } catch {
    window.$message?.error("复制失败");
  }
}

watch(
  () => [imStore.modalVisible, imStore.activeConversationId] as const,
  async ([visible, convId]) => {
    if (!visible || !convId) return;
    await nextTick();
    scrollToBottom();
  },
);

watch(
  () => {
    const list = imStore.activeMessages;
    const last = list[list.length - 1];
    return `${imStore.activeConversationId}:${list.length}:${last?.id || last?.clientMessageId || ""}`;
  },
  async () => {
    if (!imStore.modalVisible || loadingOlderGuard) return;
    const wasNear = isNearBottom();
    const list = imStore.activeMessages;
    const last = list[list.length - 1];
    const fromSelf = last?.senderUserId === myUserId.value;
    if (wasNear || fromSelf) {
      await nextTick();
      scrollToBottom();
    } else {
      showScrollBottomBtn.value = true;
    }
  },
);

onBeforeUnmount(() => {
  if (searchDebounceTimer) clearTimeout(searchDebounceTimer);
});
</script>

<style scoped lang="scss">
// 根节点作为 Naive UI 模态浮层挂载点（modalBodyInjectionKey），禁止设置 overflow: hidden，避免裁切下拉菜单与提示浮层。
.im-modal-shell {
  width: min(680px, calc(100vw - 40px));
  height: min(660px, calc(100vh - 56px));
  border-radius: var(--radius-control);
  background: var(--surface-modal);
  backdrop-filter: var(--glass-blur, blur(26px));
  -webkit-backdrop-filter: var(--glass-blur, blur(26px));
  border: 1px solid var(--border-modal);
  box-shadow: var(--shadow-modal);
  display: flex;
  color: var(--text-primary);
  -webkit-app-region: no-drag;

  &.is-author-layout {
    width: min(980px, calc(100vw - 40px));
    height: min(680px, calc(100vh - 56px));
  }
}

.im-modal-surface {
  flex: 1 1 0%;
  width: 100%;
  height: 100%;
  min-width: 0;
  min-height: 0;
  display: flex;
  border-radius: calc(var(--radius-control) - 1px);
  overflow: hidden;
}

.im-sidebar {
  width: 276px;
  flex-shrink: 0;
  border-right: 1px solid var(--border-subtle);
  background: var(--surface-panel);
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.sidebar-top {
  height: 56px;
  padding: 0 12px 0 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.sidebar-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.sidebar-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--text-primary);
}

.sidebar-unread-pill {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: #ef4444;
  color: #ffffff;
  font-size: 11px;
  font-weight: 700;
  line-height: 1.4;
}

.sidebar-controls {
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.conv-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 2px;

  &::-webkit-scrollbar {
    width: 5px;
  }

  &::-webkit-scrollbar-thumb {
    background: var(--surface-control-hover);
    border-radius: 999px;
  }
}

.conv-item {
  width: 100%;
  border: 1px solid transparent;
  border-radius: 10px;
  padding: 9px 10px;
  background: transparent;
  display: flex;
  align-items: center;
  gap: 10px;
  text-align: left;
  cursor: pointer;
  color: inherit;
  transition: background-color 0.15s ease, border-color 0.15s ease;

  &:hover {
    background: var(--surface-row-hover);
  }

  &.active {
    background: var(--surface-row-selected);
    border-color: var(--border-row-selected);
  }
}

.conv-avatar-wrap,
.peer-avatar-wrap {
  position: relative;
  display: inline-flex;
  flex-shrink: 0;

  :deep(img) {
    object-fit: cover;
  }
}

.presence-dot {
  position: absolute;
  right: 0;
  bottom: 0;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: var(--text-tertiary);
  border: 2px solid var(--surface-solid);

  &.online {
    background: #22c55e;
  }
}

.conv-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.conv-line-top,
.conv-line-bottom {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.conv-name {
  flex: 1;
  min-width: 0;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conv-muted-tag {
  padding: 0 5px;
  border-radius: 4px;
  font-size: 10px;
  color: #ef4444;
  background: rgba(239, 68, 68, 0.12);
  flex-shrink: 0;
}

.conv-time {
  font-size: 11px;
  color: var(--text-tertiary);
  flex-shrink: 0;
}

.conv-preview {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conv-unread {
  min-width: 17px;
  height: 17px;
  padding: 0 5px;
  border-radius: 999px;
  background: #ef4444;
  color: #ffffff;
  font-size: 10.5px;
  font-weight: 700;
  line-height: 17px;
  text-align: center;
  flex-shrink: 0;
}

.conv-load-more,
.conv-empty {
  padding: 18px 8px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.im-main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.chat-header {
  height: 56px;
  padding: 0 14px 0 16px;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-shrink: 0;
  user-select: none;
}

.chat-peer {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.peer-info {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.peer-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.peer-name {
  font-size: 14.5px;
  font-weight: 700;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.official-badge {
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: 10.5px;
  font-weight: 700;
  color: var(--color-primary);
  background: color-mix(in srgb, var(--color-primary) 14%, transparent);
  flex-shrink: 0;
}

.peer-status {
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.chat-header-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.conn-pill {
  height: 24px;
  padding: 0 9px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-secondary);
  font-size: 11.5px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  cursor: pointer;

  &.is-off {
    color: #ef4444;
    border-color: rgba(239, 68, 68, 0.3);
    background: rgba(239, 68, 68, 0.08);
  }
}

.chat-placeholder {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--text-tertiary);
  font-size: 13px;
}

.placeholder-icon {
  opacity: 0.45;
}

.chat-body-wrap {
  position: relative;
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.message-stream {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 14px 18px 18px;
  display: flex;
  flex-direction: column;
  gap: 10px;

  &::-webkit-scrollbar {
    width: 6px;
  }

  &::-webkit-scrollbar-thumb {
    background: var(--surface-control-hover);
    border-radius: 999px;
  }
}

.load-older-row,
.stream-loading,
.stream-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 8px 0;
  font-size: 12px;
  color: var(--text-tertiary);
}

.stream-empty {
  margin: auto 0;
}

.scroll-bottom-btn {
  position: absolute;
  right: 18px;
  bottom: 14px;
  height: 30px;
  padding: 0 11px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-elevated);
  color: var(--text-primary);
  box-shadow: var(--shadow-card);
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    border-color: var(--color-primary);
    color: var(--color-primary);
  }
}

.composer-muted {
  padding: 14px 18px;
  border-top: 1px solid var(--border-subtle);
  background: rgba(239, 68, 68, 0.08);
  color: #ef4444;
  font-size: 13px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  flex-shrink: 0;
}

.chat-composer {
  border-top: 1px solid var(--border-subtle);
  padding: 8px 14px 12px;
  background: var(--surface-panel);
  display: flex;
  flex-direction: column;
  gap: 6px;
  flex-shrink: 0;
}

.composer-toolbar {
  display: flex;
  align-items: center;
  gap: 4px;
}

.toolbar-icon-btn {
  width: 30px;
  height: 30px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;

  &:hover:not(:disabled) {
    background: var(--surface-control-hover);
    color: var(--color-primary);
  }

  &:disabled {
    opacity: 0.4;
    cursor: not-allowed;
  }
}

.char-counter {
  margin-left: auto;
  font-size: 11px;
  color: var(--text-tertiary);

  &.over {
    color: #ef4444;
    font-weight: 600;
  }
}

.composer-input-row {
  display: flex;
  align-items: flex-end;
  gap: 10px;
}

.composer-textarea {
  flex: 1;
  min-height: 38px;
  padding: 8px 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  font: inherit;
  font-size: 13.5px;
  line-height: 1.45;
  resize: none;
  overflow-y: hidden;
  outline: none;
  box-sizing: border-box;
  user-select: text;
  -webkit-user-select: text;
  transition: border-color 0.16s ease;

  &::placeholder {
    color: var(--text-tertiary);
  }

  &:focus {
    border-color: var(--color-primary);
  }
}

.send-btn {
  flex-shrink: 0;
  height: 36px;
  padding: 0 16px;
}

.sidebar-search-box {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 10px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  transition: border-color 0.16s ease, background-color 0.16s ease;
  -webkit-app-region: no-drag;

  &:focus-within {
    border-color: var(--color-primary);
  }
}

.sidebar-search-icon {
  color: var(--text-tertiary);
  flex-shrink: 0;
}

.sidebar-search-input {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: none;
  outline: none;
  background: transparent;
  color: var(--text-primary);
  font: inherit;
  font-size: 12.5px;
  line-height: 1;
  user-select: text;
  -webkit-user-select: text;
  pointer-events: auto;

  &::placeholder {
    color: var(--text-tertiary);
  }
}

.sidebar-search-clear {
  width: 18px;
  height: 18px;
  border: none;
  border-radius: 50%;
  background: var(--surface-control-hover);
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  flex-shrink: 0;

  &:hover {
    color: var(--text-primary);
  }
}

.mute-modal-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.mute-field {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.mute-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.mute-duration-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
}

.mute-duration-pill {
  height: 34px;
  border-radius: 10px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-secondary);
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.15s ease;

  &:hover:not(:disabled) {
    border-color: var(--color-primary);
    color: var(--text-primary);
  }

  &.active {
    background: color-mix(in srgb, #ef4444 14%, transparent);
    border-color: rgba(239, 68, 68, 0.55);
    color: #ef4444;
  }

  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}

.mute-reason-input {
  width: 100%;
  height: 36px;
  padding: 0 12px;
  border-radius: 10px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  font: inherit;
  font-size: 13px;
  outline: none;
  box-sizing: border-box;
  user-select: text;
  -webkit-user-select: text;
  transition: border-color 0.16s ease;

  &::placeholder {
    color: var(--text-tertiary);
  }

  &:focus {
    border-color: var(--color-primary);
  }
}

.user-detail-state {
  min-height: 120px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
}

.user-detail-error {
  font-size: 13px;
  color: var(--text-secondary);
}

.user-detail-list {
  display: flex;
  flex-direction: column;
  border-radius: 12px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  overflow: hidden;
}

.user-detail-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 11px 14px;

  & + .user-detail-row {
    border-top: 1px solid var(--border-subtle);
  }
}

.user-detail-meta {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.user-detail-label {
  font-size: 12px;
  color: var(--text-tertiary);
}

.user-detail-value {
  font-size: 13.5px;
  color: var(--text-primary);
  word-break: break-all;
  user-select: text;
  -webkit-user-select: text;

  &.mono {
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
    font-size: 12.5px;
  }

  &.empty {
    color: var(--text-tertiary);
  }
}

.user-detail-copy-btn {
  flex-shrink: 0;
  width: 30px;
  height: 30px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;

  &:hover {
    background: color-mix(in srgb, var(--text-primary) 8%, transparent);
    color: var(--text-primary);
  }
}
</style>
