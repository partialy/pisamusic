import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Button, Input, InputNumber, Select, Table, Typography } from "antd";
import type { ColumnsType } from "antd/es/table";
import type { CheckinConfig, CheckinDayRewardConfig, CheckinRewardType } from "../../api/checkin";
import { fetchTierPolicies } from "../../api/songDownloads";
import type { VipTierConfig } from "../../types/songDownloads";
import { SystemConfigPanel } from "../system/SystemSettingsPage";

const { Text } = Typography;

type Props = {
  config: CheckinConfig;
  onChange: (edit: (draft: CheckinConfig) => CheckinConfig) => void;
};

export default function CheckinConfigTab({ config, onChange }: Props) {
  const navigate = useNavigate();
  const [vipTiers, setVipTiers] = useState<VipTierConfig[]>([]);
  useEffect(() => {
    let active = true;
    void fetchTierPolicies().then((policies) => {
      if (active) setVipTiers(policies.vipTiers ?? []);
    }).catch(() => undefined);
    return () => { active = false; };
  }, []);

  function updateRewardRow(day: number, patch: Partial<CheckinDayRewardConfig>) {
    onChange((previous) => ({
      ...previous,
      rewards: previous.rewards.map((reward) => reward.day === day ? { ...reward, ...patch } : reward),
    }));
  }

  const tierOptions =
    vipTiers.length > 0
      ? vipTiers.map((t) => ({ label: `VIP ${t.level}档（${t.name}）`, value: t.level }))
      : [{ label: "VIP 1档", value: 1 }];

  const columns: ColumnsType<CheckinDayRewardConfig> = [
    {
      title: "连签天数",
      dataIndex: "day",
      width: 90,
      render: (d: number) => <Text strong>第 {d} 天</Text>,
    },
    {
      title: "奖励类型",
      dataIndex: "rewardType",
      width: 145,
      render: (val: CheckinRewardType, row) => (
        <Select
          size="small"
          style={{ width: "100%" }}
          value={val}
          onChange={(nextType: CheckinRewardType) => {
            updateRewardRow(row.day, {
              rewardType: nextType,
              extraQuota: nextType === "vip" ? 0 : Math.max(1, row.extraQuota || 1),
              vipDays: nextType === "extra_quota" ? 0 : Math.max(1, row.vipDays || 1),
            });
          }}
          options={[
            { label: "额外下载次数", value: "extra_quota" },
            { label: "VIP 时长", value: "vip" },
            { label: "下载次数和 VIP", value: "both" },
          ]}
        />
      ),
    },
    {
      title: "额外下载次数",
      dataIndex: "extraQuota",
      width: 130,
      render: (val: number, row) => (
        <InputNumber
          size="small"
          style={{ width: "100%" }}
          min={0}
          max={10000}
          disabled={row.rewardType === "vip"}
          value={row.rewardType === "vip" ? 0 : val}
          onChange={(v) => updateRewardRow(row.day, { extraQuota: Math.max(0, Math.trunc(v ?? 0)) })}
          addonAfter="次"
        />
      ),
    },
    {
      title: "VIP 天数",
      dataIndex: "vipDays",
      width: 120,
      render: (val: number, row) => (
        <InputNumber
          size="small"
          style={{ width: "100%" }}
          min={0}
          max={3650}
          disabled={row.rewardType === "extra_quota"}
          value={row.rewardType === "extra_quota" ? 0 : val}
          onChange={(v) => updateRewardRow(row.day, { vipDays: Math.max(0, Math.trunc(v ?? 0)) })}
          addonAfter="天"
        />
      ),
    },
    {
      title: "VIP 档位",
      dataIndex: "vipLevel",
      width: 165,
      render: (val: number, row) => (
        <Select
          size="small"
          style={{ width: "100%" }}
          disabled={row.rewardType === "extra_quota"}
          value={val}
          onChange={(v) => updateRewardRow(row.day, { vipLevel: v })}
          options={tierOptions}
        />
      ),
    },
    {
      title: "客户端展示文案",
      dataIndex: "label",
      width: 180,
      render: (val: string, row) => (
        <Input
          size="small"
          maxLength={48}
          placeholder="留空自动生成"
          value={val}
          onChange={(e) => updateRewardRow(row.day, { label: e.target.value })}
        />
      ),
    },
  ];

  return (
    <>
      <SystemConfigPanel section="checkin-rules" title="每日签到规则">
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3.5 py-2 text-xs pisa-text-secondary">
          <span>签到功能的开启与关闭已统一在「权限配置」中管理。</span>
          <Button size="small" type="link" className="!px-0" onClick={() => navigate("/permissions?tab=defaults")}>
            前往权限配置
          </Button>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <label className="text-sm pisa-text-primary" htmlFor="checkin-device-limit">同设备每日签到账号数</label>
            <p className="m-0 text-xs pisa-text-secondary">填 0 表示不限。</p>
          </div>
          <InputNumber
            id="checkin-device-limit"
            min={0}
            max={100}
            style={{ width: 174 }}
            value={config.maxAccountsPerDevicePerDay}
            onChange={(value) => onChange((previous) => ({
              ...previous, maxAccountsPerDevicePerDay: Math.max(0, Math.trunc(value ?? 0)),
            }))}
            addonAfter="个账号/天"
          />
        </div>
        <div>
          <label htmlFor="checkin-rules-note" className="mb-1 block text-sm pisa-text-primary">H5 签到页规则说明</label>
          <Input.TextArea
            id="checkin-rules-note"
            rows={3}
            maxLength={1000}
            showCount
            value={config.rulesNote}
            onChange={(event) => onChange((previous) => ({ ...previous, rulesNote: event.target.value }))}
          />
        </div>
      </SystemConfigPanel>
      <SystemConfigPanel section="checkin-rewards" title="七天连签奖励">
        <p className="m-0 text-xs pisa-text-secondary">北京时间每日零点刷新。满七天后进入新一轮，断签后从第 1 天开始。</p>
        <Table rowKey="day" size="small" bordered pagination={false} columns={columns} dataSource={config.rewards} scroll={{ x: 820 }} />
      </SystemConfigPanel>
    </>
  );
}
