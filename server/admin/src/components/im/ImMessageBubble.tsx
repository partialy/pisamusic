import { Avatar, Button, Image, Popconfirm, Progress, Spin, Tag, Tooltip } from "antd";
import {
  DeleteOutlined,
  DownloadOutlined,
  EyeInvisibleOutlined,
  EyeOutlined,
  FileOutlined,
  RedoOutlined,
} from "@ant-design/icons";
import type {
  ImFileMessagePayload,
  ImImageMessagePayload,
  ImMessage,
  ImMessageModerationAction,
} from "../../types/im";
import { formatFileSize } from "../../utils/imAttachment";

interface ImMessageBubbleProps {
  message: ImMessage;
  isOwn: boolean;
  peerDisplayName: string;
  peerAvatarUrl: string;
  authorDisplayName: string;
  authorAvatarUrl: string;
  peerLastReadSeq: number;
  onRetry?: (msg: ImMessage) => void;
  onModerate?: (messageId: string, action: ImMessageModerationAction) => void;
}

function formatMessageTime(ts: number): string {
  if (!ts) return "";
  const d = new Date(ts);
  const now = new Date();
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  const isSameDay =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate();
  if (isSameDay) return `${hh}:${mm}`;
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  if (d.getFullYear() === now.getFullYear()) return `${m}/${day} ${hh}:${mm}`;
  return `${d.getFullYear()}/${m}/${day} ${hh}:${mm}`;
}

function SingleTickIcon() {
  return (
    <svg className="h-3 w-3.5 shrink-0" viewBox="0 0 16 14" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round">
      <path d="M2.2 7.5L5.8 11.1L13.6 3.3" />
    </svg>
  );
}

function DoubleTickIcon() {
  return (
    <svg className="h-3 w-4 shrink-0" viewBox="0 0 20 14" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round">
      <path d="M1.6 7.5L5.2 11.1L12.6 3.3" />
      <path d="M8.5 9.6L10.0 11.1L17.6 3.3" />
    </svg>
  );
}

function FailCrossIcon() {
  return (
    <svg className="h-3 w-3 shrink-0" viewBox="0 0 14 14" fill="none" stroke="currentColor" strokeWidth="2.1" strokeLinecap="round">
      <path d="M3.4 3.4L10.6 10.6M10.6 3.4L3.4 10.6" />
    </svg>
  );
}

export default function ImMessageBubble({
  message,
  isOwn,
  peerDisplayName,
  peerAvatarUrl,
  authorDisplayName,
  authorAvatarUrl,
  peerLastReadSeq,
  onRetry,
  onModerate,
}: ImMessageBubbleProps) {
  const avatarSrc = isOwn ? authorAvatarUrl : peerAvatarUrl;
  const fallbackChar = (isOwn ? authorDisplayName : peerDisplayName).trim().slice(0, 1) || "用";
  const isRead = isOwn && !message.localStatus && message.seq > 0 && peerLastReadSeq >= message.seq;
  const isHidden = message.visibility === "hidden";
  const canModerate = Boolean(!message.localStatus && message.seq > 0 && onModerate);

  const imagePayload =
    message.messageType === "image" ? (message.payload as ImImageMessagePayload | null | undefined) : null;
  const filePayload =
    message.messageType === "file" ? (message.payload as ImFileMessagePayload | null | undefined) : null;

  const renderContent = () => {
    if (message.messageType === "image" && imagePayload?.url) {
      return (
        <div
          className={`relative overflow-hidden rounded-2xl border border-[var(--pisa-page-border-strong)] bg-[var(--pisa-page-surface)] ${
            isHidden ? "border-dashed opacity-60" : ""
          }`}
        >
          <Image
            src={imagePayload.url}
            alt={imagePayload.fileName || "图片消息"}
            className="!block max-h-[280px] max-w-[260px] object-cover"
            preview={{ mask: "查看大图" }}
          />
          {message.localStatus === "sending" && typeof message.localUploadPercent === "number" && (
            <div className="absolute inset-0 flex flex-col items-center justify-center bg-black/45 px-4 text-white">
              <Progress
                type="circle"
                size={44}
                percent={message.localUploadPercent}
                strokeColor="#ffffff"
                trailColor="rgba(255,255,255,0.28)"
              />
            </div>
          )}
          <div className="flex items-center justify-between gap-2 border-t border-[var(--pisa-page-line)] px-2.5 py-1 text-[11px] pisa-text-tertiary">
            <span className="truncate">
              {imagePayload.width && imagePayload.height ? `${imagePayload.width}×${imagePayload.height} · ` : ""}
              {formatFileSize(imagePayload.fileSize)}
              {imagePayload.isOriginal ? " · 原图" : ""}
            </span>
            {!message.localStatus && (
              <a
                href={imagePayload.url}
                target="_blank"
                rel="noopener noreferrer"
                className="shrink-0 pisa-text-secondary hover:underline"
              >
                原链接
              </a>
            )}
          </div>
        </div>
      );
    }

    if (message.messageType === "file" && filePayload) {
      return (
        <div
          className={`w-[268px] max-w-full rounded-2xl border px-3.5 py-2.5 ${
            isOwn
              ? "rounded-tr-sm border-neutral-900 bg-neutral-900 text-white dark:border-neutral-100 dark:bg-neutral-100 dark:text-neutral-950"
              : "rounded-tl-sm border-[var(--pisa-page-border-strong)] bg-[var(--pisa-page-surface)] pisa-text-primary"
          } ${isHidden ? "border-dashed opacity-60" : ""}`}
        >
          <div className="flex items-center gap-2.5">
            <div
              className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-lg ${
                isOwn
                  ? "bg-white/15 text-white dark:bg-black/10 dark:text-neutral-950"
                  : "bg-[var(--pisa-page-subtle)] pisa-text-primary"
              }`}
            >
              <FileOutlined className="text-base" />
            </div>
            <div className="min-w-0 flex-1">
              <div className="truncate text-[13px] font-medium" title={filePayload.fileName}>
                {filePayload.fileName}
              </div>
              <div
                className={`mt-0.5 flex items-center gap-1.5 text-[11px] ${
                  isOwn ? "text-white/70 dark:text-neutral-600" : "pisa-text-tertiary"
                }`}
              >
                {filePayload.ext && <span className="uppercase">{filePayload.ext}</span>}
                <span>·</span>
                <span>{formatFileSize(filePayload.fileSize)}</span>
              </div>
            </div>
            {!message.localStatus && filePayload.url && (
              <Tooltip title="下载文件">
                <a
                  href={filePayload.url}
                  target="_blank"
                  rel="noopener noreferrer"
                  download={filePayload.fileName}
                  className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-lg transition-colors ${
                    isOwn
                      ? "bg-white/15 text-white hover:bg-white/25 dark:bg-black/10 dark:text-neutral-950 dark:hover:bg-black/20"
                      : "bg-[var(--pisa-page-subtle)] pisa-text-primary hover:bg-[var(--pisa-page-hover)]"
                  }`}
                >
                  <DownloadOutlined />
                </a>
              </Tooltip>
            )}
          </div>
          {message.localStatus === "sending" && typeof message.localUploadPercent === "number" && (
            <div className="mt-2">
              <Progress
                percent={message.localUploadPercent}
                size="small"
                showInfo={false}
                strokeColor={isOwn ? "#a3a3a3" : "#171717"}
              />
            </div>
          )}
        </div>
      );
    }

    return (
      <div
        className={`${
          isOwn
            ? "whitespace-pre-wrap break-words rounded-2xl rounded-tr-sm border border-neutral-900 bg-neutral-900 px-3.5 py-2 text-[13.5px] leading-relaxed text-white dark:border-neutral-100 dark:bg-neutral-100 dark:text-neutral-950"
            : "whitespace-pre-wrap break-words rounded-2xl rounded-tl-sm border border-[var(--pisa-page-border-strong)] bg-[var(--pisa-page-surface)] px-3.5 py-2 text-[13.5px] leading-relaxed pisa-text-primary"
        } ${isHidden ? "border-dashed opacity-60" : ""}`}
      >
        {message.content}
      </div>
    );
  };

  return (
    <div className={`group flex items-start gap-2.5 ${isOwn ? "flex-row-reverse" : "flex-row"}`}>
      <Avatar
        size={32}
        src={avatarSrc || undefined}
        className="shrink-0 bg-neutral-900 font-semibold text-white dark:bg-neutral-100 dark:text-neutral-900"
      >
        {fallbackChar}
      </Avatar>

      <div className={`flex max-w-[min(74%,560px)] flex-col gap-1 ${isOwn ? "items-end" : "items-start"}`}>
        {/* 内部审计来源、隐藏状态与时间（不暴露给普通用户） */}
        <div className="flex flex-wrap items-center gap-1.5 text-[11px] pisa-text-tertiary">
          {isOwn ? (
            message.senderOrigin === "admin" ? (
              <Tag className="!m-0 !px-1.5 !text-[10px] !leading-[16px]">
                Admin 代发 · {message.adminOperatorUsername || "管理员"}
              </Tag>
            ) : (
              <Tag className="!m-0 !px-1.5 !text-[10px] !leading-[16px]">
                作者 PM 端发送
              </Tag>
            )
          ) : (
            <span>{peerDisplayName}</span>
          )}
          {isHidden && (
            <Tag className="!m-0 !px-1.5 !text-[10px] !leading-[16px]">
              已对用户隐藏
            </Tag>
          )}
          <span className="tabular-nums">{formatMessageTime(message.createdAt)}</span>
        </div>

        {/* 气泡 + 侧边状态 / 治理操作栏 */}
        <div className={`flex items-center gap-1.5 ${isOwn ? "flex-row-reverse" : "flex-row"}`}>
          {renderContent()}

          {isOwn && message.localStatus === "sending" && <Spin size="small" />}
          {isOwn && message.localStatus === "failed" && onRetry && (
            <Tooltip title={message.localError ? `重发（${message.localError}）` : "点击按原消息 ID 幂等重发"}>
              <Button
                type="text"
                danger
                size="small"
                shape="circle"
                icon={<RedoOutlined />}
                onClick={() => onRetry(message)}
                aria-label="重发消息"
              />
            </Tooltip>
          )}

          {canModerate && (
            <div className="flex items-center gap-0.5 opacity-0 transition-opacity group-hover:opacity-100">
              <Tooltip title={isHidden ? "取消隐藏（用户恢复可见）" : "对用户隐藏（作者与后台仍可见）"}>
                <Button
                  type="text"
                  size="small"
                  shape="circle"
                  icon={isHidden ? <EyeOutlined /> : <EyeInvisibleOutlined />}
                  onClick={() => onModerate?.(message.id, isHidden ? "unhide" : "hide")}
                  aria-label={isHidden ? "取消隐藏消息" : "隐藏消息"}
                />
              </Tooltip>
              <Popconfirm
                title="确认删除该消息？"
                description="删除后用户、作者与后台均不可见且无法恢复。"
                okText="确认删除"
                cancelText="取消"
                okButtonProps={{ danger: true }}
                onConfirm={() => onModerate?.(message.id, "delete")}
              >
                <Tooltip title="逻辑删除消息">
                  <Button
                    type="text"
                    size="small"
                    danger
                    shape="circle"
                    icon={<DeleteOutlined />}
                    aria-label="删除消息"
                  />
                </Tooltip>
              </Popconfirm>
            </div>
          )}
        </div>

        {/* Telegram 风格四态回执：发送中 / 灰单勾 / 黑白双勾 / 红叉发送失败 */}
        {isOwn && (
          <div className="flex items-center gap-1 px-0.5 text-[11px]">
            {message.localStatus === "sending" ? (
              <span className="pisa-text-tertiary">
                {typeof message.localUploadPercent === "number" && message.localUploadPercent < 100
                  ? `上传中 ${message.localUploadPercent}%…`
                  : "发送中…"}
              </span>
            ) : message.localStatus === "failed" ? (
              <button
                type="button"
                className="inline-flex cursor-pointer items-center gap-1 border-0 bg-transparent p-0 text-rose-500 hover:underline"
                onClick={() => onRetry?.(message)}
              >
                <FailCrossIcon />
                <span>发送失败</span>
              </button>
            ) : isRead ? (
              <span className="inline-flex items-center gap-1 font-medium text-neutral-900 dark:text-neutral-100" title="对方已读">
                <DoubleTickIcon />
                <span>对方已读</span>
              </span>
            ) : (
              <span className="inline-flex items-center gap-1 pisa-text-tertiary" title="发送成功（服务端已持久化）">
                <SingleTickIcon />
                <span>已持久化</span>
              </span>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
