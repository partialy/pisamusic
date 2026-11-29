import { useRef, useState } from "react";
import {
  Button,
  Descriptions,
  Image,
  Input,
  Modal,
  Progress,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import {
  CloseCircleOutlined,
  MessageOutlined,
  PictureOutlined,
  SendOutlined,
} from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { uploadFeedbackReplyImage } from "../../api/client";
import type {
  AdminFeedbackDetail,
  FeedbackFormTypeOption,
  FeedbackReplyPayload,
  FeedbackStatus,
} from "../../types/config";
import {
  DEFAULT_FEEDBACK_TYPE_OPTIONS,
  FEEDBACK_STATUS_COLORS,
  feedbackStatusLabel,
  feedbackTypeLabel,
  formatFeedbackTime,
  formatFileSize,
} from "../../utils/feedback";

const { Text } = Typography;
const { TextArea } = Input;

const REPLY_MAX_LENGTH = 2000;
const REPLY_MAX_IMAGES = 9;
const REPLY_MAX_IMAGE_BYTES = 10 * 1024 * 1024;
const ALLOWED_IMAGE_MIMES = new Set(["image/jpeg", "image/png", "image/webp"]);

type ReplyImage = { fileId: string; url: string };

type Props = {
  feedback: AdminFeedbackDetail;
  updating: boolean;
  replying: boolean;
  themeColor: string;
  typeOptions?: FeedbackFormTypeOption[];
  onStatusChange: (status: FeedbackStatus) => void;
  onReply: (payload: FeedbackReplyPayload) => Promise<boolean>;
  onClose: () => void;
};

function displayDeviceValue(value: unknown): string {
  if (value == null) return "-";
  if (typeof value === "string") return value || "-";
  if (typeof value === "number" || typeof value === "boolean") return String(value);
  return JSON.stringify(value);
}

export default function FeedbackDetailModal({
  feedback,
  updating,
  replying,
  themeColor: _,
  typeOptions = DEFAULT_FEEDBACK_TYPE_OPTIONS,
  onStatusChange,
  onReply,
  onClose,
}: Props) {
  const [messageApi, contextHolder] = message.useMessage();
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [replyContent, setReplyContent] = useState("");
  const [replyImages, setReplyImages] = useState<ReplyImage[]>([]);
  const [uploading, setUploading] = useState(false);
  const [uploadPercent, setUploadPercent] = useState(0);

  const deviceEntries = Object.entries(feedback.device || {});
  const isProcessed = feedback.status === "processed";
  const canReply = feedback.status === "pending" && !feedback.hasReply;
  const canRestore = isProcessed && !feedback.hasReply;

  const handlePickFiles = () => fileInputRef.current?.click();

  const handleFiles = async (fileList: FileList | null) => {
    if (!fileList || fileList.length === 0) return;
    const files = Array.from(fileList);
    const remaining = REPLY_MAX_IMAGES - replyImages.length;
    if (remaining <= 0) {
      void messageApi.warning(`回复图片最多 ${REPLY_MAX_IMAGES} 张`);
      return;
    }
    const accepted: File[] = [];
    for (const file of files.slice(0, remaining)) {
      if (!ALLOWED_IMAGE_MIMES.has(file.type)) {
        void messageApi.error(`${file.name}：仅支持 JPEG、PNG、WebP 图片`);
        continue;
      }
      if (file.size > REPLY_MAX_IMAGE_BYTES) {
        void messageApi.error(`${file.name}：单张图片不能超过 ${formatFileSize(REPLY_MAX_IMAGE_BYTES)}`);
        continue;
      }
      accepted.push(file);
    }
    if (files.length > remaining) {
      void messageApi.warning(`回复图片最多 ${REPLY_MAX_IMAGES} 张，已忽略多余文件`);
    }
    if (accepted.length === 0) return;

    setUploading(true);
    setUploadPercent(0);
    try {
      for (const [index, file] of accepted.entries()) {
        const uploaded = await uploadFeedbackReplyImage(feedback.id, file, (percent) => {
          const overall = ((index + percent / 100) / accepted.length) * 100;
          setUploadPercent(Math.round(overall));
        });
        setReplyImages((prev) => [...prev, { fileId: uploaded.fileId, url: uploaded.url }]);
      }
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "上传回复图片失败");
    } finally {
      setUploading(false);
      setUploadPercent(0);
      if (fileInputRef.current) fileInputRef.current.value = "";
    }
  };

  const removeReplyImage = (fileId: string) => {
    setReplyImages((prev) => prev.filter((item) => item.fileId !== fileId));
  };

  const handleSubmitReply = async () => {
    const content = replyContent.trim();
    if (content.length > REPLY_MAX_LENGTH) {
      void messageApi.error(`回复内容不能超过 ${REPLY_MAX_LENGTH} 字`);
      return;
    }
    if (!content && replyImages.length === 0) {
      void messageApi.error("请填写回复内容或上传至少一张图片");
      return;
    }
    const ok = await onReply({ content, imageFileIds: replyImages.map((item) => item.fileId) });
    if (ok) {
      setReplyContent("");
      setReplyImages([]);
    }
  };

  const handleStatusChange = (status: FeedbackStatus) => {
    if (status === "processed" && feedback.hasReply) {
      Modal.confirm({
        title: "关闭已回复的反馈？",
        content: "关闭后该反馈不再向用户下发回复提醒，用户仍可在反馈记录中查看回复内容。",
        okText: "确认关闭",
        cancelText: "取消",
        okButtonProps: { danger: true },
        onOk: () => onStatusChange(status),
      });
      return;
    }
    onStatusChange(status);
  };

  const footer = [
    <Button key="close" onClick={onClose}>
      关闭
    </Button>,
    <Button
      key="status"
      type="primary"
      loading={updating}
      disabled={isProcessed ? !canRestore : false}
      onClick={() => handleStatusChange(isProcessed ? "pending" : "processed")}
      className={isProcessed ? "!bg-amber-500 hover:!bg-amber-600" : "!bg-slate-600 hover:!bg-slate-700"}
    >
      {isProcessed ? (canRestore ? "恢复为进行中" : "已有回复不可恢复") : "关闭反馈"}
    </Button>,
    canReply ? (
      <Button
        key="reply"
        type="primary"
        icon={<SendOutlined />}
        loading={replying}
        disabled={uploading}
        onClick={() => void handleSubmitReply()}
        className="!bg-emerald-600 hover:!bg-emerald-700"
      >
        发送回复
      </Button>
    ) : null,
  ].filter(Boolean);

  return (
    <>
      {contextHolder}
      <Modal
        open
        centered
        title={
          <ModalTitle
            icon={<MessageOutlined className="text-blue-500" />}
            title="反馈详情"
            extra={
              <>
                <Tag color="cyan" className="!mr-0">
                  {feedbackTypeLabel(feedback.feedbackType, typeOptions)}
                </Tag>
                <Tag color={FEEDBACK_STATUS_COLORS[feedback.status] ?? "default"} className="!mr-0">
                  {feedbackStatusLabel(feedback.status)}
                </Tag>
              </>
            }
            idText={feedback.id}
          />
        }
        width={MODAL_WIDTH.lg}
        onCancel={onClose}
        footer={footer}
        destroyOnClose
      >
        <div className={MODAL_BODY_SCROLL_CLASS}>
          <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-4">
            <h4 className="text-xs font-bold text-slate-700 mb-2">反馈内容描述</h4>
            <p className="whitespace-pre-wrap break-words text-sm leading-6 text-slate-800">
              {feedback.description}
            </p>
            {feedback.remark && (
              <div className="mt-3 rounded-lg border border-slate-200 bg-white px-3 py-2">
                <span className="text-[11px] font-semibold text-slate-500">提交备注</span>
                <p className="mt-1 whitespace-pre-wrap break-words text-xs leading-5 text-slate-700">
                  {feedback.remark}
                </p>
              </div>
            )}
          </div>

          <Descriptions
            bordered
            size="small"
            column={{ xxl: 2, xl: 2, lg: 2, md: 2, sm: 1, xs: 1 }}
            className="bg-slate-50/50 rounded-xl overflow-hidden"
          >
            <Descriptions.Item label="反馈 ID">
              <Text copyable={{ text: feedback.id }} className="font-mono text-xs">
                {feedback.id}
              </Text>
            </Descriptions.Item>
            <Descriptions.Item label="历史联系方式">
              <Text copyable={feedback.contact ? { text: feedback.contact } : undefined} className="text-xs text-slate-700">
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

          <div className="rounded-xl border border-slate-200 bg-white p-4">
            <h4 className="text-xs font-bold text-slate-700 mb-3">
              反馈图片 ({feedback.images.length} 张)
            </h4>
            {feedback.images.length === 0 ? (
              <div className="rounded-lg bg-slate-50 py-6 text-center text-xs text-slate-400">
                未上传图片
              </div>
            ) : (
              <Image.PreviewGroup>
                <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 md:grid-cols-4">
                  {feedback.images.map((img, idx) => (
                    <div key={img} className="overflow-hidden rounded-lg border border-slate-200 shadow-2xs">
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
            <div className="rounded-xl border border-emerald-200 bg-emerald-50/60 p-4">
              <div className="mb-2 flex items-center justify-between gap-2">
                <h4 className="text-xs font-bold text-emerald-700">我的回复</h4>
                <span className="text-[11px] text-emerald-700/70">
                  {feedback.replyRead ? "用户已读" : "用户未读"}
                </span>
              </div>
              <p className="whitespace-pre-wrap break-words text-sm leading-6 text-slate-800">
                {feedback.replyContent || "（仅图片）"}
              </p>
              {feedback.replyImages.length > 0 && (
                <Image.PreviewGroup>
                  <div className="mt-3 grid grid-cols-3 gap-2 sm:grid-cols-4">
                    {feedback.replyImages.map((img, idx) => (
                      <div key={img} className="overflow-hidden rounded-lg border border-emerald-200 bg-white">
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
            <div className="rounded-xl border border-slate-200 bg-white p-4">
              <div className="mb-2 flex items-center justify-between gap-2">
                <h4 className="text-xs font-bold text-slate-700">回复用户（一次性，发送后不可修改）</h4>
                <span className="text-[11px] text-slate-400">
                  {replyContent.length}/{REPLY_MAX_LENGTH}
                </span>
              </div>
              <TextArea
                value={replyContent}
                onChange={(e) => setReplyContent(e.target.value)}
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
                  disabled={uploading || replyImages.length >= REPLY_MAX_IMAGES}
                  onClick={handlePickFiles}
                >
                  添加图片（{replyImages.length}/{REPLY_MAX_IMAGES}）
                </Button>
                <span className="text-[11px] text-slate-400">
                  单张 ≤ {formatFileSize(REPLY_MAX_IMAGE_BYTES)}，JPEG / PNG / WebP
                </span>
              </div>
              {uploading && (
                <Progress percent={uploadPercent} size="small" className="mt-2" status="active" />
              )}
              {replyImages.length > 0 && (
                <div className="mt-3 grid grid-cols-3 gap-2 sm:grid-cols-5">
                  {replyImages.map((item) => (
                    <div key={item.fileId} className="group relative overflow-hidden rounded-lg border border-slate-200">
                      <Image src={item.url} alt="回复图片" className="aspect-square object-cover w-full" />
                      <Tooltip title="移除该图片">
                        <button
                          type="button"
                          onClick={() => removeReplyImage(item.fileId)}
                          className="absolute right-1 top-1 rounded-full bg-black/60 p-0.5 text-white opacity-0 transition group-hover:opacity-100"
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
            <div className="rounded-xl border border-slate-200 bg-white p-4">
              <h4 className="text-xs font-bold text-slate-700 mb-3">
                设备上报环境参数
              </h4>
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                {deviceEntries.map(([k, v]) => (
                  <div
                    key={k}
                    className="flex items-center justify-between rounded-lg border border-slate-100 bg-slate-50/80 px-3 py-2 text-xs"
                  >
                    <span className="font-mono font-semibold text-slate-500">{k}</span>
                    <Text copyable={{ text: displayDeviceValue(v) }} className="font-mono text-slate-800 truncate max-w-[240px]">
                      {displayDeviceValue(v)}
                    </Text>
                  </div>
                ))}
              </div>
            </div>
          )}
        </div>
      </Modal>
    </>
  );
}
