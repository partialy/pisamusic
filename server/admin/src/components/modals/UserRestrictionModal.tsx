import { useState } from "react";
import { DatePicker, Form, Modal, Radio } from "antd";
import type { Dayjs } from "dayjs";
import dayjs from "dayjs";
import type { AdminUserListItem, AdminUserRestriction } from "../../types/config";

type RestrictionMode = "active" | "temporary" | "permanent";

type Props = {
  user: AdminUserListItem;
  saving: boolean;
  onClose: () => void;
  onSave: (restriction: AdminUserRestriction) => void;
};

export default function UserRestrictionModal({ user, saving, onClose, onSave }: Props) {
  const [mode, setMode] = useState<RestrictionMode>(
    () => {
      if (user.accountStatus !== "banned") return "active";
      if (user.banExpiresAt === null) return "permanent";
      return user.banExpiresAt > Date.now() ? "temporary" : "active";
    },
  );
  const [expiresAt, setExpiresAt] = useState<Dayjs | null>(() => user.banExpiresAt == null ? null : dayjs(user.banExpiresAt));
  const [error, setError] = useState("");

  function submit() {
    const deadline = mode === "temporary" ? expiresAt?.valueOf() ?? null : null;
    if (mode === "temporary" && (deadline === null || deadline <= Date.now())) {
      setError("请选择晚于当前时间的封禁到期时间");
      return;
    }
    onSave({ accountStatus: mode === "active" ? "active" : "banned", banExpiresAt: deadline });
  }

  return (
    <Modal
      open
      centered
      title={`账号状态 · ${user.nickname?.trim() || user.username}`}
      confirmLoading={saving}
      closable={!saving}
      maskClosable={!saving}
      keyboard={!saving}
      onCancel={saving ? undefined : onClose}
      onOk={submit}
      okText={mode === "active" ? "恢复正常" : "确认封禁"}
      okButtonProps={{ danger: mode !== "active" }}
      cancelButtonProps={{ disabled: saving }}
      cancelText="取消"
    >
      <Form layout="vertical" disabled={saving}>
        <Form.Item label="账号状态">
          <Radio.Group
            value={mode}
            onChange={(event) => { setMode(event.target.value); setError(""); }}
            options={[
              { label: "正常", value: "active" },
              { label: "临时封禁", value: "temporary" },
              { label: "永久封禁", value: "permanent" },
            ]}
          />
        </Form.Item>
        {mode === "temporary" && (
          <Form.Item label="封禁到期时间" required validateStatus={error ? "error" : undefined} help={error}>
            <DatePicker
              showTime
              value={expiresAt}
              onChange={(value) => { setExpiresAt(value); setError(""); }}
              disabledDate={(date) => date.isBefore(dayjs(), "day")}
              format="YYYY-MM-DD HH:mm:ss"
              placeholder="请选择到期时间"
              className="w-full"
            />
          </Form.Item>
        )}
      </Form>
    </Modal>
  );
}
