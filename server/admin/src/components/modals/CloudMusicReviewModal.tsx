import { useState } from "react";
import {
  Alert,
  Button,
  Form,
  Image,
  Input,
  Modal,
  Radio,
  Space,
  Tag,
  Typography,
} from "antd";
import {
  AuditOutlined,
  CheckCircleOutlined,
  CloseCircleOutlined,
  DeleteOutlined,
  PlayCircleOutlined,
  SyncOutlined,
} from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import {
  fetchCloudMusicPreviewUrl,
  reviewCloudMusic,
} from "../../api/cloudMusic";
import type {
  CloudMusicReviewInput,
  CloudMusicTrack,
} from "../../types/cloudMusic";
import { DEFAULT_MUSIC_COVER_URL } from "../../utils/songCover";

const { Text } = Typography;
const { TextArea } = Input;

type Props = {
  track: CloudMusicTrack;
  themeColor: string;
  onClose: () => void;
  onReviewed: (track: CloudMusicTrack) => void;
};

export default function CloudMusicReviewModal({
  track,
  onClose,
  onReviewed,
}: Props) {
  const [decision, setDecision] = useState<
    "approve" | "reject" | "resubmit" | "ban_destroy"
  >("approve");
  const [targetStatus, setTargetStatus] = useState<"active" | "disabled">(
    track.status === "disabled" ? "disabled" : "active",
  );
  const [reason, setReason] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [loadingAudio, setLoadingAudio] = useState(false);

  const handlePlayPreview = async () => {
    if (previewUrl) return;
    setLoadingAudio(true);
    setError("");
    try {
      const urls = await fetchCloudMusicPreviewUrl(track.uuid);
      setPreviewUrl(urls.audioUrl);
    } catch (err) {
      setError(err instanceof Error ? err.message : "获取试听地址失败");
    } finally {
      setLoadingAudio(false);
    }
  };

  const handleSubmit = async () => {
    setError("");
    setSubmitting(true);

    try {
      let payload: CloudMusicReviewInput;
      if (decision === "approve") {
        payload = {
          decision: "approve",
          targetStatus,
          reason: reason.trim() || undefined,
        };
      } else if (decision === "reject") {
        if (!reason.trim()) {
          setError("请填写驳回原因（告知用户如何修改并重新提审）");
          setSubmitting(false);
          return;
        }
        payload = { decision: "reject", reason: reason.trim() };
      } else if (decision === "resubmit") {
        payload = { decision: "resubmit", reason: reason.trim() || undefined };
      } else {
        if (!reason.trim()) {
          setError("请填写违规销毁原因说明");
          setSubmitting(false);
          return;
        }
        payload = { decision: "ban_destroy", reason: reason.trim() };
      }

      const updated = await reviewCloudMusic(track.uuid, payload);
      onReviewed(updated);
    } catch (err) {
      setError(err instanceof Error ? err.message : "审核提交失败");
      setSubmitting(false);
    }
  };

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={
            <AuditOutlined
              style={{ color: "var(--pisa-shell-accent, #1677ff)" }}
            />
          }
          title="网盘歌曲审核与状态流转"
          idText={track.uuid}
        />
      }
      width={MODAL_WIDTH.lg}
      onCancel={onClose}
      onOk={() => void handleSubmit()}
      confirmLoading={submitting}
      okText={
        decision === "ban_destroy"
          ? "确认违规销毁"
          : decision === "reject"
            ? "确认驳回修改"
            : decision === "resubmit"
              ? "重置为待审核"
              : "确认审核通过"
      }
      okButtonProps={{
        danger: decision === "ban_destroy" || decision === "reject",
      }}
      cancelText="取消"
      destroyOnClose
    >
      <Form layout="vertical" component={false}>
        <div className={MODAL_BODY_SCROLL_CLASS}>
          {error ? <Alert type="error" showIcon message={error} /> : null}

          <div
            className="rounded-lg p-3"
            style={{
              border: "1px solid var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            <div className="flex items-center justify-between gap-3 flex-wrap">
              <div className="flex items-center gap-3 min-w-0">
                <Image
                  width={52}
                  height={52}
                  src={track.cover?.url || DEFAULT_MUSIC_COVER_URL}
                  fallback={DEFAULT_MUSIC_COVER_URL}
                  preview={Boolean(track.cover?.url)}
                  className="rounded-md object-cover shrink-0"
                  style={{ border: "1px solid var(--pisa-page-line)" }}
                  alt={track.title}
                />
                <div className="min-w-0">
                  <Text strong className="text-sm block truncate">
                    {track.title || "未命名"}
                  </Text>
                  <Text type="secondary" className="text-xs block truncate">
                    {track.artist}
                    {track.album ? ` · ${track.album}` : ""}
                  </Text>
                  <div className="mt-1 flex items-center gap-1.5">
                    <Tag
                      color="geekblue"
                      className="pisa-mono"
                      style={{ marginInlineEnd: 0 }}
                    >
                      {track.format?.toUpperCase() || "-"}
                    </Tag>
                    <Tag color="purple" style={{ marginInlineEnd: 0 }}>
                      {track.owner?.displayName}
                    </Tag>
                  </div>
                </div>
              </div>

              <div>
                {previewUrl ? (
                  <audio
                    controls
                    src={previewUrl}
                    autoPlay
                    className="h-8 w-48"
                  />
                ) : (
                  <Button
                    icon={<PlayCircleOutlined />}
                    loading={loadingAudio}
                    onClick={() => void handlePlayPreview()}
                  >
                    试听音频
                  </Button>
                )}
              </div>
            </div>
          </div>

          <Form.Item label="审核决策与处理动作" className="!mb-0">
            <Radio.Group
              value={decision}
              optionType="button"
              onChange={(e) => setDecision(e.target.value)}
              className="w-full flex"
            >
              <Radio.Button value="approve" className="flex-1 text-center">
                <Space size={4}>
                  <CheckCircleOutlined
                    style={{ color: "var(--pisa-page-success)" }}
                  />
                  <span>审核通过</span>
                </Space>
              </Radio.Button>
              <Radio.Button value="reject" className="flex-1 text-center">
                <Space size={4}>
                  <CloseCircleOutlined style={{ color: "#faad14" }} />
                  <span>驳回修改</span>
                </Space>
              </Radio.Button>
              <Radio.Button value="resubmit" className="flex-1 text-center">
                <Space size={4}>
                  <SyncOutlined
                    style={{ color: "var(--pisa-shell-accent, #1677ff)" }}
                  />
                  <span>重新提审</span>
                </Space>
              </Radio.Button>
              <Radio.Button value="ban_destroy" className="flex-1 text-center">
                <Space size={4}>
                  <DeleteOutlined
                    style={{ color: "var(--pisa-page-danger)" }}
                  />
                  <span>违规销毁</span>
                </Space>
              </Radio.Button>
            </Radio.Group>
          </Form.Item>

          {decision === "approve" ? (
            <div
              className="rounded-lg p-3"
              style={{
                border: "1px solid var(--pisa-page-line)",
                background: "var(--pisa-page-subtle)",
              }}
            >
              <Form.Item label="通过后的初始状态" className="!mb-0">
                <Radio.Group
                  value={targetStatus}
                  onChange={(e) => setTargetStatus(e.target.value)}
                >
                  <Space direction="vertical">
                    <Radio value="active">
                      <span className="font-medium pisa-text-primary">
                        可用 — 立即开放播放
                      </span>
                    </Radio>
                    <Radio value="disabled">
                      <span className="font-medium pisa-text-primary">
                        禁用 — 仅可检索，暂不开放播放
                      </span>
                    </Radio>
                  </Space>
                </Radio.Group>
              </Form.Item>
            </div>
          ) : null}

          {decision === "ban_destroy" ? (
            <Alert
              type="error"
              showIcon
              message="高风险操作"
              description="执行违规销毁后，将立即从对象存储物理删除曲目的音频、封面和歌词文件，并永久清理关联记录！"
            />
          ) : null}

          <Form.Item
            label="审核说明 / 驳回或销毁原因"
            required={decision === "reject" || decision === "ban_destroy"}
            className="!mb-0"
          >
            <TextArea
              rows={3}
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder={
                decision === "reject"
                  ? "例如：音频音质受损严重或歌名歌手与音频不符，请重新上传。"
                  : decision === "ban_destroy"
                    ? "例如：严重涉及违规内容，已予以物理销毁。"
                    : "例如：审核通过，音质与元数据完备。"
              }
            />
          </Form.Item>
        </div>
      </Form>
    </Modal>
  );
}
