import { useEffect, useState } from "react";
import {
  Button,
  DatePicker,
  InputNumber,
  Modal,
  Radio,
  Select,
  Space,
  Typography,
  message,
} from "antd";
import { CrownOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import AdminUserPicker from "../users/AdminUserPicker";
import { ModalTitle } from "../ui/ModalTitle";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { batchAssignAdminUserVip } from "../../api/client";
import { fetchTierPolicies } from "../../api/songDownloads";
import type { AdminUserListItem } from "../../types/config";
import type { VipTierConfig } from "../../types/songDownloads";

const { Text } = Typography;

const DURATION_PRESETS = [7, 30, 90, 365];

type Props = {
  open: boolean;
  initialSelected?: AdminUserListItem[];
  onClose: () => void;
  onSuccess: () => void;
};

export default function BatchVipModal({
  open,
  initialSelected = [],
  onClose,
  onSuccess,
}: Props) {
  const [confirmModal, confirmContextHolder] = Modal.useModal();
  const [selected, setSelected] = useState<AdminUserListItem[]>([]);
  const [tiers, setTiers] = useState<VipTierConfig[]>([]);
  const [action, setAction] = useState<"grant" | "revoke">("grant");
  const [vipLevel, setVipLevel] = useState(1);
  const [mode, setMode] = useState<"duration_days" | "expires_at">("duration_days");
  const [durationDays, setDurationDays] = useState(30);
  const [expiresAt, setExpiresAt] = useState<dayjs.Dayjs | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [pickerRefreshKey, setPickerRefreshKey] = useState(0);

  useEffect(() => {
    if (!open) return;
    setSelected(initialSelected);
    setAction("grant");
    setVipLevel(1);
    setMode("duration_days");
    setDurationDays(30);
    setExpiresAt(null);
    setPickerRefreshKey((prev) => prev + 1);
    fetchTierPolicies()
      .then((res) => setTiers(res.vipTiers))
      .catch(() => undefined);
  }, [open, initialSelected]);

  const tierName = tiers.find((tier) => tier.level === vipLevel)?.name;
  const levelLabel = `VIP Lv${vipLevel}${tierName ? `（${tierName}）` : ""}`;
  const strategyLabel =
    action === "revoke"
      ? "取消 VIP"
      : mode === "duration_days"
        ? `赋予 ${levelLabel}，时长 +${durationDays} 天`
        : `赋予 ${levelLabel}，到期 ${expiresAt ? expiresAt.format("YYYY-MM-DD HH:mm") : "未选择"}`;

  const handleSubmit = () => {
    if (!selected.length) {
      void message.warning("请先勾选至少一位目标用户");
      return;
    }
    if (action === "grant" && mode === "expires_at") {
      if (!expiresAt || expiresAt.valueOf() <= Date.now()) {
        void message.warning("请选择晚于当前时间的到期时间");
        return;
      }
    }

    confirmModal.confirm({
      title:
        action === "revoke"
          ? `确认取消 ${selected.length} 位用户的 VIP？`
          : `确认为 ${selected.length} 位用户赋予 VIP？`,
      okText: "确认执行",
      cancelText: "取消",
      okButtonProps: { danger: action === "revoke" },
      content: (
        <div className="space-y-1 text-sm">
          <div>操作人数：{selected.length} 位</div>
          <div>执行策略：{strategyLabel}</div>
          <div className="pisa-text-tertiary text-xs">
            {action === "revoke"
              ? "取消后将立即清除所选用户的系统 VIP 状态与到期时间。"
              : "已有有效 VIP 时，时长叠加、等级取最高值上升，不会覆盖原有剩余时长。"}
          </div>
        </div>
      ),
      onOk: async () => {
        setSubmitting(true);
        try {
          const res = await batchAssignAdminUserVip({
            userIds: selected.map((user) => user.id),
            action,
            vipLevel,
            mode,
            durationDays,
            expiresAt: expiresAt?.valueOf(),
          });
          const skippedSuffix =
            res.skippedIds.length > 0 ? `（跳过 ${res.skippedIds.length} 项）` : "";
          void message.success(
            action === "revoke"
              ? `已取消 ${res.updatedCount} 位用户的 VIP${skippedSuffix}`
              : `已成功为 ${res.updatedCount} 位用户赋予 VIP${skippedSuffix}`,
          );
          onSuccess();
          onClose();
        } catch (error) {
          void message.error(error instanceof Error ? error.message : "批量操作失败");
        } finally {
          setSubmitting(false);
        }
      },
    });
  };

  return (
    <>
      {confirmContextHolder}
      <Modal
        open={open}
        centered
        width={MODAL_WIDTH.lg}
        title={
          <ModalTitle
            icon={<CrownOutlined style={{ color: "#faad14" }} />}
            title="批量 VIP 操作"
          />
        }
        onCancel={onClose}
        destroyOnClose
        maskClosable={!submitting}
        footer={
          <div className="flex flex-wrap items-center justify-between gap-3">
            <Text type="secondary" className="text-xs">
              已选 {selected.length} 位用户 · {strategyLabel}
            </Text>
            <Space>
              <Button onClick={onClose} disabled={submitting}>
                取消
              </Button>
              <Button
                type="primary"
                danger={action === "revoke"}
                disabled={selected.length === 0}
                loading={submitting}
                onClick={handleSubmit}
              >
                {action === "revoke"
                  ? `取消 VIP (${selected.length}人)`
                  : `赋予 VIP (${selected.length}人)`}
              </Button>
            </Space>
          </div>
        }
      >
        <div className={MODAL_BODY_SCROLL_CLASS}>
          <div className="space-y-2">
            <div className="flex items-center justify-between gap-2">
              <Text strong className="text-sm">
                1. 勾选目标用户
              </Text>
              <Text type="secondary" className="text-xs">
                支持跨页勾选，也可直接在用户管理列表中预选后打开
              </Text>
            </div>
            <AdminUserPicker
              selected={selected}
              onChange={setSelected}
              refreshKey={pickerRefreshKey}
            />
          </div>

          <div
            className="space-y-3 rounded-lg p-3.5"
            style={{
              border: "1px solid var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            <Text strong className="block text-sm">
              2. 设置 VIP 策略
            </Text>

            <div className="flex flex-wrap items-center gap-4">
              <div className="flex items-center gap-2">
                <span className="text-xs pisa-text-secondary">操作：</span>
                <Radio.Group
                  value={action}
                  optionType="button"
                  onChange={(event) => setAction(event.target.value)}
                >
                  <Radio.Button value="grant">赋予 / 续期 VIP</Radio.Button>
                  <Radio.Button value="revoke">取消 VIP</Radio.Button>
                </Radio.Group>
              </div>

              {action === "grant" ? (
                <div className="flex items-center gap-2">
                  <span className="text-xs pisa-text-secondary">目标等级：</span>
                  {tiers.length > 0 ? (
                    <Select
                      style={{ width: 188 }}
                      value={vipLevel}
                      onChange={setVipLevel}
                      options={tiers.map((tier) => ({
                        value: tier.level,
                        label: `${tier.level} 档（${tier.name}）`,
                      }))}
                    />
                  ) : (
                    <InputNumber
                      min={1}
                      max={1000}
                      precision={0}
                      value={vipLevel}
                      onChange={(value) => setVipLevel(Math.max(1, Number(value) || 1))}
                    />
                  )}
                </div>
              ) : null}
            </div>

            {action === "grant" ? (
              <div className="flex flex-wrap items-center gap-3">
                <Radio.Group
                  value={mode}
                  optionType="button"
                  onChange={(event) => setMode(event.target.value)}
                >
                  <Radio.Button value="duration_days">按天数叠加</Radio.Button>
                  <Radio.Button value="expires_at">指定到期时间</Radio.Button>
                </Radio.Group>

                {mode === "duration_days" ? (
                  <Space size={6} wrap>
                    <InputNumber
                      min={1}
                      max={36500}
                      precision={0}
                      value={durationDays}
                      onChange={(value) => setDurationDays(Math.max(1, Number(value) || 1))}
                      addonAfter="天"
                    />
                    {DURATION_PRESETS.map((days) => (
                      <Button
                        key={days}
                        type={durationDays === days ? "primary" : "default"}
                        ghost={durationDays === days}
                        onClick={() => setDurationDays(days)}
                      >
                        {days}天
                      </Button>
                    ))}
                  </Space>
                ) : (
                  <DatePicker
                    showTime
                    format="YYYY-MM-DD HH:mm:ss"
                    placeholder="请选择到期时间"
                    value={expiresAt}
                    onChange={setExpiresAt}
                    disabledDate={(current) =>
                      current && current.valueOf() < dayjs().startOf("day").valueOf()
                    }
                  />
                )}
              </div>
            ) : null}

            <Text type="secondary" className="block text-xs">
              {action === "revoke"
                ? "取消 VIP 后所选账号立即变为普通用户。"
                : "已有有效 VIP 时，时长会叠加计算，等级按较高档位生效，不会缩短原有有效期。"}
            </Text>
          </div>
        </div>
      </Modal>
    </>
  );
}
