import { Avatar, Button, Spin, Tag, Tooltip } from "antd";
import { RedoOutlined } from "@ant-design/icons";
import type { ImMessage } from "../../types/im";

interface ImMessageBubbleProps {
  message: ImMessage;
  isOwn: boolean;
  peerDisplayName: string;
  peerAvatarUrl: string;
  authorDisplayName: string;
  authorAvatarUrl: string;
  peerLastReadSeq: number;
  onRetry?: (msg: ImMessage) => void;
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
}: ImMessageBubbleProps) {
  const avatarSrc = isOwn ? authorAvatarUrl : peerAvatarUrl;
  const fallbackChar = (isOwn ? authorDisplayName : peerDisplayName).trim().slice(0, 1) || "用";
  const isRead = isOwn && !message.localStatus && message.seq > 0 && peerLastReadSeq >= message.seq;

  return (
    <div className={`flex items-start gap-2.5 ${isOwn ? "flex-row-reverse" : "flex-row"}`}>
      <Avatar
        size={32}
        src={avatarSrc || undefined}
        className="shrink-0 bg-neutral-900 font-semibold text-white dark:bg-neutral-100 dark:text-neutral-900"
      >
        {fallbackChar}
      </Avatar>

      <div className={`flex max-w-[min(74%,560px)] flex-col gap-1 ${isOwn ? "items-end" : "items-start"}`}>
        {/* 内部审计来源与时间（不暴露给普通用户） */}
        <div className="flex items-center gap-1.5 text-[11px] pisa-text-tertiary">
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
          <span className="tabular-nums">{formatMessageTime(message.createdAt)}</span>
        </div>

        {/* 气泡（黑白高对比） + 己方左侧状态（转圈 / 失败重发图标） */}
        <div className={`flex items-center gap-2 ${isOwn ? "flex-row-reverse" : "flex-row"}`}>
          <div
            className={
              isOwn
                ? "whitespace-pre-wrap break-words rounded-2xl rounded-tr-sm border border-neutral-900 bg-neutral-900 px-3.5 py-2 text-[13.5px] leading-relaxed text-white dark:border-neutral-100 dark:bg-neutral-100 dark:text-neutral-950"
                : "whitespace-pre-wrap break-words rounded-2xl rounded-tl-sm border border-[var(--pisa-page-border-strong)] bg-[var(--pisa-page-surface)] px-3.5 py-2 text-[13.5px] leading-relaxed pisa-text-primary"
            }
          >
            {message.content}
          </div>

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
        </div>

        {/* Telegram 风格四态回执：发送中 / 灰单勾 / 黑白双勾 / 红叉发送失败 */}
        {isOwn && (
          <div className="flex items-center gap-1 px-0.5 text-[11px]">
            {message.localStatus === "sending" ? (
              <span className="pisa-text-tertiary">发送中…</span>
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
