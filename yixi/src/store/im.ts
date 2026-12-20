import { computed, h, ref } from "vue";
import { defineStore } from "pinia";
import { NAvatar } from "naive-ui";
import {
  sanitizeImAttachmentPolicy,
  validateImAttachment,
  type ImConnectionEvent,
  type ImConnectionState,
  type ImConversationDto,
  type ImInAppNotifyPayload,
  type ImLastMessageSummary,
  type ImMessageDto,
  type ImMessageModerationAction,
  type ImServerPushEvent,
  type ImUnreadSummaryDto,
  type ImUploadProgressEvent,
  type ImUserConfigDto,
  type ImUserDetailDto,
} from "@/types/im";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import defaultAvatarImg from "@/assets/pisamusic_icon_1024.png";
import { useUserStore } from "./user";

interface ConvMessagesMeta {
  loading: boolean;
  hasMore: boolean;
  snapshotSeq: number;
  total: number;
  loaded: boolean;
}

interface PendingRetryPayload {
  conversationId: string;
  clientMessageId: string;
  kind: "text" | "image" | "file";
  content?: string;
  fileName?: string;
  mimeType?: string;
  data?: ArrayBuffer;
  filePath?: string;
  sendOriginal?: boolean;
  uploadedFileId?: string;
  uploadedIsOriginal?: boolean;
}

const DEFAULT_UNREAD: ImUnreadSummaryDto = {
  unreadCount: 0,
  activeUnreadCount: 0,
  archivedUnreadCount: 0,
  unreadVersion: 0,
};

function createClientMessageId(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `pc_${crypto.randomUUID()}`;
  }
  return `pc_${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;
}

function sortConversations(list: ImConversationDto[]): ImConversationDto[] {
  return [...list].sort((a, b) => {
    if (a.isPinned !== b.isPinned) return a.isPinned ? -1 : 1;
    const ta = a.lastMessage?.createdAt || a.updatedAt || a.createdAt || 0;
    const tb = b.lastMessage?.createdAt || b.updatedAt || b.createdAt || 0;
    return tb - ta;
  });
}

function sortMessages(list: ImMessageDto[]): ImMessageDto[] {
  return [...list].sort((a, b) => {
    const aHasSeq = a.seq > 0;
    const bHasSeq = b.seq > 0;
    if (aHasSeq && bHasSeq && a.seq !== b.seq) return a.seq - b.seq;
    if (aHasSeq !== bHasSeq) return aHasSeq ? -1 : 1;
    return (a.createdAt || 0) - (b.createdAt || 0);
  });
}

export const useImStore = defineStore("im", () => {
  const modalVisible = ref(false);
  const config = ref<ImUserConfigDto | null>(null);
  const configLoading = ref(false);
  const connectionState = ref<ImConnectionState>("disconnected");
  const connectionError = ref("");
  const fatalErrorCode = ref<string | null>(null);
  const unread = ref<ImUnreadSummaryDto>({ ...DEFAULT_UNREAD });

  const conversations = ref<ImConversationDto[]>([]);
  const conversationsLoading = ref(false);
  const conversationsHasMore = ref(false);
  const conversationTab = ref<"active" | "archived">("active");
  const conversationKeyword = ref("");
  const activeConversationId = ref("");

  const messagesByConv = ref<Record<string, ImMessageDto[]>>({});
  const messagesMetaByConv = ref<Record<string, ConvMessagesMeta>>({});
  const retryPayloads = new Map<string, PendingRetryPayload>();
  const uploadIdToMsg = new Map<string, { conversationId: string; clientMessageId: string }>();

  const previewImageState = ref<{ visible: boolean; conversationId: string; messageId: string }>({
    visible: false,
    conversationId: "",
    messageId: "",
  });

  let listenersBound = false;
  let unsubscribers: Array<() => void> = [];
  let activeUserId = "";
  let onlineFlag = true;

  const isAuthor = computed(() => config.value?.role === "author");
  const isEnabled = computed(() => Boolean(config.value?.enabled));
  const totalUnreadCount = computed(() => Math.max(0, unread.value.unreadCount || 0));
  const attachmentPolicy = computed(() => sanitizeImAttachmentPolicy(config.value?.attachmentPolicy));
  const activeConversation = computed(
    () => conversations.value.find((c) => c.id === activeConversationId.value) ?? null,
  );
  const activeMessages = computed(() =>
    activeConversationId.value ? messagesByConv.value[activeConversationId.value] ?? [] : [],
  );
  const activeMessagesMeta = computed<ConvMessagesMeta>(() => {
    const id = activeConversationId.value;
    return (
      (id ? messagesMetaByConv.value[id] : undefined) ?? {
        loading: false,
        hasMore: false,
        snapshotSeq: 0,
        total: 0,
        loaded: false,
      }
    );
  });
  const isSelfMuted = computed(() => {
    const mute = config.value?.mute;
    if (!mute?.muted) return false;
    if (mute.forever) return true;
    return typeof mute.mutedUntil === "number" ? mute.mutedUntil > Date.now() : true;
  });

  function syncViewStateToMain() {
    window.electronAPI?.setImViewState?.({
      modalOpen: modalVisible.value,
      activeConversationId: activeConversationId.value,
    });
  }

  function revokeAllPreviewUrls() {
    for (const list of Object.values(messagesByConv.value)) {
      for (const msg of list) {
        if (msg.localPreviewUrl && msg.localPreviewUrl.startsWith("blob:")) {
          URL.revokeObjectURL(msg.localPreviewUrl);
        }
      }
    }
  }

  function resetState() {
    revokeAllPreviewUrls();
    modalVisible.value = false;
    config.value = null;
    connectionState.value = "disconnected";
    connectionError.value = "";
    fatalErrorCode.value = null;
    unread.value = { ...DEFAULT_UNREAD };
    conversations.value = [];
    conversationsLoading.value = false;
    conversationsHasMore.value = false;
    conversationTab.value = "active";
    conversationKeyword.value = "";
    activeConversationId.value = "";
    messagesByConv.value = {};
    messagesMetaByConv.value = {};
    retryPayloads.clear();
    uploadIdToMsg.clear();
    previewImageState.value = { visible: false, conversationId: "", messageId: "" };
    syncViewStateToMain();
  }

  function upsertConversation(conv: ImConversationDto) {
    if (!conv.id) return;
    const idx = conversations.value.findIndex((c) => c.id === conv.id);
    if (idx >= 0) {
      const next = [...conversations.value];
      next[idx] = { ...next[idx], ...conv };
      conversations.value = sortConversations(next);
    } else {
      conversations.value = sortConversations([conv, ...conversations.value]);
    }
  }

  function upsertMessage(conversationId: string, incoming: ImMessageDto) {
    const list = messagesByConv.value[conversationId] ?? [];
    const idx = list.findIndex(
      (m) =>
        (incoming.id && m.id === incoming.id) ||
        (incoming.clientMessageId && m.clientMessageId === incoming.clientMessageId),
    );
    const next = [...list];
    if (idx >= 0) {
      const prev = next[idx];
      if (prev.localPreviewUrl?.startsWith("blob:") && incoming.payload?.url) {
        URL.revokeObjectURL(prev.localPreviewUrl);
      }
      next[idx] = {
        ...incoming,
        localStatus: incoming.localStatus ?? "sent",
        localUploadPercent: undefined,
        localError: undefined,
        localPreviewUrl: incoming.payload?.url ? undefined : prev.localPreviewUrl,
      };
    } else {
      next.push(incoming);
    }
    messagesByConv.value = {
      ...messagesByConv.value,
      [conversationId]: sortMessages(next),
    };
  }

  function patchLocalMessage(
    conversationId: string,
    clientMessageId: string,
    patch: Partial<ImMessageDto>,
  ) {
    const list = messagesByConv.value[conversationId];
    if (!list) return;
    const idx = list.findIndex((m) => m.clientMessageId === clientMessageId);
    if (idx < 0) return;
    const next = [...list];
    next[idx] = { ...next[idx], ...patch };
    messagesByConv.value = { ...messagesByConv.value, [conversationId]: next };
  }

  function updateConvSummary(
    conversationId: string,
    patch: { lastSeq?: number; lastMessage?: ImLastMessageSummary | null; updatedAt?: number },
  ) {
    const idx = conversations.value.findIndex((c) => c.id === conversationId);
    if (idx < 0) return;
    const next = [...conversations.value];
    next[idx] = {
      ...next[idx],
      ...(typeof patch.lastSeq === "number" ? { lastSeq: Math.max(next[idx].lastSeq, patch.lastSeq) } : {}),
      ...(patch.lastMessage !== undefined ? { lastMessage: patch.lastMessage } : {}),
      ...(typeof patch.updatedAt === "number" ? { updatedAt: patch.updatedAt } : {}),
    };
    conversations.value = sortConversations(next);
  }

  async function markConversationRead(conversationId: string, throughSeq?: number) {
    const conv = conversations.value.find((c) => c.id === conversationId);
    const msgs = messagesByConv.value[conversationId] ?? [];
    const maxMsgSeq = msgs.reduce((acc, m) => Math.max(acc, m.seq || 0), 0);
    const seq = Math.max(throughSeq ?? 0, conv?.lastSeq ?? 0, maxMsgSeq);
    if (!seq) return;
    if (conv && conv.lastReadSeq >= seq && conv.unreadCount === 0) return;
    try {
      const res = await window.electronAPI.markImConversationRead({ conversationId, throughSeq: seq });
      const idx = conversations.value.findIndex((c) => c.id === conversationId);
      if (idx >= 0) {
        const next = [...conversations.value];
        next[idx] = {
          ...next[idx],
          lastReadSeq: Math.max(next[idx].lastReadSeq, res.readSeq),
          unreadCount: res.unreadCount,
          unreadVersion: Math.max(next[idx].unreadVersion, res.version),
        };
        conversations.value = next;
      }
      if (res.totalUnread && res.totalUnread.unreadVersion >= unread.value.unreadVersion) {
        unread.value = res.totalUnread;
      }
    } catch {
      // silent
    }
  }

  function handleConnectionEvent(event: ImConnectionEvent) {
    if (event.type === "connecting") {
      connectionState.value = "connecting";
      connectionError.value = "";
    } else if (event.type === "connected") {
      connectionState.value = "connected";
      connectionError.value = "";
      fatalErrorCode.value = null;
      void syncFromSocket();
    } else if (event.type === "reconnecting") {
      connectionState.value = "reconnecting";
    } else if (event.type === "disconnected") {
      connectionState.value = "disconnected";
    } else if (event.type === "connect-error") {
      connectionState.value = "disconnected";
      connectionError.value = event.message;
      if (event.fatal) {
        fatalErrorCode.value = event.errorCode;
      }
    }
  }

  function handleServerPushEvent(payload: ImServerPushEvent) {
    const userStore = useUserStore();
    const myUserId = userStore.userInfo.id || activeUserId;

    switch (payload.event) {
      case "im:message": {
        const { conversationId, message } = payload.data;
        upsertMessage(conversationId, message);
        const existing = conversations.value.find((c) => c.id === conversationId);
        const viewingThis = modalVisible.value && activeConversationId.value === conversationId;
        const fromSelf = message.senderUserId === myUserId;

        if (existing) {
          const preview =
            message.messageType === "image"
              ? message.payload?.isOriginal
                ? "[原图]"
                : "[图片]"
              : message.messageType === "file"
                ? `[文件] ${message.payload?.fileName || ""}`.trim()
                : message.content || "";
          const next = [...conversations.value];
          const idx = next.findIndex((c) => c.id === conversationId);
          if (idx >= 0) {
            next[idx] = {
              ...next[idx],
              lastSeq: Math.max(next[idx].lastSeq, message.seq),
              lastMessage: {
                seq: message.seq,
                type: message.messageType,
                preview,
                createdAt: message.createdAt,
              },
              updatedAt: message.createdAt,
              unreadCount:
                fromSelf || viewingThis ? next[idx].unreadCount : (next[idx].unreadCount || 0) + 1,
            };
            conversations.value = sortConversations(next);
          }
        } else if (isAuthor.value) {
          void loadConversations(true);
        }

        if (viewingThis && !fromSelf) {
          void markConversationRead(conversationId, message.seq);
        }
        break;
      }

      case "im:message_updated": {
        const d = payload.data;
        const list = messagesByConv.value[d.conversationId];
        if (list) {
          if (d.removeForViewer || d.visibility === "deleted") {
            const filtered = list.filter((m) => m.id !== d.messageId);
            messagesByConv.value = { ...messagesByConv.value, [d.conversationId]: filtered };
          } else if (d.message) {
            upsertMessage(d.conversationId, d.message);
          } else {
            const idx = list.findIndex((m) => m.id === d.messageId);
            if (idx >= 0) {
              const next = [...list];
              next[idx] = { ...next[idx], visibility: d.visibility };
              messagesByConv.value = { ...messagesByConv.value, [d.conversationId]: next };
            }
          }
        } else if (!d.removeForViewer && d.message) {
          upsertMessage(d.conversationId, d.message);
        }
        updateConvSummary(d.conversationId, { lastMessage: d.lastMessage });
        break;
      }

      case "im:conversation_updated": {
        const d = payload.data;
        updateConvSummary(d.conversationId, {
          lastSeq: d.lastSeq,
          lastMessage: d.lastMessage,
          updatedAt: d.updatedAt,
        });
        break;
      }

      case "im:read_updated": {
        const d = payload.data;
        const idx = conversations.value.findIndex((c) => c.id === d.conversationId);
        if (idx >= 0) {
          const next = [...conversations.value];
          const conv = next[idx];
          if (d.userId === myUserId) {
            next[idx] = {
              ...conv,
              lastReadSeq: Math.max(conv.lastReadSeq, d.readSeq),
              unreadCount: d.unreadCount,
              unreadVersion: Math.max(conv.unreadVersion, d.unreadVersion),
            };
          } else {
            next[idx] = {
              ...conv,
              peerLastReadSeq: Math.max(conv.peerLastReadSeq, d.readSeq),
            };
          }
          conversations.value = next;
        }
        break;
      }

      case "im:unread_updated": {
        const d = payload.data;
        if (d.unreadVersion >= unread.value.unreadVersion) {
          unread.value = {
            unreadCount: d.unreadCount,
            activeUnreadCount: d.activeUnreadCount,
            archivedUnreadCount: d.archivedUnreadCount,
            unreadVersion: d.unreadVersion,
          };
        }
        break;
      }

      case "im:presence": {
        const { userId, online } = payload.data;
        conversations.value = conversations.value.map((conv) =>
          conv.peerProfile?.userId === userId
            ? { ...conv, presence: { online } }
            : conv,
        );
        break;
      }

      case "im:config_changed": {
        const patch = payload.data as Partial<ImUserConfigDto>;
        if (config.value) {
          config.value = { ...config.value, ...patch };
        }
        void refreshConfig();
        break;
      }

      case "im:profile_updated": {
        const d = payload.data;
        if (config.value && d.author) {
          config.value = { ...config.value, author: d.author, profileRevision: d.profileRevision };
        }
        if (d.author) {
          conversations.value = conversations.value.map((conv) =>
            conv.peerProfile?.userId === d.author?.userId
              ? { ...conv, peerProfile: d.author! }
              : conv,
          );
        }
        break;
      }

      case "im:mute_updated": {
        const d = payload.data;
        if (d.userId === myUserId && config.value) {
          config.value = { ...config.value, mute: d.mute };
        }
        conversations.value = conversations.value.map((conv) =>
          conv.peerProfile?.userId === d.userId ? { ...conv, muted: d.mute } : conv,
        );
        break;
      }
    }
  }

  function handleUploadProgress(ev: ImUploadProgressEvent) {
    const target = uploadIdToMsg.get(ev.uploadId);
    if (!target) return;
    patchLocalMessage(target.conversationId, target.clientMessageId, {
      localUploadPercent: ev.percent,
    });
  }

  function showInAppMessageNotification(payload: ImInAppNotifyPayload) {
    if (!window.$notification) return;
    if (document.visibilityState !== "visible") return;
    const conv = conversations.value.find((c) => c.id === payload.conversationId);
    const displayName = conv?.peerProfile?.displayName || payload.senderName || "联系作者";
    const avatarUrl = conv?.peerProfile?.avatarUrl || payload.senderAvatar || defaultAvatarImg;
    const isOfficial = Boolean(conv?.peerProfile?.isOfficial ?? payload.isOfficial);

    let instance: ReturnType<typeof window.$notification.create> | undefined;
    const handleOpen = () => {
      instance?.destroy?.();
      void openImModal(payload.conversationId);
    };

    instance = window.$notification.create({
      duration: 5000,
      keepAliveOnHover: true,
      avatar: () =>
        h(NAvatar, {
          round: true,
          size: 38,
          src: avatarUrl,
          style: "cursor: pointer; border: 1px solid var(--border-subtle); flex-shrink: 0;",
          onClick: handleOpen,
        }),
      title: () =>
        h(
          "div",
          {
            style: "display: flex; align-items: center; gap: 6px; cursor: pointer;",
            onClick: handleOpen,
          },
          [
            h(
              "span",
              {
                style:
                  "font-weight: 700; font-size: 13.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;",
              },
              displayName,
            ),
            isOfficial
              ? h(
                  "span",
                  {
                    style:
                      "padding: 1px 6px; border-radius: 999px; font-size: 10px; font-weight: 700; color: var(--color-primary); background: color-mix(in srgb, var(--color-primary) 14%, transparent); flex-shrink: 0;",
                  },
                  "官方",
                )
              : null,
          ],
        ),
      content: () =>
        h(
          "div",
          {
            style:
              "cursor: pointer; font-size: 12.5px; line-height: 1.5; color: var(--text-secondary); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; word-break: break-word;",
            onClick: handleOpen,
          },
          payload.preview || "收到一条新消息",
        ),
    });
  }

  function bindIpcListeners() {
    if (listenersBound || !window.electronAPI?.onImConnection) return;
    listenersBound = true;
    unsubscribers = [
      window.electronAPI.onImConnection(handleConnectionEvent),
      window.electronAPI.onImEvent(handleServerPushEvent),
      window.electronAPI.onImUploadProgress(handleUploadProgress),
      window.electronAPI.onImOpenConversation(({ conversationId }) => {
        void openImModal(conversationId);
      }),
      ...(window.electronAPI.onImInAppNotify
        ? [window.electronAPI.onImInAppNotify(showInAppMessageNotification)]
        : []),
    ];
  }

  function dispose() {
    unsubscribers.forEach((fn) => fn());
    unsubscribers = [];
    listenersBound = false;
    void window.electronAPI?.disconnectImSocket?.();
  }

  async function refreshConfig(): Promise<ImUserConfigDto | null> {
    configLoading.value = true;
    try {
      const cfg = await window.electronAPI.getImConfig();
      config.value = cfg;
      return cfg;
    } catch {
      return config.value;
    } finally {
      configLoading.value = false;
    }
  }

  async function syncFromSocket() {
    try {
      const ack = await window.electronAPI.syncImSocket({ offset: 0, limit: 50 });
      if (ack.success && ack.data) {
        config.value = ack.data.config;
        if (ack.data.unread.unreadVersion >= unread.value.unreadVersion) {
          unread.value = ack.data.unread;
        }
        if (conversationTab.value === "active" && !conversationKeyword.value.trim()) {
          conversations.value = sortConversations(ack.data.conversations);
          conversationsHasMore.value = ack.data.hasMore;
        }
        if (activeConversationId.value && modalVisible.value) {
          await syncMissedMessages(activeConversationId.value);
        }
      }
    } catch {
      // fallback to HTTP when needed
    }
  }

  async function initForUser(loggedIn: boolean, userId: string, online = true) {
    onlineFlag = online;
    bindIpcListeners();
    if (!loggedIn || !userId || !online) {
      activeUserId = "";
      await window.electronAPI?.disconnectImSocket?.().catch(() => {});
      resetState();
      return;
    }
    if (activeUserId && activeUserId !== userId) {
      await window.electronAPI?.disconnectImSocket?.().catch(() => {});
      resetState();
    }
    activeUserId = userId;
    const cfg = await refreshConfig();
    if (!cfg?.enabled) {
      await window.electronAPI?.disconnectImSocket?.().catch(() => {});
      return;
    }
    try {
      const summary = await window.electronAPI.getImUnreadSummary();
      if (summary.unreadVersion >= unread.value.unreadVersion) {
        unread.value = summary;
      }
    } catch {
      // ignore
    }
    if (cfg.persistentWsEnabled !== false) {
      await window.electronAPI.connectImSocket();
    }
  }

  async function loadConversations(reset = true) {
    conversationsLoading.value = true;
    try {
      const offset = reset ? 0 : conversations.value.length;
      const res = await window.electronAPI.listImConversations({
        offset,
        limit: 40,
        archived: conversationTab.value === "archived",
        keyword: conversationKeyword.value.trim() || undefined,
      });
      conversations.value = reset
        ? sortConversations(res.list)
        : sortConversations([...conversations.value, ...res.list]);
      conversationsHasMore.value = res.hasMore;
    } catch (error) {
      window.$message?.error(getUserErrorMessage(error));
    } finally {
      conversationsLoading.value = false;
    }
  }

  async function loadMessages(conversationId: string, options: { older?: boolean } = {}) {
    const prevMeta = messagesMetaByConv.value[conversationId] ?? {
      loading: false,
      hasMore: true,
      snapshotSeq: 0,
      total: 0,
      loaded: false,
    };
    if (prevMeta.loading) return;
    if (options.older && !prevMeta.hasMore) return;

    messagesMetaByConv.value = {
      ...messagesMetaByConv.value,
      [conversationId]: { ...prevMeta, loading: true },
    };

    try {
      const currentList = messagesByConv.value[conversationId] ?? [];
      const syncedCount = currentList.filter((m) => m.seq > 0).length;
      const page = await window.electronAPI.listImMessages({
        conversationId,
        offset: options.older ? syncedCount : 0,
        limit: 30,
        snapshotSeq: options.older && prevMeta.snapshotSeq > 0 ? prevMeta.snapshotSeq : undefined,
      });
      const merged = options.older ? [...page.list, ...currentList] : [...page.list];
      // Preserve any local failed/sending messages not yet acknowledged
      if (!options.older) {
        for (const m of currentList) {
          if (m.seq <= 0 && !merged.some((x) => x.clientMessageId === m.clientMessageId)) {
            merged.push(m);
          }
        }
      }
      const dedupedMap = new Map<string, ImMessageDto>();
      for (const item of merged) {
        const key = item.id || item.clientMessageId;
        dedupedMap.set(key, item);
      }
      messagesByConv.value = {
        ...messagesByConv.value,
        [conversationId]: sortMessages(Array.from(dedupedMap.values())),
      };
      messagesMetaByConv.value = {
        ...messagesMetaByConv.value,
        [conversationId]: {
          loading: false,
          hasMore: page.hasMore,
          snapshotSeq: page.snapshotSeq || prevMeta.snapshotSeq,
          total: page.total,
          loaded: true,
        },
      };
      const idx = conversations.value.findIndex((c) => c.id === conversationId);
      if (idx >= 0) {
        const next = [...conversations.value];
        next[idx] = {
          ...next[idx],
          lastReadSeq: Math.max(next[idx].lastReadSeq, page.lastReadSeq),
          peerLastReadSeq: Math.max(next[idx].peerLastReadSeq, page.peerLastReadSeq),
        };
        conversations.value = next;
      }
    } catch (error) {
      messagesMetaByConv.value = {
        ...messagesMetaByConv.value,
        [conversationId]: { ...prevMeta, loading: false },
      };
      window.$message?.error(getUserErrorMessage(error));
    }
  }

  async function syncMissedMessages(conversationId: string) {
    const list = messagesByConv.value[conversationId] ?? [];
    const maxSeq = list.reduce((acc, m) => Math.max(acc, m.seq || 0), 0);
    if (!maxSeq) {
      await loadMessages(conversationId);
      return;
    }
    try {
      const page = await window.electronAPI.listImMessages({
        conversationId,
        afterSeq: maxSeq,
        limit: 100,
      });
      for (const msg of page.list) {
        upsertMessage(conversationId, msg);
      }
      if (page.list.length > 0 && modalVisible.value && activeConversationId.value === conversationId) {
        const latestSeq = page.list.reduce((acc, m) => Math.max(acc, m.seq || 0), maxSeq);
        void markConversationRead(conversationId, latestSeq);
      }
    } catch {
      // ignore
    }
  }

  async function selectConversation(conversationId: string) {
    if (!conversationId) return;
    activeConversationId.value = conversationId;
    syncViewStateToMain();
    const meta = messagesMetaByConv.value[conversationId];
    if (!meta?.loaded) {
      await loadMessages(conversationId);
    } else {
      await syncMissedMessages(conversationId);
    }
    await markConversationRead(conversationId);
  }

  async function openImModal(targetConversationId?: string) {
    const userStore = useUserStore();
    if (!userStore.isLogin) {
      window.$message?.warning("请先登录账号");
      return;
    }
    if (!onlineFlag) {
      window.$message?.warning("当前处于本地模式，在线功能暂不可用");
      return;
    }
    bindIpcListeners();
    modalVisible.value = true;
    syncViewStateToMain();

    const cfg = await refreshConfig();
    if (!cfg?.enabled) return;

    if (connectionState.value === "disconnected" && !fatalErrorCode.value) {
      void window.electronAPI.connectImSocket();
    }

    if (cfg.role === "author") {
      await loadConversations(true);
      const chosen = targetConversationId || activeConversationId.value || conversations.value[0]?.id || "";
      if (chosen) {
        await selectConversation(chosen);
      }
    } else {
      try {
        const ensured = await window.electronAPI.ensureImAuthorConversation();
        if (ensured.conversation.id) {
          upsertConversation(ensured.conversation);
          await selectConversation(ensured.conversation.id);
        }
      } catch (error) {
        window.$message?.error(getUserErrorMessage(error));
      }
    }
  }

  function closeImModal() {
    modalVisible.value = false;
    syncViewStateToMain();
  }

  async function setConversationTab(tab: "active" | "archived") {
    if (conversationTab.value === tab) return;
    conversationTab.value = tab;
    await loadConversations(true);
  }

  async function searchConversations(keyword: string) {
    conversationKeyword.value = keyword;
    await loadConversations(true);
  }

  async function sendTextMessage(rawText: string) {
    const conversationId = activeConversationId.value;
    const text = rawText.trim();
    if (!conversationId || !text) return;
    const maxLen = config.value?.maxTextLength || 2000;
    if (text.length > maxLen) {
      window.$message?.warning(`单条消息最多 ${maxLen} 字`);
      return;
    }
    const userStore = useUserStore();
    const clientMessageId = createClientMessageId();
    const optimistic: ImMessageDto = {
      id: clientMessageId,
      conversationId,
      seq: 0,
      senderUserId: userStore.userInfo.id,
      clientMessageId,
      messageType: "text",
      content: text,
      visibility: "visible",
      createdAt: Date.now(),
      localStatus: "sending",
    };
    upsertMessage(conversationId, optimistic);
    retryPayloads.set(clientMessageId, {
      conversationId,
      clientMessageId,
      kind: "text",
      content: text,
    });

    try {
      const res = await window.electronAPI.sendImMessage({
        conversationId,
        clientMessageId,
        content: text,
        messageType: "text",
      });
      retryPayloads.delete(clientMessageId);
      upsertMessage(conversationId, { ...res.message, localStatus: "sent" });
      updateConvSummary(conversationId, {
        lastSeq: res.message.seq,
        lastMessage: {
          seq: res.message.seq,
          type: "text",
          preview: res.message.content,
          createdAt: res.message.createdAt,
        },
        updatedAt: res.message.createdAt,
      });
    } catch (error) {
      const msg = getUserErrorMessage(error);
      patchLocalMessage(conversationId, clientMessageId, {
        localStatus: "failed",
        localError: msg,
      });
      window.$message?.error(msg);
    }
  }

  async function sendImageFiles(files: File[], sendOriginal: boolean) {
    const conversationId = activeConversationId.value;
    if (!conversationId || !files.length) return;
    const userStore = useUserStore();

    for (const file of files) {
      const validationErr = validateImAttachment({
        kind: "image",
        fileName: file.name,
        mimeType: file.type,
        fileSize: file.size,
        policy: attachmentPolicy.value,
      });
      if (validationErr) {
        window.$message?.warning(`${file.name}: ${validationErr}`);
        continue;
      }

      const clientMessageId = createClientMessageId();
      const previewUrl = URL.createObjectURL(file);
      const data = await file.arrayBuffer();

      const optimistic: ImMessageDto = {
        id: clientMessageId,
        conversationId,
        seq: 0,
        senderUserId: userStore.userInfo.id,
        clientMessageId,
        messageType: "image",
        content: "",
        payload: {
          kind: "image",
          fileName: file.name,
          mimeType: file.type || "image/jpeg",
          fileSize: file.size,
          isOriginal: sendOriginal,
        },
        visibility: "visible",
        createdAt: Date.now(),
        localStatus: "sending",
        localUploadPercent: 1,
        localPreviewUrl: previewUrl,
      };
      upsertMessage(conversationId, optimistic);

      const retryPayload: PendingRetryPayload = {
        conversationId,
        clientMessageId,
        kind: "image",
        fileName: file.name,
        mimeType: file.type || "image/jpeg",
        data,
        sendOriginal,
      };
      retryPayloads.set(clientMessageId, retryPayload);
      void executeAttachmentSend(retryPayload);
    }
  }

  async function pickAndSendFile() {
    const conversationId = activeConversationId.value;
    if (!conversationId) return;
    const picked = await window.electronAPI.pickImLocalFile();
    if (!picked) return;

    const validationErr = validateImAttachment({
      kind: "file",
      fileName: picked.fileName,
      mimeType: picked.mimeType,
      fileSize: picked.fileSize,
      policy: attachmentPolicy.value,
    });
    if (validationErr) {
      window.$message?.warning(validationErr);
      return;
    }

    const userStore = useUserStore();
    const clientMessageId = createClientMessageId();
    const optimistic: ImMessageDto = {
      id: clientMessageId,
      conversationId,
      seq: 0,
      senderUserId: userStore.userInfo.id,
      clientMessageId,
      messageType: "file",
      content: "",
      payload: {
        kind: "file",
        fileName: picked.fileName,
        mimeType: picked.mimeType,
        fileSize: picked.fileSize,
      },
      visibility: "visible",
      createdAt: Date.now(),
      localStatus: "sending",
      localUploadPercent: 1,
    };
    upsertMessage(conversationId, optimistic);

    const retryPayload: PendingRetryPayload = {
      conversationId,
      clientMessageId,
      kind: "file",
      fileName: picked.fileName,
      mimeType: picked.mimeType,
      filePath: picked.filePath,
    };
    retryPayloads.set(clientMessageId, retryPayload);
    await executeAttachmentSend(retryPayload);
  }

  async function executeAttachmentSend(payload: PendingRetryPayload) {
    const { conversationId, clientMessageId } = payload;
    const uploadId = createClientMessageId();
    uploadIdToMsg.set(uploadId, { conversationId, clientMessageId });

    try {
      let fileId = payload.uploadedFileId;
      let isOriginal = payload.uploadedIsOriginal;

      if (!fileId) {
        const uploaded = await window.electronAPI.uploadImAttachment({
          uploadId,
          conversationId,
          kind: payload.kind === "image" ? "image" : "file",
          fileName: payload.fileName || "attachment",
          mimeType: payload.mimeType || "application/octet-stream",
          data: payload.data,
          filePath: payload.filePath,
          sendOriginal: payload.sendOriginal,
          policy: attachmentPolicy.value,
        });
        fileId = uploaded.fileId;
        isOriginal = uploaded.isOriginal;
        payload.uploadedFileId = fileId;
        payload.uploadedIsOriginal = isOriginal;
      }

      const res = await window.electronAPI.sendImMessage({
        conversationId,
        clientMessageId,
        messageType: payload.kind === "image" ? "image" : "file",
        fileId,
        isOriginal,
      });
      retryPayloads.delete(clientMessageId);
      upsertMessage(conversationId, { ...res.message, localStatus: "sent" });
      updateConvSummary(conversationId, {
        lastSeq: res.message.seq,
        lastMessage: {
          seq: res.message.seq,
          type: res.message.messageType,
          preview:
            res.message.messageType === "image"
              ? res.message.payload?.isOriginal
                ? "[原图]"
                : "[图片]"
              : `[文件] ${res.message.payload?.fileName || ""}`.trim(),
          createdAt: res.message.createdAt,
        },
        updatedAt: res.message.createdAt,
      });
    } catch (error) {
      const msg = getUserErrorMessage(error);
      patchLocalMessage(conversationId, clientMessageId, {
        localStatus: "failed",
        localUploadPercent: undefined,
        localError: msg,
      });
      window.$message?.error(msg);
    } finally {
      uploadIdToMsg.delete(uploadId);
    }
  }

  async function retryFailedMessage(conversationId: string, clientMessageId: string) {
    const payload = retryPayloads.get(clientMessageId);
    if (!payload) return;
    patchLocalMessage(conversationId, clientMessageId, {
      localStatus: "sending",
      localError: undefined,
      localUploadPercent: payload.kind === "text" ? undefined : 1,
    });
    if (payload.kind === "text") {
      try {
        const res = await window.electronAPI.sendImMessage({
          conversationId,
          clientMessageId,
          content: payload.content || "",
          messageType: "text",
        });
        retryPayloads.delete(clientMessageId);
        upsertMessage(conversationId, { ...res.message, localStatus: "sent" });
      } catch (error) {
        const msg = getUserErrorMessage(error);
        patchLocalMessage(conversationId, clientMessageId, {
          localStatus: "failed",
          localError: msg,
        });
        window.$message?.error(msg);
      }
    } else {
      await executeAttachmentSend(payload);
    }
  }

  async function moderateMessage(
    conversationId: string,
    messageId: string,
    action: ImMessageModerationAction,
  ) {
    try {
      const res = await window.electronAPI.moderateImMessage({ conversationId, messageId, action });
      const list = messagesByConv.value[conversationId];
      if (list) {
        if (res.visibility === "deleted") {
          messagesByConv.value = {
            ...messagesByConv.value,
            [conversationId]: list.filter((m) => m.id !== messageId),
          };
        } else {
          messagesByConv.value = {
            ...messagesByConv.value,
            [conversationId]: list.map((m) =>
              m.id === messageId ? { ...m, visibility: res.visibility } : m,
            ),
          };
        }
      }
      updateConvSummary(conversationId, { lastMessage: res.lastMessage });
      if (action === "hide") window.$message?.success("已对用户隐藏");
      else if (action === "unhide") window.$message?.success("已恢复显示");
      else window.$message?.success("消息已删除");
    } catch (error) {
      window.$message?.error(getUserErrorMessage(error));
    }
  }

  async function muteUser(
    userId: string,
    options: { mutedUntil?: number | null; reason?: string } = {},
  ): Promise<boolean> {
    if (!userId) return false;
    try {
      const res = await window.electronAPI.muteImUser({
        userId,
        mutedUntil: options.mutedUntil ?? null,
        reason: options.reason ?? "",
      });
      conversations.value = conversations.value.map((conv) =>
        conv.peerProfile?.userId === userId
          ? {
              ...conv,
              muted: {
                muted: res.muted,
                mutedUntil: res.mutedUntil,
                forever: res.forever,
                reason: res.reason,
                updatedBy: res.updatedBy,
                updatedAt: res.updatedAt,
              },
            }
          : conv,
      );
      window.$message?.success(res.forever ? "已永久禁言该用户" : "已禁言该用户");
      return true;
    } catch (error) {
      window.$message?.error(getUserErrorMessage(error));
      return false;
    }
  }

  async function unmuteUser(userId: string): Promise<boolean> {
    if (!userId) return false;
    try {
      await window.electronAPI.unmuteImUser(userId);
      conversations.value = conversations.value.map((conv) =>
        conv.peerProfile?.userId === userId
          ? {
              ...conv,
              muted: {
                muted: false,
                mutedUntil: null,
                forever: false,
                reason: "",
              },
            }
          : conv,
      );
      window.$message?.success("已解除禁言");
      return true;
    } catch (error) {
      window.$message?.error(getUserErrorMessage(error));
      return false;
    }
  }

  async function getUserDetail(userId: string): Promise<ImUserDetailDto> {
    return await window.electronAPI.getImUserDetail(userId);
  }

  function openImagePreview(conversationId: string, messageId: string) {
    previewImageState.value = { visible: true, conversationId, messageId };
  }

  function closeImagePreview() {
    previewImageState.value = { visible: false, conversationId: "", messageId: "" };
  }

  return {
    modalVisible,
    config,
    configLoading,
    connectionState,
    connectionError,
    fatalErrorCode,
    unread,
    conversations,
    conversationsLoading,
    conversationsHasMore,
    conversationTab,
    conversationKeyword,
    activeConversationId,
    messagesByConv,
    messagesMetaByConv,
    previewImageState,
    isAuthor,
    isEnabled,
    totalUnreadCount,
    attachmentPolicy,
    activeConversation,
    activeMessages,
    activeMessagesMeta,
    isSelfMuted,
    initForUser,
    dispose,
    refreshConfig,
    openImModal,
    closeImModal,
    loadConversations,
    loadMessages,
    selectConversation,
    setConversationTab,
    searchConversations,
    sendTextMessage,
    sendImageFiles,
    pickAndSendFile,
    retryFailedMessage,
    moderateMessage,
    muteUser,
    unmuteUser,
    getUserDetail,
    markConversationRead,
    openImagePreview,
    closeImagePreview,
  };
});
