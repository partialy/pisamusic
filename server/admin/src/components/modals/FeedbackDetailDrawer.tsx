import { useRef, useState } from "react";
import { Alert, Button, Descriptions, Drawer, Image, Input, Progress, Skeleton, Tag, Tooltip, Typography, message } from "antd";
import { CloseCircleOutlined, PictureOutlined, SendOutlined } from "@ant-design/icons";
import { uploadFeedbackReplyImage } from "../../api/client";
import type { AdminFeedbackDetail, FeedbackFormTypeOption, FeedbackReplyPayload, FeedbackStatus } from "../../types/config";
import {
  DEFAULT_FEEDBACK_TYPE_OPTIONS, FEEDBACK_STATUS_COLORS, feedbackStatusLabel,
  feedbackTypeLabel, formatFeedbackTime, formatFileSize,
} from "../../utils/feedback";

const { Text } = Typography;
const { TextArea } = Input;
const REPLY_MAX_LENGTH = 2000;
const REPLY_MAX_IMAGES = 9;
const REPLY_MAX_IMAGE_BYTES = 10 * 1024 * 1024;
const ALLOWED_IMAGE_MIMES = new Set(["image/jpeg", "image/png", "image/webp"]);

export type FeedbackReplyDraft = { content: string; images: Array<{ fileId: string; url: string }> };

type Props = {
  id: string;
  feedback?: AdminFeedbackDetail;
  error?: string;
  onRetry: () => void;
  updating: boolean;
  replying: boolean;
  uploading: boolean;
  draft: FeedbackReplyDraft;
  onDraftChange: (edit: (draft: FeedbackReplyDraft) => FeedbackReplyDraft) => void;
  onUploadingChange: (uploading: boolean) => void;
  typeOptions?: FeedbackFormTypeOption[];
  onStatusChange: (status: FeedbackStatus) => void;
  onReply: (payload: FeedbackReplyPayload) => Promise<boolean>;
  onClose: () => void;
};

function displayDeviceValue(value: unknown): string {
  if (value == null) return "—";
  if (typeof value === "string") return value || "—";
  if (typeof value === "number" || typeof value === "boolean") return String(value);
  return JSON.stringify(value);
}

export default function FeedbackDetailDrawer({
  id, feedback, error, onRetry, updating, replying, uploading, draft, onDraftChange, onUploadingChange,
  typeOptions = DEFAULT_FEEDBACK_TYPE_OPTIONS, onStatusChange, onReply, onClose,
}: Props) {
  const [messageApi, messageHolder] = message.useMessage();
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [uploadPercent, setUploadPercent] = useState(0);
  const { content: replyContent, images: replyImages } = draft;
  const deviceEntries = Object.entries(feedback?.device || {});
  const isProcessed = feedback?.status === "processed";
  const canReply = feedback?.status === "pending" && !feedback.hasReply;
  const canRestore = isProcessed && !feedback.hasReply;
  const busy = updating || replying || uploading;

  function handlePickFiles() {
    fileInputRef.current?.click();
  }

  async function handleFiles(fileList: FileList | null) {
    const files = Array.from(fileList ?? []);
    if (fileInputRef.current) fileInputRef.current.value = "";
    if (!files.length || !canReply || busy) return;
    const remaining = REPLY_MAX_IMAGES - replyImages.length;
    const accepted: File[] = [];
    for (const file of files.slice(0, remaining)) {
      if (!ALLOWED_IMAGE_MIMES.has(file.type)) {
        void messageApi.error(file.name + "：仅支持 JPEG、PNG、WebP 图片");
      } else if (file.size > REPLY_MAX_IMAGE_BYTES) {
        void messageApi.error(file.name + "：单张图片不能超过 " + formatFileSize(REPLY_MAX_IMAGE_BYTES));
      } else {
        accepted.push(file);
      }
    }
    if (files.length > remaining) void messageApi.warning("回复图片最多 " + REPLY_MAX_IMAGES + " 张，已忽略多余文件");
    if (!accepted.length) return;

    onUploadingChange(true);
    setUploadPercent(0);
    try {
      for (const [index, file] of accepted.entries()) {
        const { fileId, url } = await uploadFeedbackReplyImage(id, file, (percent) => {
          setUploadPercent(Math.round(((index + percent / 100) / accepted.length) * 100));
        });
        onDraftChange((current) => ({ ...current, images: [...current.images, { fileId, url }] }));
      }
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "上传回复图片失败");
    } finally {
      onUploadingChange(false);
      setUploadPercent(0);
    }
  }

  function removeReplyImage(id: string) {
    onDraftChange((current) => ({ ...current, images: current.images.filter((image) => image.fileId !== id) }));
  }

  function handleReply() {
    if (!canReply || busy) return;
    const content = replyContent.trim();
    if (content || replyImages.length) void onReply({ content, imageFileIds: replyImages.map(({ fileId }) => fileId) });
  }

  return (
    <Drawer
      open
      title={(
        <div className="flex flex-wrap items-center gap-2">
          <span>反馈详情</span>
          {feedback && (
            <>
              <Tag color="cyan">{feedbackTypeLabel(feedback.feedbackType, typeOptions)}</Tag>
              <Tag color={FEEDBACK_STATUS_COLORS[feedback.status]}>{feedbackStatusLabel(feedback.status)}</Tag>
            </>
          )}
        </div>
      )}
      width="min(100vw, 720px)"
      onClose={onClose}
      closable={!busy}
      keyboard={!busy}
      maskClosable={!busy}
      footer={feedback && (
        <div className="flex flex-wrap justify-end gap-2">
          <Button onClick={onClose} disabled={busy}>关闭详情</Button>
          <Button
            loading={updating}
            disabled={busy || (isProcessed && !canRestore)}
            onClick={() => onStatusChange(isProcessed ? "pending" : "processed")}
          >
            {isProcessed ? (canRestore ? "恢复为进行中" : "已有回复不可恢复") : "关闭反馈"}
          </Button>
          {canReply && (
            <Button type="primary" icon={<SendOutlined />} loading={replying}
              disabled={busy || (!replyContent.trim() && !replyImages.length)} onClick={handleReply}>
              发送回复
            </Button>
          )}
        </div>
      )}
    >
      {messageHolder}
      {error ? (
        <Alert type="error" showIcon message={error} action={<Button size="small" onClick={onRetry}>重试</Button>} />
      ) : !feedback ? <Skeleton active /> : (
        <div className="space-y-4">
          <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-4">
            <h4 className="text-xs font-bold pisa-text-primary mb-2">反馈内容描述</h4>
            <p className="whitespace-pre-wrap break-words text-sm leading-6 pisa-text-primary">
              {feedback.description}
            </p>
            {feedback.remark && (
              <div className="mt-3 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] px-3 py-2">
                <span className="text-[11px] font-semibold pisa-text-secondary">提交备注</span>
                <p className="mt-1 whitespace-pre-wrap break-words text-xs leading-5 pisa-text-primary">
                  {feedback.remark}
                </p>
              </div>
            )}
          </div>

          <Descriptions
            bordered
            size="small"
            column={{ xxl: 2, xl: 2, lg: 2, md: 2, sm: 1, xs: 1 }}
            className="bg-[var(--pisa-page-subtle)]/50 rounded-md overflow-hidden"
          >
            <Descriptions.Item label="反馈 ID">
              <Text copyable={{ text: feedback.id }} className="font-mono text-xs">
                {feedback.id}
              </Text>
            </Descriptions.Item>
            <Descriptions.Item label="历史联系方式">
              <Text copyable={feedback.contact ? { text: feedback.contact } : undefined} className="text-xs pisa-text-primary">
                {feedback.contact || "-"}
              </Text>
            </Descriptions.Item>
            <Descriptions.Item label="提交时间">
              {formatFeedbackTime(feedback.createdAt)}
            </Descriptions.Item>
            <Descriptions.Item label="回复 / 关闭时间">
              {feedback.repliedAt
                ? `回复 ${formatFeedbackTime(feedback.repliedAt)}`
                : feedback.processedAt
                  ? `关闭 ${formatFeedbackTime(feedback.processedAt)}`
                  : "-"}
            </Descriptions.Item>
          </Descriptions>

          <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] p-4">
            <h4 className="text-xs font-bold pisa-text-primary mb-3">
              反馈图片 ({feedback.images.length} 张)
            </h4>
            {feedback.images.length === 0 ? (
              <div className="rounded-lg bg-[var(--pisa-page-subtle)] py-6 text-center text-xs pisa-text-tertiary">
                未上传图片
              </div>
            ) : (
              <Image.PreviewGroup>
                <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 md:grid-cols-4">
                  {feedback.images.map((img, idx) => (
                    <div key={img} className="overflow-hidden rounded-lg border border-[var(--pisa-page-line)] shadow-2xs">
                      <Image
                        src={img}
                        alt={`反馈图片 ${idx + 1}`}
                        className="aspect-square object-cover w-full"
                      />
                    </div>
                  ))}
                </div>
              </Image.PreviewGroup>
            )}
          </div>

          {feedback.hasReply && (
            <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-4">
              <div className="mb-2 flex items-center justify-between gap-2">
                <h4 className="text-xs font-bold pisa-text-primary">我的回复</h4>
                <span className="text-[11px] pisa-text-secondary">
                  {feedback.replyRead ? "用户已读" : "用户未读"}
                </span>
              </div>
              <p className="whitespace-pre-wrap break-words text-sm leading-6 pisa-text-primary">
                {feedback.replyContent || "（仅图片）"}
              </p>
              {feedback.replyImages.length > 0 && (
                <Image.PreviewGroup>
                  <div className="mt-3 grid grid-cols-3 gap-2 sm:grid-cols-4">
                    {feedback.replyImages.map((img, idx) => (
                      <div key={img} className="overflow-hidden rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)]">
                        <Image
                          src={img}
                          alt={`回复图片 ${idx + 1}`}
                          className="aspect-square object-cover w-full"
                        />
                      </div>
                    ))}
                  </div>
                </Image.PreviewGroup>
              )}
            </div>
          )}

          {canReply && (
            <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] p-4">
              <div className="mb-2 flex items-center justify-between gap-2">
                <h4 className="text-xs font-bold pisa-text-primary">回复用户（一次性，发送后不可修改）</h4>
                <span className="text-[11px] pisa-text-tertiary">
                  {replyContent.length}/{REPLY_MAX_LENGTH}
                </span>
              </div>
              <TextArea
                value={replyContent}
                aria-label="回复内容"
                disabled={replying || updating}
                onChange={(event) => onDraftChange((current) => ({ ...current, content: event.target.value }))}
                placeholder="填写回复内容，或只上传图片"
                autoSize={{ minRows: 4, maxRows: 8 }}
                maxLength={REPLY_MAX_LENGTH}
                showCount={false}
                className="text-sm"
              />
              <div className="mt-3 flex flex-wrap items-center gap-2">
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="image/jpeg,image/png,image/webp"
                  multiple
                  className="hidden"
                  onChange={(e) => void handleFiles(e.target.files)}
                />
                <Button
                  icon={<PictureOutlined />}
                  size="small"
                  disabled={replying || updating || uploading || replyImages.length >= REPLY_MAX_IMAGES}
                  onClick={handlePickFiles}
                >
                  添加图片（{replyImages.length}/{REPLY_MAX_IMAGES}）
                </Button>
                <span className="text-[11px] pisa-text-tertiary">
                  单张 ≤ {formatFileSize(REPLY_MAX_IMAGE_BYTES)}，JPEG / PNG / WebP
                </span>
              </div>
              {uploading && (
                <Progress percent={uploadPercent} size="small" className="mt-2" status="active" />
              )}
              {replyImages.length > 0 && (
                <div className="mt-3 grid grid-cols-3 gap-2 sm:grid-cols-5">
                  {replyImages.map((item) => (
                    <div key={item.fileId} className="group relative overflow-hidden rounded-lg border border-[var(--pisa-page-line)]">
                      <Image src={item.url} alt="回复图片" className="aspect-square object-cover w-full" />
                      <Tooltip title="移除该图片">
                        <button
                          type="button"
                          aria-label="移除回复图片"
                          disabled={replying || updating}
                          onClick={() => removeReplyImage(item.fileId)}
                          className="absolute right-1 top-1 rounded-full bg-black/60 p-0.5 text-white focus-visible:outline focus-visible:outline-2"
                        >
                          <CloseCircleOutlined />
                        </button>
                      </Tooltip>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {deviceEntries.length > 0 && (
            <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] p-4">
              <h4 className="text-xs font-bold pisa-text-primary mb-3">
                设备上报环境参数
              </h4>
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                {deviceEntries.map(([k, v]) => (
                  <div
                    key={k}
                    className="flex items-center justify-between rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3 py-2 text-xs"
                  >
                    <span className="font-mono font-semibold pisa-text-secondary">{k}</span>
                    <Text copyable={{ text: displayDeviceValue(v) }} className="font-mono pisa-text-primary truncate max-w-[240px]">
                      {displayDeviceValue(v)}
                    </Text>
                  </div>
                ))}
              </div>
            </div>
          )}
        </div>
      )}
    </Drawer>
  );
}
