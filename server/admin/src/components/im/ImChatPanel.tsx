import { useEffect, useLayoutEffect, useRef, useState, type ClipboardEvent, type DragEvent } from "react";
import {
  Alert,
  Avatar,
  Button,
  Checkbox,
  Descriptions,
  Empty,
  Input,
  Modal,
  Space,
  Spin,
  Tag,
  Tooltip,
  message as antdMessage,
} from "antd";
import {
  ArrowDownOutlined,
  CopyOutlined,
  LeftOutlined,
  PaperClipOutlined,
  PictureOutlined,
  SendOutlined,
  StopOutlined,
  UserOutlined,
} from "@ant-design/icons";
import { deleteAdminImUserMute, fetchAdminImUserDetail } from "../../api/im";
import type {
  AdminImConfig,
  ImConversation,
  ImMessage,
  ImMessageModerationAction,
  ImMuteInfo,
  ImUserDetail,
} from "../../types/im";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { formatTimestamp } from "../../utils/date";
import { formatFileSize } from "../../utils/imAttachment";
import ImMessageBubble from "./ImMessageBubble";

interface ImChatPanelProps {
  config: AdminImConfig | null;
  adminUsername: string;
  conversation: ImConversation | null;
  messages: ImMessage[];
  loading: boolean;
  loadingOlder: boolean;
  hasMore: boolean;
  peerLastReadSeq: number;
  incomingNewCount: number;
  showMobileBack: boolean;
  onMobileBack: () => void;
  onNearBottomChange: (near: boolean) => void;
  onLoadOlder: () => Promise<boolean>;
  onSend: (content: string) => Promise<boolean>;
  onSendAttachment: (file: File, kind: "image" | "file", sendOriginal?: boolean) => Promise<boolean>;
  onRetry: (msg: ImMessage) => Promise<void>;
  onModerate: (messageId: string, action: ImMessageModerationAction) => Promise<boolean>;
  onOpenMute: () => void;
  onMuteQuickCleared: (userId: string, nextMute: ImMuteInfo | null) => void;
}

export default function ImChatPanel({
  config,
  adminUsername,
  conversation,
  messages,
  loading,
  loadingOlder,
  hasMore,
  peerLastReadSeq,
  incomingNewCount,
  showMobileBack,
  onMobileBack,
  onNearBottomChange,
  onLoadOlder,
  onSend,
  onSendAttachment,
  onRetry,
  onModerate,
  onOpenMute,
  onMuteQuickCleared,
}: ImChatPanelProps) {
  const [draft, setDraft] = useState("");
  const [sending, setSending] = useState(false);
  const [unmuting, setUnmuting] = useState(false);
  const [sendOriginal, setSendOriginal] = useState(false);
  const [dragOver, setDragOver] = useState(false);
  const [detailOpen, setDetailOpen] = useState(false);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState("");
  const [detailData, setDetailData] = useState<ImUserDetail | null>(null);
  const detailAbortRef = useRef<AbortController | null>(null);

  const scrollRef = useRef<HTMLDivElement | null>(null);
  const imageInputRef = useRef<HTMLInputElement | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const prevScrollHeightRef = useRef<number | null>(null);
  const prevConvIdRef = useRef<string | null>(null);
  const prevMsgCountRef = useRef<number>(0);

  const maxTextLength = config?.maxTextLength ?? 2000;
  const authorDisplayName =
    config?.effectiveOfficialProfile?.displayName || config?.inheritedProfile.displayName || "作者";
  const authorAvatarUrl =
    config?.effectiveOfficialProfile?.avatarUrl || config?.inheritedProfile.avatarUrl || "";
  const authorUserId = config?.authorUserId ?? "";

  useEffect(() => {
    setDraft("");
    prevScrollHeightRef.current = null;
    detailAbortRef.current?.abort();
    setDetailOpen(false);
    setDetailData(null);
    setDetailError("");
  }, [conversation?.id]);

  useEffect(() => {
    return () => detailAbortRef.current?.abort();
  }, []);

  const loadUserDetail = async (userId: string) => {
    detailAbortRef.current?.abort();
    const controller = new AbortController();
    detailAbortRef.current = controller;
    setDetailLoading(true);
    setDetailError("");
    try {
      const data = await fetchAdminImUserDetail(userId, controller.signal);
      if (!controller.signal.aborted) {
        setDetailData(data);
      }
    } catch (err) {
      if (!controller.signal.aborted) {
        setDetailError(err instanceof Error ? err.message : "获取用户详情失败");
      }
    } finally {
      if (detailAbortRef.current === controller) detailAbortRef.current = null;
      if (!controller.signal.aborted) setDetailLoading(false);
    }
  };

  const handleOpenDetail = () => {
    if (!conversation?.peerProfile.userId) return;
    setDetailOpen(true);
    void loadUserDetail(conversation.peerProfile.userId);
  };

  const handleCopyField = async (label: string, value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      antdMessage.success(`已复制${label}`);
    } catch {
      antdMessage.error("复制失败");
    }
  };

  // 向上加载历史时保持滚动锚点；切换会话或底部收到新消息时滚到底
  useLayoutEffect(() => {
    const el = scrollRef.current;
    if (!el) return;

    if (prevScrollHeightRef.current !== null) {
      const delta = el.scrollHeight - prevScrollHeightRef.current;
      el.scrollTop = Math.max(0, el.scrollTop + delta);
      prevScrollHeightRef.current = null;
    } else if (
      prevConvIdRef.current !== (conversation?.id ?? null) ||
      (messages.length > prevMsgCountRef.current && incomingNewCount === 0)
    ) {
      el.scrollTop = el.scrollHeight;
      onNearBottomChange(true);
    }

    prevConvIdRef.current = conversation?.id ?? null;
    prevMsgCountRef.current = messages.length;
  }, [conversation?.id, messages.length, incomingNewCount, onNearBottomChange]);

  const handleScroll = () => {
    const el = scrollRef.current;
    if (!el) return;
    const near = el.scrollHeight - el.scrollTop - el.clientHeight < 72;
    onNearBottomChange(near);
  };

  const handleLoadOlder = async () => {
    const el = scrollRef.current;
    if (el) prevScrollHeightRef.current = el.scrollHeight;
    const loaded = await onLoadOlder();
    if (!loaded) prevScrollHeightRef.current = null;
  };

  const scrollToBottom = () => {
    const el = scrollRef.current;
    if (!el) return;
    el.scrollTo({ top: el.scrollHeight, behavior: "smooth" });
    onNearBottomChange(true);
  };

  const handleSubmit = async () => {
    const text = draft.trim();
    if (!text || sending || !conversation?.id) return;
    setSending(true);
    const prevDraft = draft;
    setDraft("");
    try {
      const ok = await onSend(text);
      if (!ok) setDraft(prevDraft);
    } finally {
      setSending(false);
    }
  };

  const handleFilesSelected = async (files: FileList | File[] | null, kind: "image" | "file") => {
    if (!files || !conversation?.id || !config?.enabled) return;
    const list = Array.from(files);
    for (const file of list) {
      await onSendAttachment(file, kind, kind === "image" ? sendOriginal : false);
    }
  };

  const handlePaste = (e: ClipboardEvent<HTMLTextAreaElement>) => {
    if (!config?.enabled || !conversation?.id) return;
    const items = e.clipboardData?.items;
    if (!items) return;
    const pastedImages: File[] = [];
    for (const item of Array.from(items)) {
      if (item.kind === "file" && item.type.startsWith("image/")) {
        const f = item.getAsFile();
        if (f) pastedImages.push(f);
      }
    }
    if (pastedImages.length > 0) {
      e.preventDefault();
      void handleFilesSelected(pastedImages, "image");
    }
  };

  const handleDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragOver(false);
    if (!config?.enabled || !conversation?.id) return;
    const files = Array.from(e.dataTransfer?.files ?? []);
    if (files.length === 0) return;
    for (const f of files) {
      const kind: "image" | "file" = f.type.startsWith("image/") ? "image" : "file";
      void onSendAttachment(f, kind, kind === "image" ? sendOriginal : false);
    }
  };

  const handleQuickUnmute = async () => {
    if (!conversation) return;
    setUnmuting(true);
    try {
      await deleteAdminImUserMute(conversation.peerProfile.userId);
      antdMessage.success("已解除用户 IM 禁言");
      onMuteQuickCleared(conversation.peerProfile.userId, null);
    } catch (err) {
      antdMessage.error(err instanceof Error ? err.message : "解除禁言失败");
    } finally {
      setUnmuting(false);
    }
  };

  if (!conversation) {
    return (
      <div className="flex h-full items-center justify-center bg-[var(--pisa-page-subtle)] p-6">
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description="请从左侧选择一位用户会话开始查看或回复"
        />
      </div>
    );
  }

  const peerName = conversation.peerProfile.displayName || "用户";
  const peerInitial = peerName.trim().slice(0, 1) || "用";
  const peerOnline = Boolean(conversation.presence?.online);
  const mute = conversation.muted?.muted ? conversation.muted : null;
  const charCount = [...draft].length;
  const overLimit = charCount > maxTextLength;
  const imageMaxLabel = formatFileSize(config?.imageMaxSizeBytes ?? 10 * 1024 * 1024);
  const fileMaxLabel = formatFileSize(config?.fileMaxSizeBytes ?? 1024 * 1024 * 1024);

  return (
    <div
      className={`relative flex h-full min-h-0 min-w-0 flex-col bg-[var(--pisa-page-subtle)] ${
        dragOver ? "ring-2 ring-inset ring-neutral-900 dark:ring-neutral-100" : ""
      }`}
      onDragOver={(e) => {
        e.preventDefault();
        if (!dragOver) setDragOver(true);
      }}
      onDragLeave={(e) => {
        if (e.currentTarget === e.target) setDragOver(false);
      }}
      onDrop={handleDrop}
    >
      {/* 顶栏：38px 圆形头像不叠加右下角绿点，仅由昵称下方状态行展示真实单向在线态 */}
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2.5">
          {showMobileBack && (
            <Button size="small" icon={<LeftOutlined />} onClick={onMobileBack}>
              列表
            </Button>
          )}
          <Avatar
            size={38}
            src={conversation.peerProfile.avatarUrl || undefined}
            className="shrink-0 bg-neutral-900 font-semibold text-white dark:bg-neutral-100 dark:text-neutral-900"
          >
            {peerInitial}
          </Avatar>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="truncate text-sm font-bold pisa-text-primary">{peerName}</span>
              <Tag className="!m-0 font-mono text-[11px]">UID: {conversation.peerProfile.userId}</Tag>
              {mute && (
                <Tag color="red" className="!m-0">
                  已禁言
                </Tag>
              )}
            </div>
            <div
              className={`mt-0.5 flex items-center gap-1.5 text-[11.5px] font-medium ${
                peerOnline ? "text-emerald-600 dark:text-emerald-400" : "pisa-text-tertiary"
              }`}
            >
              <span
                className={`inline-block h-1.5 w-1.5 rounded-full ${
                  peerOnline ? "bg-emerald-500" : "bg-neutral-400"
                }`}
              />
              <span>{peerOnline ? "在线 · 用户已连接 /im" : "离线 · 回复将持久化保存"}</span>
            </div>
          </div>
        </div>

        <Space size={8}>
          <Button size="small" icon={<UserOutlined />} onClick={handleOpenDetail}>
            用户详情
          </Button>
          <Button size="small" icon={<StopOutlined />} danger={Boolean(mute)} onClick={onOpenMute}>
            {mute ? "编辑禁言" : "禁言设置"}
          </Button>
        </Space>
      </div>

      {/* 禁言提示条 */}
      {mute && (
        <Alert
          type="error"
          banner
          message={
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
              <span>
                该用户当前已被禁言（
                {mute.forever
                  ? "永久禁言"
                  : `到期：${mute.mutedUntil ? formatTimestamp(mute.mutedUntil) : "未知"}`}
                {mute.reason ? `，原因：${mute.reason}` : ""}
                ）。禁言仅限制用户发送，后台与作者仍可正常回复。
              </span>
              <Button size="small" danger loading={unmuting} onClick={() => void handleQuickUnmute()}>
                立即解除
              </Button>
            </div>
          }
        />
      )}

      {/* 消息滚动流 */}
      <div
        ref={scrollRef}
        onScroll={handleScroll}
        className="min-h-0 flex-1 space-y-3.5 overflow-y-auto px-4 py-4"
      >
        {hasMore ? (
          <div className="flex justify-center">
            <Button size="small" loading={loadingOlder} onClick={() => void handleLoadOlder()}>
              加载更早历史消息
            </Button>
          </div>
        ) : messages.length > 0 ? (
          <div className="text-center text-[11px] pisa-text-tertiary">已展示全部历史消息</div>
        ) : null}

        {loading && messages.length === 0 ? (
          <div className="flex h-48 items-center justify-center">
            <Spin />
          </div>
        ) : messages.length === 0 ? (
          <div className="py-16">
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无消息记录" />
          </div>
        ) : (
          messages.map((msg) => (
            <ImMessageBubble
              key={msg.seq > 0 ? `seq-${msg.seq}` : `local-${msg.clientMessageId}`}
              message={msg}
              isOwn={msg.senderUserId === authorUserId}
              peerDisplayName={peerName}
              peerAvatarUrl={conversation.peerProfile.avatarUrl}
              authorDisplayName={authorDisplayName}
              authorAvatarUrl={authorAvatarUrl}
              peerLastReadSeq={peerLastReadSeq}
              onRetry={(failed) => void onRetry(failed)}
              onModerate={(messageId, action) => void onModerate(messageId, action)}
            />
          ))
        )}
      </div>

      {/* 悬浮新消息跳底胶囊 */}
      {incomingNewCount > 0 && (
        <Button
          type="primary"
          size="small"
          shape="round"
          icon={<ArrowDownOutlined />}
          onClick={scrollToBottom}
          className="absolute bottom-40 right-5 z-10 shadow-md"
        >
          {incomingNewCount} 条新消息
        </Button>
      )}

      {/* 隐藏文件选择器 */}
      <input
        ref={imageInputRef}
        type="file"
        accept="image/*"
        multiple
        className="hidden"
        onChange={(e) => {
          void handleFilesSelected(e.target.files, "image");
          e.target.value = "";
        }}
      />
      <input
        ref={fileInputRef}
        type="file"
        multiple
        className="hidden"
        onChange={(e) => {
          void handleFilesSelected(e.target.files, "file");
          e.target.value = "";
        }}
      />

      {/* 底部回复与富媒体工具栏 */}
      <div className="border-t border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] px-4 py-2.5">
        <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            <Tooltip title={`发送图片（上限 ${imageMaxLabel}；默认 WebP 90% 压缩，GIF / <300KB 保持原图）`}>
              <Button
                size="small"
                icon={<PictureOutlined />}
                disabled={!config?.enabled}
                onClick={() => imageInputRef.current?.click()}
              >
                图片
              </Button>
            </Tooltip>
            <Checkbox
              checked={sendOriginal}
              disabled={!config?.enabled}
              onChange={(e) => setSendOriginal(e.target.checked)}
              className="!text-xs pisa-text-secondary"
            >
              原图
            </Checkbox>
            <Tooltip title={`发送文件（上限 ${fileMaxLabel}；大文件自动分片直传）`}>
              <Button
                size="small"
                icon={<PaperClipOutlined />}
                disabled={!config?.enabled}
                onClick={() => fileInputRef.current?.click()}
              >
                文件
              </Button>
            </Tooltip>
          </div>
          <span className="text-[11px] pisa-text-tertiary">支持粘贴截图或拖拽图片/文件至窗口</span>
        </div>

        <Input.TextArea
          rows={3}
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onPaste={handlePaste}
          onKeyDown={(e) => {
            if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
              e.preventDefault();
              void handleSubmit();
            }
          }}
          placeholder="输入回复内容（Ctrl + Enter 快捷发送，自动同步至用户端与作者 PM 端）…"
          disabled={!config?.enabled}
        />
        <div className="mt-2 flex flex-wrap items-center justify-between gap-2">
          <span className="text-xs pisa-text-tertiary">
            将以 <b className="pisa-text-primary">{authorDisplayName}</b> 官方身份发出（内部审计记录：
            {adminUsername}）
          </span>
          <Space size={10}>
            <span className={`text-xs tabular-nums ${overLimit ? "font-medium text-rose-500" : "pisa-text-tertiary"}`}>
              {charCount} / {maxTextLength}
            </span>
            <Button
              type="primary"
              size="small"
              icon={<SendOutlined />}
              loading={sending}
              disabled={!config?.enabled || !draft.trim() || overLimit}
              onClick={() => void handleSubmit()}
            >
              发送回复
            </Button>
          </Space>
        </div>
      </div>

      <Modal
        open={detailOpen}
        centered
        width={MODAL_WIDTH.sm}
        title={<ModalTitle icon={<UserOutlined />} title="用户详情" />}
        onCancel={() => setDetailOpen(false)}
        footer={
          <Button onClick={() => setDetailOpen(false)}>关闭</Button>
        }
      >
        {detailLoading && !detailData ? (
          <div className="flex justify-center py-8">
            <Spin />
          </div>
        ) : detailError && !detailData ? (
          <Alert
            type="error"
            showIcon
            message={detailError}
            action={
              <Button
                size="small"
                onClick={() => {
                  if (conversation?.peerProfile.userId) {
                    void loadUserDetail(conversation.peerProfile.userId);
                  }
                }}
              >
                重试
              </Button>
            }
          />
        ) : (
          <Descriptions size="small" bordered column={1} labelStyle={{ width: 96 }}>
            {[
              { label: "用户名", value: detailData?.username || "" },
              { label: "手机号", value: detailData?.phone || "" },
              { label: "邮箱", value: detailData?.email || "" },
              { label: "用户 ID", value: detailData?.userId || conversation.peerProfile.userId, mono: true },
            ].map((row) => (
              <Descriptions.Item key={row.label} label={row.label}>
                <div className="flex items-center justify-between gap-2">
                  <span
                    className={`min-w-0 break-all ${row.mono ? "font-mono text-xs" : ""} ${
                      row.value ? "pisa-text-primary" : "pisa-text-tertiary"
                    }`}
                  >
                    {row.value || "未绑定"}
                  </span>
                  {row.value ? (
                    <Tooltip title={`复制${row.label}`}>
                      <Button
                        type="text"
                        size="small"
                        icon={<CopyOutlined />}
                        onClick={() => void handleCopyField(row.label, row.value)}
                      />
                    </Tooltip>
                  ) : null}
                </div>
              </Descriptions.Item>
            ))}
          </Descriptions>
        )}
      </Modal>
    </div>
  );
}
