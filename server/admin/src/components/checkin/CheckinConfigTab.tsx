import { useCallback, useEffect, useState } from "react";
import {
  Button,
  Card,
  Form,
  Input,
  InputNumber,
  Select,
  Space,
  Switch,
  Table,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import { ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import {
  fetchAdminCheckinConfig,
  saveAdminCheckinConfig,
  type CheckinConfig,
  type CheckinDayRewardConfig,
  type CheckinRewardType,
} from "../../api/checkin";
import { fetchTierPolicies } from "../../api/songDownloads";
import type { VipTierConfig } from "../../types/songDownloads";
import { adminCardClasses } from "../../constants/theme";

const { Text } = Typography;

export default function CheckinConfigTab() {
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [config, setConfig] = useState<CheckinConfig | null>(null);
  const [vipTiers, setVipTiers] = useState<VipTierConfig[]>([]);

  const loadConfig = useCallback(async () => {
    setLoading(true);
    try {
      const [cfg, policies] = await Promise.all([
        fetchAdminCheckinConfig(),
        fetchTierPolicies().catch(() => ({ vipTiers: [] as VipTierConfig[] })),
      ]);
      setConfig(cfg);
      setVipTiers(policies.vipTiers ?? []);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "读取签到规则失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadConfig();
  }, [loadConfig]);

  const updateRewardRow = (day: number, patch: Partial<CheckinDayRewardConfig>) => {
    setConfig((prev) => {
      if (!prev) return prev;
      return {
        ...prev,
        rewards: prev.rewards.map((item) => (item.day === day ? { ...item, ...patch } : item)),
      };
    });
  };

  const handleSave = async () => {
    if (!config) return;
    setSaving(true);
    try {
      const saved = await saveAdminCheckinConfig(config);
      setConfig(saved);
      message.success("签到规则与 7 天奖励配置已保存");
    } catch (err) {
      message.error(err instanceof Error ? err.message : "保存签到配置失败");
    } finally {
      setSaving(false);
    }
  };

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
            { label: "次数 + VIP", value: "both" },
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
    <Card bordered={false} className={adminCardClasses} loading={loading && !config}>
      {config ? (
        <div className="space-y-5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <Text strong className="text-base">
                每日签到规则与 7 天阶梯奖励
              </Text>
              <div className="text-xs text-slate-400">
                按北京时间（UTC+8）00:00 刷新；满 7 天后次日自动进入新一轮循环，断签则从第 1 天重新开始。
              </div>
            </div>
            <Space>
              <Button icon={<ReloadOutlined />} onClick={() => void loadConfig()}>
                刷新
              </Button>
              <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={() => void handleSave()}>
                保存配置
              </Button>
            </Space>
          </div>

          <Form layout="vertical" size="middle">
            <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
              <Form.Item label="启用每日签到功能">
                <Switch
                  checked={config.enabled}
                  onChange={(checked) => setConfig((prev) => (prev ? { ...prev, enabled: checked } : prev))}
                />
              </Form.Item>

              <Form.Item label="同设备每日最多允许签到账号数（防刷，0 表示不限）">
                <InputNumber
                  min={0}
                  max={100}
                  style={{ width: 200 }}
                  value={config.maxAccountsPerDevicePerDay}
                  onChange={(v) =>
                    setConfig((prev) =>
                      prev ? { ...prev, maxAccountsPerDevicePerDay: Math.max(0, Math.trunc(v ?? 0)) } : prev,
                    )
                  }
                  addonAfter="个账号/天"
                />
              </Form.Item>
            </div>

            <Form.Item label="H5 签到页规则说明">
              <Input.TextArea
                rows={2}
                maxLength={1000}
                showCount
                value={config.rulesNote}
                onChange={(e) => setConfig((prev) => (prev ? { ...prev, rulesNote: e.target.value } : prev))}
              />
            </Form.Item>
          </Form>

          <div>
            <div className="mb-2 text-sm font-medium">第 1 ~ 7 天连签阶梯奖励</div>
            <Table
              rowKey="day"
              size="small"
              bordered
              pagination={false}
              columns={columns}
              dataSource={config.rewards}
              scroll={{ x: 820 }}
            />
          </div>
        </div>
      ) : null}
    </Card>
  );
}
