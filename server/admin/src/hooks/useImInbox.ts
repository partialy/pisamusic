import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { message as antdMessage } from "antd";
import {
  fetchAdminImConfig,
  fetchAdminImConversations,
  fetchAdminImMessages,
  markAdminImConversationRead,
  moderateAdminImMessage,
  sendAdminImMessage,
  uploadAdminImAttachment,
} from "../api/im";
import type {
  AdminImConfig,
  ImAdminInboxFilter,
  ImConversation,
  ImFileMessagePayload,
  ImImageMessagePayload,
  ImMessage,
  ImMessageModerationAction,
} from "../types/im";
import {
  extractFileExtension,
  isExtensionAllowed,
  prepareImImageForUpload,
  validateAttachmentBeforeUpload,
} from "../utils/imAttachment";
import { useImSocket } from "./useImSocket";

const CONV_PAGE_SIZE = 20;
const MSG_PAGE_SIZE = 30;

function generateClientMessageId(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return crypto.randomUUID();
  }
  return `adm-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

function buildMessagePreview(msg: ImMessage): string {
  if (msg.messageType === "image") return "[图片]";
  if (msg.messageType === "file") {
    const fileName = (msg.payload as ImFileMessagePayload | undefined)?.fileName;
    if (fileName) return `[文件] ${fileName}`.slice(0, 120);
    return msg.content.trim().slice(0, 120) || "[文件]";
  }
  return msg.content.replace(/\s*\n+\s*/g, " ").trim().slice(0, 120);
}

function mergeSortedMessages(existing: ImMessage[], incoming: ImMessage[]): ImMessage[] {
  const bySeq = new Map<number, ImMessage>();
  const pending: ImMessage[] = [];

  const all = [...existing, ...incoming];
  const persistedClientIds = new Set<string>();
  for (const item of all) {
    if (item.seq > 0 && !item.localStatus) {
      bySeq.set(item.seq, item);
      if (item.clientMessageId) persistedClientIds.add(item.clientMessageId);
    }
  }
  for (const item of all) {
    if (item.localStatus && !persistedClientIds.has(item.clientMessageId)) {
      if (!pending.some((p) => p.clientMessageId === item.clientMessageId)) {
        pending.push(item);
      }
    }
  }

  const persisted = [...bySeq.values()].sort((a, b) => a.seq - b.seq);
  pending.sort((a, b) => a.createdAt - b.createdAt);
  return [...persisted, ...pending];
}

export function useImInbox(active: boolean, adminUsername: string) {
  const [config, setConfig] = useState<AdminImConfig | null>(null);
  const [configLoading, setConfigLoading] = useState(false);

  const [keyword, setKeyword] = useState("");
  const [appliedKeyword, setAppliedKeyword] = useState("");
  const [filter, setFilter] = useState<ImAdminInboxFilter>("all");
  const [page, setPage] = useState(1);

  const [conversations, setConversations] = useState<ImConversation[]>([]);
  const [conversationsTotal, setConversationsTotal] = useState(0);
  const [conversationsLoading, setConversationsLoading] = useState(false);
  const [conversationsError, setConversationsError] = useState<string | null>(null);

  const [activeConversationId, setActiveConversationId] = useState<string | null>(null);
  const [messages, setMessages] = useState<ImMessage[]>([]);
  const [messagesLoading, setMessagesLoading] = useState(false);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [messagesHasMore, setMessagesHasMore] = useState(false);
  const [snapshotSeq, setSnapshotSeq] = useState<number>(0);
  const [historyOffset, setHistoryOffset] = useState<number>(0);
  const [peerLastReadSeq, setPeerLastReadSeq] = useState<number>(0);
  const [selfLastReadSeq, setSelfLastReadSeq] = useState<number>(0);
  const [incomingNewCount, setIncomingNewCount] = useState<number>(0);

  const listGenRef = useRef(0);
  const msgGenRef = useRef(0);
  const activeConvRef = useRef<string | null>(null);
  const configRef = useRef<AdminImConfig | null>(null);
  const lastSeqRef = useRef<number>(0);
  const isNearBottomRef = useRef<boolean>(true);

  activeConvRef.current = activeConversationId;
  configRef.current = config;

  // 防抖搜索词
  useEffect(() => {
    const timer = window.setTimeout(() => {
      setAppliedKeyword(keyword.trim());
      setPage(1);
    }, 280);
    return () => window.clearTimeout(timer);
  }, [keyword]);

  const loadConfig = useCallback(async () => {
    setConfigLoading(true);
    try {
      const cfg = await fetchAdminImConfig();
      setConfig(cfg);
      return cfg;
    } catch (err) {
      setConfig(null);
      setConversationsError(err instanceof Error ? err.message : "加载即时通讯配置失败");
      return null;
    } finally {
      setConfigLoading(false);
    }
  }, []);

  const loadConversations = useCallback(
    async (opts?: { silent?: boolean; targetPage?: number }) => {
      const gen = ++listGenRef.current;
      const pageNum = opts?.targetPage ?? page;
      if (!opts?.silent) setConversationsLoading(true);
      setConversationsError(null);
      try {
        const res = await fetchAdminImConversations({
          offset: (pageNum - 1) * CONV_PAGE_SIZE,
          limit: CONV_PAGE_SIZE,
          keyword: appliedKeyword || undefined,
          filter,
        });
        if (gen !== listGenRef.current) return;
        setConversations(res.list);
        setConversationsTotal(res.total);
        setActiveConversationId((prev) => {
          if (prev && res.list.some((c) => c.id === prev)) return prev;
          return prev;
        });
      } catch (err) {
        if (gen !== listGenRef.current) return;
        setConversations([]);
        setConversationsTotal(0);
        setConversationsError(err instanceof Error ? err.message : "加载会话列表失败");
      } finally {
        if (gen === listGenRef.current && !opts?.silent) {
          setConversationsLoading(false);
        }
      }
    },
    [appliedKeyword, filter, page],
  );

  const markRead = useCallback(async (conversationId: string, throughSeq: number) => {
    if (!conversationId || throughSeq <= 0) return;
    try {
      const res = await markAdminImConversationRead(conversationId, throughSeq);
      setSelfLastReadSeq((prev) => Math.max(prev, res.readSeq));
      setConversations((prev) =>
        prev.map((c) =>
          c.id === conversationId
            ? {
                ...c,
                lastReadSeq: Math.max(c.lastReadSeq, res.readSeq),
                unreadCount: res.unreadCount,
                unreadVersion: Math.max(c.unreadVersion, res.version),
              }
            : c,
        ),
      );
    } catch {
      // 忽略静默标记已读失败，后续可重发
    }
  }, []);

  const loadMessages = useCallback(
    async (conversationId: string) => {
      const gen = ++msgGenRef.current;
      setMessagesLoading(true);
      setIncomingNewCount(0);
      try {
        const res = await fetchAdminImMessages(conversationId, {
          offset: 0,
          limit: MSG_PAGE_SIZE,
        });
        if (gen !== msgGenRef.current || activeConvRef.current !== conversationId) return;
        const chronological = [...res.list].reverse();
        setMessages(chronological);
        setSnapshotSeq(res.snapshotSeq);
        setHistoryOffset(res.list.length);
        setMessagesHasMore(res.hasMore);
        setSelfLastReadSeq(res.selfLastReadSeq);
        setPeerLastReadSeq(res.peerLastReadSeq);
        lastSeqRef.current = res.lastSeq;
        if (res.lastSeq > res.selfLastReadSeq) {
          void markRead(conversationId, res.lastSeq);
        }
      } catch (err) {
        if (gen !== msgGenRef.current) return;
        antdMessage.error(err instanceof Error ? err.message : "加载消息记录失败");
      } finally {
        if (gen === msgGenRef.current) setMessagesLoading(false);
      }
    },
    [markRead],
  );

  const loadOlderMessages = useCallback(async () => {
    const convId = activeConvRef.current;
    if (!convId || loadingOlder || !messagesHasMore) return false;
    setLoadingOlder(true);
    try {
      const res = await fetchAdminImMessages(convId, {
        offset: historyOffset,
        limit: MSG_PAGE_SIZE,
        snapshotSeq,
      });
      if (activeConvRef.current !== convId) return false;
      const olderChronological = [...res.list].reverse();
      setMessages((prev) => mergeSortedMessages(olderChronological, prev));
      setHistoryOffset((prev) => prev + res.list.length);
      setMessagesHasMore(res.hasMore);
      return olderChronological.length > 0;
    } catch (err) {
      antdMessage.error(err instanceof Error ? err.message : "加载更早历史消息失败");
      return false;
    } finally {
      setLoadingOlder(false);
    }
  }, [historyOffset, loadingOlder, messagesHasMore, snapshotSeq]);

  const compensateAfterSeq = useCallback(
    async (conversationId: string, afterSeq: number) => {
      if (!conversationId || afterSeq < 0) return;
      try {
        const res = await fetchAdminImMessages(conversationId, {
          afterSeq,
          offset: 0,
          limit: 100,
        });
        if (activeConvRef.current !== conversationId) return;
        if (res.list.length > 0) {
          setMessages((prev) => mergeSortedMessages(prev, res.list));
          const maxSeq = Math.max(lastSeqRef.current, res.lastSeq);
          lastSeqRef.current = maxSeq;
          if (isNearBottomRef.current) {
            void markRead(conversationId, maxSeq);
          } else {
            setIncomingNewCount((c) => c + res.list.length);
          }
        }
        setPeerLastReadSeq((prev) => Math.max(prev, res.peerLastReadSeq));
      } catch {
        // 下次重连或手动刷新可补偿
      }
    },
    [markRead],
  );

  // 初始化与筛选变更加载
  useEffect(() => {
    if (!active) return;
    void loadConfig();
  }, [active, loadConfig]);

  useEffect(() => {
    if (!active) return;
    if (config && (!config.authorUserId || config.authorAccount?.banned || config.authorEpoch <= 0)) {
      setConversations([]);
      setConversationsTotal(0);
      return;
    }
    void loadConversations();
  }, [active, config?.authorUserId, config?.authorEpoch, loadConversations]);

  useEffect(() => {
    if (!active || !activeConversationId) {
      setMessages([]);
      return;
    }
    void loadMessages(activeConversationId);
  }, [active, activeConversationId, loadMessages]);

  // 接入 /im-admin 实时通道
  const socketApi = useImSocket(active, {
    onConnected: async (isReconnect) => {
      const synced = await socketApi.emitSync(0, CONV_PAGE_SIZE);
      if (synced) {
        setConfig(synced.config);
        const onlineSet = new Set(synced.onlineUserIds);
        setConversations((prev) =>
          prev.map((c) => ({
            ...c,
            presence: { online: onlineSet.has(c.peerProfile.userId) },
          })),
        );
      }
      if (isReconnect) {
        void loadConversations({ silent: true });
        if (activeConvRef.current) {
          void compensateAfterSeq(activeConvRef.current, lastSeqRef.current);
        }
      }
    },
    onMessage: (evt) => {
      const currentEpoch = configRef.current?.authorEpoch;
      if (currentEpoch && evt.authorEpoch !== currentEpoch) return;

      const convId = evt.conversationId;
      const incoming = evt.message;

      if (activeConvRef.current === convId) {
        const expectedNext = lastSeqRef.current + 1;
        if (lastSeqRef.current > 0 && incoming.seq > expectedNext) {
          void compensateAfterSeq(convId, lastSeqRef.current);
        } else {
          setMessages((prev) => mergeSortedMessages(prev, [incoming]));
          lastSeqRef.current = Math.max(lastSeqRef.current, incoming.seq);
          if (isNearBottomRef.current) {
            if (incoming.senderUserId !== configRef.current?.authorUserId) {
              void markRead(convId, incoming.seq);
            }
          } else {
            setIncomingNewCount((c) => c + 1);
          }
        }
      }

      setConversations((prev) => {
        const idx = prev.findIndex((c) => c.id === convId);
        if (idx < 0) {
          void loadConversations({ silent: true });
          return prev;
        }
        const target = prev[idx];
        const isFromUser = incoming.senderUserId !== configRef.current?.authorUserId;
        const shouldBumpUnread = isFromUser && activeConvRef.current !== convId;
        const preview = buildMessagePreview(incoming);
        const updated: ImConversation = {
          ...target,
          lastSeq: Math.max(target.lastSeq, incoming.seq),
          unreadCount: shouldBumpUnread ? target.unreadCount + 1 : target.unreadCount,
          lastMessage: {
            seq: incoming.seq,
            type: incoming.messageType,
            preview,
            createdAt: incoming.createdAt,
          },
          updatedAt: incoming.createdAt,
        };
        const rest = prev.filter((_, i) => i !== idx);
        return [updated, ...rest];
      });
    },
    onMessageUpdated: (evt) => {
      const currentEpoch = configRef.current?.authorEpoch;
      if (currentEpoch && evt.authorEpoch !== currentEpoch) return;

      if (activeConvRef.current === evt.conversationId) {
        setMessages((prev) => {
          if (evt.removeForViewer) {
            return prev.filter((m) => m.id !== evt.messageId && !(evt.seq > 0 && m.seq === evt.seq));
          }
          if (evt.message) {
            return mergeSortedMessages(prev, [evt.message]);
          }
          return prev.map((m) =>
            m.id === evt.messageId ? { ...m, visibility: evt.visibility } : m,
          );
        });
      }

      setConversations((prev) =>
        prev.map((c) =>
          c.id === evt.conversationId
            ? {
                ...c,
                lastMessage: evt.lastMessage,
              }
            : c,
        ),
      );
    },
    onReadUpdated: (evt) => {
      const authorId = configRef.current?.authorUserId;
      if (activeConvRef.current === evt.conversationId) {
        if (evt.userId === authorId) {
          setSelfLastReadSeq((prev) => Math.max(prev, evt.readSeq));
        } else {
          setPeerLastReadSeq((prev) => Math.max(prev, evt.readSeq));
        }
      }
      setConversations((prev) =>
        prev.map((c) => {
          if (c.id !== evt.conversationId) return c;
          if (evt.userId === authorId) {
            return {
              ...c,
              lastReadSeq: Math.max(c.lastReadSeq, evt.readSeq),
              unreadCount: evt.unreadCount,
              unreadVersion: Math.max(c.unreadVersion, evt.unreadVersion),
            };
          }
          return {
            ...c,
            peerLastReadSeq: Math.max(c.peerLastReadSeq, evt.readSeq),
          };
        }),
      );
    },
    onPresence: (evt) => {
      setConversations((prev) =>
        prev.map((c) =>
          c.peerProfile.userId === evt.userId
            ? { ...c, presence: { online: evt.online } }
            : c,
        ),
      );
    },
    onConfigChanged: (evt) => {
      const prevEpoch = configRef.current?.authorEpoch;
      void loadConfig();
      if (prevEpoch !== undefined && evt.authorEpoch !== prevEpoch) {
        setActiveConversationId(null);
        setMessages([]);
        void loadConversations({ targetPage: 1 });
        antdMessage.info("作者配置已变更，收件箱已切换至最新作者周期");
      }
    },
    onProfileUpdated: () => {
      void loadConfig();
    },
    onMuteUpdated: (evt) => {
      setConversations((prev) =>
        prev.map((c) =>
          c.peerProfile.userId === evt.userId
            ? { ...c, muted: evt.mute.muted ? evt.mute : null }
            : c,
        ),
      );
    },
  });

  const bumpConversationAfterSend = useCallback((convId: string, sent: ImMessage) => {
    setConversations((prev) => {
      const idx = prev.findIndex((c) => c.id === convId);
      if (idx < 0) return prev;
      const target = prev[idx];
      const updated: ImConversation = {
        ...target,
        lastSeq: Math.max(target.lastSeq, sent.seq),
        lastMessage: {
          seq: sent.seq,
          type: sent.messageType,
          preview: buildMessagePreview(sent),
          createdAt: sent.createdAt,
        },
        updatedAt: sent.createdAt,
      };
      return [updated, ...prev.filter((_, i) => i !== idx)];
    });
  }, []);

  const sendReply = useCallback(
    async (rawText: string, retryClientMessageId?: string) => {
      const convId = activeConvRef.current;
      const authorId = configRef.current?.authorUserId;
      if (!convId || !authorId) return false;
      const content = rawText.trim();
      if (!content) return false;

      const clientMessageId = retryClientMessageId || generateClientMessageId();
      const now = Date.now();
      const optimistic: ImMessage = {
        id: `pending-${clientMessageId}`,
        conversationId: convId,
        seq: 0,
        senderUserId: authorId,
        clientMessageId,
        messageType: "text",
        content,
        senderOrigin: "admin",
        adminOperatorUsername: adminUsername,
        createdAt: now,
        localStatus: "sending",
      };

      setMessages((prev) => {
        const withoutOld = prev.filter((m) => m.clientMessageId !== clientMessageId);
        return [...withoutOld, optimistic];
      });

      try {
        const res = await sendAdminImMessage(convId, { clientMessageId, messageType: "text", content });
        if (activeConvRef.current === convId) {
          setMessages((prev) => mergeSortedMessages(prev, [res.message]));
          lastSeqRef.current = Math.max(lastSeqRef.current, res.message.seq);
        }
        bumpConversationAfterSend(convId, res.message);
        return true;
      } catch (err) {
        const errMsg = err instanceof Error ? err.message : "发送失败";
        setMessages((prev) =>
          prev.map((m) =>
            m.clientMessageId === clientMessageId
              ? { ...m, localStatus: "failed", localError: errMsg }
              : m,
          ),
        );
        antdMessage.error(errMsg);
        return false;
      }
    },
    [adminUsername, bumpConversationAfterSend],
  );

  const sendAttachment = useCallback(
    async (file: File, kind: "image" | "file", sendOriginal = false) => {
      const convId = activeConvRef.current;
      const authorId = configRef.current?.authorUserId;
      const cfg = configRef.current;
      if (!convId || !authorId) return false;

      const preErr = validateAttachmentBeforeUpload(file, kind, cfg);
      if (preErr) {
        antdMessage.error(preErr);
        return false;
      }

      let uploadFile = file;
      let width: number | undefined;
      let height: number | undefined;
      let isOriginal: boolean | undefined = kind === "image" ? sendOriginal : undefined;

      if (kind === "image") {
        // 若当前策略禁用了 webp，则跳过转 webp 压缩直接按原格式发送
        const webpAllowed = isExtensionAllowed(
          "webp",
          cfg?.attachmentFilterMode ?? "blacklist",
          cfg?.attachmentFilterTypes ?? [],
        );
        const prepared = await prepareImImageForUpload(file, sendOriginal || !webpAllowed);
        uploadFile = prepared.file;
        width = prepared.width;
        height = prepared.height;
        isOriginal = prepared.isOriginal;
        const postErr = validateAttachmentBeforeUpload(uploadFile, "image", cfg);
        if (postErr) {
          antdMessage.error(postErr);
          return false;
        }
      }

      const clientMessageId = generateClientMessageId();
      const previewUrl = kind === "image" ? URL.createObjectURL(uploadFile) : "";
      const ext = extractFileExtension(uploadFile);
      const optimisticPayload: ImImageMessagePayload | ImFileMessagePayload =
        kind === "image"
          ? {
              kind: "image",
              fileId: "",
              url: previewUrl,
              fileName: uploadFile.name,
              ext,
              mimeType: uploadFile.type || "image/webp",
              fileSize: uploadFile.size,
              width,
              height,
              isOriginal,
            }
          : {
              kind: "file",
              fileId: "",
              url: "",
              fileName: uploadFile.name,
              ext,
              mimeType: uploadFile.type || "application/octet-stream",
              fileSize: uploadFile.size,
            };

      const optimistic: ImMessage = {
        id: `pending-${clientMessageId}`,
        conversationId: convId,
        seq: 0,
        senderUserId: authorId,
        clientMessageId,
        messageType: kind,
        content: kind === "image" ? "[图片]" : `[文件] ${uploadFile.name}`,
        payload: optimisticPayload,
        senderOrigin: "admin",
        adminOperatorUsername: adminUsername,
        createdAt: Date.now(),
        localStatus: "sending",
        localUploadPercent: 0,
        localIsOriginal: isOriginal,
      };

      setMessages((prev) => [...prev.filter((m) => m.clientMessageId !== clientMessageId), optimistic]);

      let uploadedFileId: string | undefined;
      try {
        const uploaded = await uploadAdminImAttachment(convId, uploadFile, {
          kind,
          width,
          height,
          isOriginal,
          onProgress: (percent) => {
            setMessages((prev) =>
              prev.map((m) =>
                m.clientMessageId === clientMessageId
                  ? { ...m, localUploadPercent: percent }
                  : m,
              ),
            );
          },
        });
        uploadedFileId = uploaded.fileId;

        const res = await sendAdminImMessage(convId, {
          clientMessageId,
          messageType: kind,
          fileId: uploaded.fileId,
          ...(isOriginal !== undefined ? { isOriginal } : {}),
        });
        if (previewUrl) URL.revokeObjectURL(previewUrl);
        if (activeConvRef.current === convId) {
          setMessages((prev) => mergeSortedMessages(prev, [res.message]));
          lastSeqRef.current = Math.max(lastSeqRef.current, res.message.seq);
        }
        bumpConversationAfterSend(convId, res.message);
        return true;
      } catch (err) {
        const errMsg = err instanceof Error ? err.message : "附件发送失败";
        setMessages((prev) =>
          prev.map((m) =>
            m.clientMessageId === clientMessageId
              ? {
                  ...m,
                  localStatus: "failed",
                  localError: errMsg,
                  localFileId: uploadedFileId,
                }
              : m,
          ),
        );
        antdMessage.error(errMsg);
        return false;
      }
    },
    [adminUsername, bumpConversationAfterSend],
  );

  const retryMessage = useCallback(
    async (failedMsg: ImMessage) => {
      if (failedMsg.messageType === "text") {
        await sendReply(failedMsg.content, failedMsg.clientMessageId);
        return;
      }
      const convId = activeConvRef.current;
      if (!convId || !failedMsg.localFileId) {
        antdMessage.warning("附件尚未完成上传，请重新选择文件发送");
        return;
      }
      setMessages((prev) =>
        prev.map((m) =>
          m.clientMessageId === failedMsg.clientMessageId
            ? { ...m, localStatus: "sending", localError: undefined }
            : m,
        ),
      );
      try {
        const res = await sendAdminImMessage(convId, {
          clientMessageId: failedMsg.clientMessageId,
          messageType: failedMsg.messageType,
          fileId: failedMsg.localFileId,
          ...(failedMsg.localIsOriginal !== undefined ? { isOriginal: failedMsg.localIsOriginal } : {}),
        });
        if (activeConvRef.current === convId) {
          setMessages((prev) => mergeSortedMessages(prev, [res.message]));
          lastSeqRef.current = Math.max(lastSeqRef.current, res.message.seq);
        }
        bumpConversationAfterSend(convId, res.message);
      } catch (err) {
        const errMsg = err instanceof Error ? err.message : "重发失败";
        setMessages((prev) =>
          prev.map((m) =>
            m.clientMessageId === failedMsg.clientMessageId
              ? { ...m, localStatus: "failed", localError: errMsg }
              : m,
          ),
        );
        antdMessage.error(errMsg);
      }
    },
    [bumpConversationAfterSend, sendReply],
  );

  const moderateMessage = useCallback(
    async (messageId: string, action: ImMessageModerationAction) => {
      const convId = activeConvRef.current;
      if (!convId) return false;
      try {
        const res = await moderateAdminImMessage(convId, messageId, action);
        if (activeConvRef.current === convId) {
          setMessages((prev) => {
            if (action === "delete") {
              return prev.filter((m) => m.id !== messageId);
            }
            return prev.map((m) =>
              m.id === messageId
                ? { ...m, visibility: res.visibility }
                : m,
            );
          });
        }
        setConversations((prev) =>
          prev.map((c) =>
            c.id === convId ? { ...c, lastMessage: res.lastMessage } : c,
          ),
        );
        if (action === "hide") antdMessage.success("已对用户隐藏该消息");
        else if (action === "unhide") antdMessage.success("已取消隐藏，用户重新可见");
        else antdMessage.success("已删除该消息");
        return true;
      } catch (err) {
        antdMessage.error(err instanceof Error ? err.message : "操作消息失败");
        return false;
      }
    },
    [],
  );

  const activeConversation = useMemo(
    () => conversations.find((c) => c.id === activeConversationId) ?? null,
    [conversations, activeConversationId],
  );

  const totalUnreadOnPage = useMemo(
    () => conversations.reduce((sum, c) => sum + (c.unreadCount || 0), 0),
    [conversations],
  );

  const setNearBottom = useCallback(
    (near: boolean) => {
      isNearBottomRef.current = near;
      if (near && incomingNewCount > 0) {
        setIncomingNewCount(0);
        if (activeConvRef.current && lastSeqRef.current > selfLastReadSeq) {
          void markRead(activeConvRef.current, lastSeqRef.current);
        }
      }
    },
    [incomingNewCount, markRead, selfLastReadSeq],
  );

  return {
    config,
    configLoading,
    connectionState: socketApi.connectionState,
    socketError: socketApi.lastError,
    reconnectSocket: socketApi.reconnect,
    keyword,
    setKeyword,
    filter,
    setFilter: (next: ImAdminInboxFilter) => {
      setFilter(next);
      setPage(1);
    },
    page,
    pageSize: CONV_PAGE_SIZE,
    setPage,
    conversations,
    conversationsTotal,
    conversationsLoading,
    conversationsError,
    totalUnreadOnPage,
    activeConversationId,
    activeConversation,
    selectConversation: (id: string | null) => setActiveConversationId(id),
    messages,
    messagesLoading,
    loadingOlder,
    messagesHasMore,
    peerLastReadSeq,
    selfLastReadSeq,
    incomingNewCount,
    setNearBottom,
    loadOlderMessages,
    sendReply,
    sendAttachment,
    retryMessage,
    moderateMessage,
    refreshAll: async () => {
      await loadConfig();
      await loadConversations();
      if (activeConvRef.current) {
        await loadMessages(activeConvRef.current);
      }
    },
  };
}
