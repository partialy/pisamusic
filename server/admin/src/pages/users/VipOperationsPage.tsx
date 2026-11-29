import { useEffect, useState } from "react";
import {
  Button,
  Card,
  DatePicker,
  InputNumber,
  Modal,
  Radio,
  Select,
  Space,
  Typography,
  message,
} from "antd";
import { CrownOutlined, UndoOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import AdminUserPicker from "../../components/users/AdminUserPicker";
import { batchAssignAdminUserVip } from "../../api/client";
import { fetchTierPolicies } from "../../api/songDownloads";
import { adminCardClasses } from "../../constants/theme";
import type { AdminUserListItem } from "../../types/config";
import type { VipTierConfig } from "../../types/songDownloads";

const { Paragraph, Text } = Typography;

const DURATION_PRESETS = [7, 30, 90, 365];

/**
 * VIP 批量运营：选人与策略直接平铺在页面内，不再套弹窗。
 * 提交前用确认框汇总人数与策略，避免批量误操作。
 */
export default function VipOperationsPage() {
  const [selected, setSelected] = useState<AdminUserListItem[]>([]);
  const [tiers, setTiers] = useState<VipTierConfig[]>([]);
  const [action, setAction] = useState<"grant" | "revoke">("grant");
  const [vipLevel, setVipLevel] = useState(1);
  const [mode, setMode] = useState<"duration_days" | "expires_at">("duration_days");
  const [durationDays, setDurationDays] = useState(30);
  const [expiresAt, setExpiresAt] = useState<dayjs.Dayjs | null>(null);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    fetchTierPolicies()
      .then((res) => setTiers(res.vipTiers))
      .catch(() => undefined);
  }, []);

  const resetForm = () => {
    setSelected([]);
    setAction("grant");
    setVipLevel(1);
    setMode("duration_days");
    setDurationDays(30);
    setExpiresAt(null);
  };

  const tierName = tiers.find((tier) => tier.level === vipLevel)?.name;
  const levelLabel = `VIP Lv${vipLevel}${tierName ? `（${tierName}）` : ""}`;
  const strategyLabel = action === "revoke"
    ? "取消 VIP"
    : mode === "duration_days"
      ? `赋予 ${levelLabel}，时长 +${durationDays} 天`
      : `赋予 ${levelLabel}，到期 ${expiresAt ? expiresAt.format("YYYY-MM-DD HH:mm") : "未选择"}`;

  async function submit() {
    if (!selected.length) {
      message.warning("请先选择至少一位用户");
      return;
    }
    if (action === "grant" && mode === "expires_at") {
      if (!expiresAt || expiresAt.valueOf() <= Date.now()) {
        message.warning("请选择晚于当前时间的到期时间");
        return;
      }
    }
    Modal.confirm({
      title: action === "revoke" ? `确认取消 ${selected.length} 位用户的 VIP？` : `确认为 ${selected.length} 位用户赋予 VIP？`,
      okText: "确认执行",
      cancelText: "取消",
      okButtonProps: { danger: action === "revoke" },
      content: <div className="space-y-1 text-sm">
        <div>操作人数：{selected.length} 位</div>
        <div>执行策略：{strategyLabel}</div>
        <div className="text-slate-500">已有有效 VIP 时，时长叠加、等级取最高值上升。</div>
      </div>,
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
          message.success(
            action === "revoke"
              ? `已取消 ${res.updatedCount} 位用户的 VIP`
              : `已成功为 ${res.updatedCount} 位用户赋予 VIP`,
          );
          setSelected([]);
        } catch (error) {
          message.error(error instanceof Error ? error.message : "批量操作失败");
        } finally {
          setSubmitting(false);
        }
      },
    });
  }

  return (
    <Space direction="vertical" size="middle" className="w-full">
      <Card
        bordered={false}
        className={adminCardClasses}
        title={
          <div className="flex items-center gap-2">
            <CrownOutlined className="text-amber-500 text-lg" />
            <span className="text-lg font-bold text-slate-800 dark:text-slate-100">VIP 批量运营</span>
          </div>
        }
        extra={<Button icon={<UndoOutlined />} onClick={resetForm}>重置</Button>}
      >
        <Paragraph type="secondary" className="!mb-1">
          在下方用户列表搜索并勾选目标账号，再设置赋予策略，确认后叠加 VIP 时长或升档；已存在的 VIP 时长会叠加，不会覆盖。
        </Paragraph>
        <Paragraph className="!mb-0">
          <Text type="secondary">提示：</Text>
          单次操作前请核对账号列表；用户资料中的 VIP 档位选择已隐藏，统一通过本页维护。
        </Paragraph>
      </Card>

      <Card
        bordered={false}
        className={adminCardClasses}
        title="1. 选择用户"
        extra={<Text type="secondary" className="text-xs">支持搜索用户名、邮箱或用户 ID，可跨页多选</Text>}
      >
        <AdminUserPicker selected={selected} onChange={setSelected} />
      </Card>

      <Card bordered={false} className={adminCardClasses} title="2. 设置赋予策略">
        <Space direction="vertical" size="middle" className="w-full">
          <Space wrap size="large">
            <div className="flex items-center gap-2">
              <span className="text-xs text-slate-500">操作：</span>
              <Radio.Group value={action} optionType="button" onChange={(event) => setAction(event.target.value)}>
                <Radio.Button value="grant">赋予 / 续期 VIP</Radio.Button>
                <Radio.Button value="revoke">取消 VIP</Radio.Button>
              </Radio.Group>
            </div>

            {action === "grant" && (
              <div className="flex items-center gap-2">
                <span className="text-xs text-slate-500">目标 VIP 等级：</span>
                {tiers.length > 0 ? (
                  <Select
                    style={{ width: 200 }}
                    value={vipLevel}
                    onChange={setVipLevel}
                    options={tiers.map((tier) => ({
                      value: tier.level,
                      label: `${tier.level} 档（${tier.name}）`,
                    }))}
                  />
                ) : (
                  <InputNumber min={1} max={1000} value={vipLevel} onChange={(value) => setVipLevel(Number(value) || 1)} />
                )}
              </div>
            )}
          </Space>

          {action === "grant" && (
            <div className="flex flex-wrap items-center gap-3">
              <Radio.Group value={mode} optionType="button" onChange={(event) => setMode(event.target.value)}>
                <Radio.Button value="duration_days">按天数叠加</Radio.Button>
                <Radio.Button value="expires_at">指定到期时间</Radio.Button>
              </Radio.Group>

              {mode === "duration_days" ? (
                <Space size={6} wrap>
                  <InputNumber min={1} max={36500} precision={0} value={durationDays}
                    onChange={(value) => setDurationDays(Math.max(1, Number(value) || 1))} addonAfter="天" />
                  {DURATION_PRESETS.map((days) => (
                    <Button key={days} onClick={() => setDurationDays(days)}>{days}天</Button>
                  ))}
                </Space>
              ) : (
                <DatePicker
                  showTime
                  format="YYYY-MM-DD HH:mm:ss"
                  value={expiresAt}
                  onChange={setExpiresAt}
                  disabledDate={(current) => current && current.valueOf() < dayjs().startOf("day").valueOf()}
                />
              )}
            </div>
          )}

          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200 pt-3 dark:border-slate-700">
            <Text type="secondary" className="text-xs">
              已选 {selected.length} 位用户 · {strategyLabel}
            </Text>
            <Button
              type={action === "revoke" ? "default" : "primary"}
              danger={action === "revoke"}
              disabled={selected.length === 0}
              loading={submitting}
              onClick={() => void submit()}
            >
              {action === "revoke" ? `确认取消 (${selected.length}人)` : `确认赋予 (${selected.length}人)`}
            </Button>
          </div>
        </Space>
      </Card>
    </Space>
  );
}
