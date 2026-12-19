import { useEffect, useState } from "react";
import { Button, DatePicker, Form, Input, Modal, Radio, Space, message } from "antd";
import { StopOutlined } from "@ant-design/icons";
import dayjs, { type Dayjs } from "dayjs";
import { MODAL_WIDTH } from "../../constants/theme";
import { deleteAdminImUserMute, saveAdminImUserMute } from "../../api/im";
import type { ImMuteInfo } from "../../types/im";
import { ModalTitle } from "../ui/ModalTitle";

interface ImMuteModalProps {
  open: boolean;
  userId: string;
  userDisplayName: string;
  currentMute: ImMuteInfo | null;
  onCancel: () => void;
  onUpdated: (mute: ImMuteInfo | null) => void;
}

type MuteMode = "timed" | "forever";

export default function ImMuteModal({
  open,
  userId,
  userDisplayName,
  currentMute,
  onCancel,
  onUpdated,
}: ImMuteModalProps) {
  const [mode, setMode] = useState<MuteMode>("timed");
  const [until, setUntil] = useState<Dayjs | null>(dayjs().add(24, "hour"));
  const [reason, setReason] = useState("");
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!open) return;
    if (currentMute?.muted) {
      setMode(currentMute.forever ? "forever" : "timed");
      setUntil(currentMute.mutedUntil ? dayjs(currentMute.mutedUntil) : dayjs().add(24, "hour"));
      setReason(currentMute.reason || "");
    } else {
      setMode("timed");
      setUntil(dayjs().add(24, "hour"));
      setReason("");
    }
  }, [open, currentMute]);

  const applyPreset = (hours: number) => {
    setMode("timed");
    setUntil(dayjs().add(hours, "hour"));
  };

  const handleSave = async () => {
    if (!userId) return;
    if (mode === "timed") {
      if (!until || until.valueOf() <= Date.now()) {
        message.warning("限时禁言到期时间必须晚于当前时间");
        return;
      }
    }
    setSaving(true);
    try {
      const saved = await saveAdminImUserMute(userId, {
        mutedUntil: mode === "forever" ? null : until!.valueOf(),
        reason: reason.trim(),
      });
      message.success("用户 IM 禁言已生效");
      onUpdated({
        muted: saved.muted,
        mutedUntil: saved.mutedUntil,
        forever: saved.forever,
        reason: saved.reason,
        updatedBy: saved.updatedBy,
        updatedAt: saved.updatedAt,
      });
    } catch (err) {
      message.error(err instanceof Error ? err.message : "保存禁言失败");
    } finally {
      setSaving(false);
    }
  };

  const handleUnmute = async () => {
    if (!userId) return;
    setSaving(true);
    try {
      await deleteAdminImUserMute(userId);
      message.success("已解除用户 IM 禁言");
      onUpdated(null);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "解除禁言失败");
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal
      open={open}
      centered
      width={MODAL_WIDTH.sm}
      title={
        <ModalTitle
          icon={<StopOutlined className="text-rose-500" />}
          title={currentMute?.muted ? "编辑 IM 禁言" : "设置 IM 禁言"}
          idText={userId}
        />
      }
      onCancel={onCancel}
      footer={
        <div className="flex items-center justify-between gap-2">
          <div>
            {currentMute?.muted && (
              <Button danger loading={saving} onClick={() => void handleUnmute()}>
                解除禁言
              </Button>
            )}
          </div>
          <Space>
            <Button onClick={onCancel}>取消</Button>
            <Button type="primary" loading={saving} onClick={() => void handleSave()}>
              保存禁言
            </Button>
          </Space>
        </div>
      }
      destroyOnClose
    >
      <Form layout="vertical" className="pt-2">
        <Form.Item label="目标用户">
          <Input value={`${userDisplayName}（${userId}）`} readOnly />
        </Form.Item>

        <Form.Item label="禁言方式">
          <Radio.Group
            value={mode}
            onChange={(e) => setMode(e.target.value as MuteMode)}
            optionType="button"
            buttonStyle="solid"
          >
            <Radio.Button value="timed">限时禁言</Radio.Button>
            <Radio.Button value="forever">永久禁言</Radio.Button>
          </Radio.Group>
        </Form.Item>

        {mode === "timed" && (
          <Form.Item label="禁言到期时间" extra="禁言仅限制用户发送消息，不限制接收回复及查阅历史记录。">
            <Space direction="vertical" className="w-full" size={8}>
              <Space wrap size={6}>
                <Button size="small" onClick={() => applyPreset(1)}>
                  1 小时
                </Button>
                <Button size="small" onClick={() => applyPreset(24)}>
                  24 小时
                </Button>
                <Button size="small" onClick={() => applyPreset(24 * 7)}>
                  7 天
                </Button>
                <Button size="small" onClick={() => applyPreset(24 * 30)}>
                  30 天
                </Button>
              </Space>
              <DatePicker
                showTime
                className="w-full"
                value={until}
                onChange={(val) => setUntil(val)}
                disabledDate={(current) => Boolean(current && current < dayjs().startOf("day"))}
                placeholder="选择禁言到期时间"
              />
            </Space>
          </Form.Item>
        )}

        <Form.Item label="禁言原因（将向客户端中文展示）">
          <Input.TextArea
            rows={3}
            maxLength={200}
            showCount
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            placeholder="例如：频繁发送广告或无关内容"
          />
        </Form.Item>
      </Form>
    </Modal>
  );
}
