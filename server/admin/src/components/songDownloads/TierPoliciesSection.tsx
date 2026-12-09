import {
  Alert,
  Button,
  Col,
  Divider,
  Input,
  InputNumber,
  Popconfirm,
  Row,
  Skeleton,
  Space,
  Switch,
  Tag,
} from "antd";
import { DeleteOutlined, PlusOutlined, SaveOutlined } from "@ant-design/icons";
import type { AdminTierPoliciesPayload, QuotaLimits, VipTierConfig } from "../../types/songDownloads";

type Props = {
  policies: AdminTierPoliciesPayload;
  loading?: boolean;
  saving: boolean;
  dirty: boolean;
  onChange: (next: AdminTierPoliciesPayload) => void;
  onSave: () => void;
};

function QuotaLimitsRow({
  limits,
  onChange,
}: {
  limits: QuotaLimits;
  onChange: (next: QuotaLimits) => void;
}) {
  const fields: Array<{ key: keyof QuotaLimits; label: string; hint: string }> = [
    { key: "daily", label: "每日上限", hint: "北京时间 0 点刷新" },
    { key: "weekly", label: "每周上限", hint: "北京时间周一 0 点刷新" },
    { key: "monthly", label: "每月上限", hint: "北京时间 1 号 0 点刷新" },
    { key: "total", label: "总次数上限", hint: "累计总限额，不重置" },
  ];

  return (
    <Row gutter={[12, 12]}>
      {fields.map(({ key, label, hint }) => {
        const val = limits[key];
        const unlimited = val === null;
        return (
          <Col xs={24} sm={12} lg={6} key={key}>
            <div
              className="rounded-lg p-3"
              style={{
                border: "1px solid var(--pisa-page-line)",
                background: "var(--pisa-page-subtle)",
              }}
            >
              <div className="flex items-center justify-between mb-1">
                <span className="font-medium text-sm pisa-text-primary">{label}</span>
                <Switch
                  size="small"
                  checked={!unlimited}
                  checkedChildren="限制"
                  unCheckedChildren="不限"
                  onChange={(checked) =>
                    onChange({
                      ...limits,
                      [key]: checked ? 10 : null,
                    })
                  }
                />
              </div>
              <div className="text-xs pisa-text-tertiary mb-2">{hint}</div>
              <InputNumber
                min={0}
                max={100000000}
                precision={0}
                disabled={unlimited}
                value={unlimited ? undefined : val}
                placeholder="不限制"
                className="w-full"
                addonAfter="次"
                onChange={(n) =>
                  onChange({
                    ...limits,
                    [key]: typeof n === "number" ? Math.max(0, Math.trunc(n)) : 0,
                  })
                }
              />
            </div>
          </Col>
        );
      })}
    </Row>
  );
}

export default function TierPoliciesSection({
  policies,
  loading = false,
  saving,
  dirty,
  onChange,
  onSave,
}: Props) {
  const nextLevel = policies.vipTiers.reduce((max, t) => Math.max(max, t.level), 0) + 1;

  const updateTier = (level: number, patch: Partial<VipTierConfig>) => {
    onChange({
      ...policies,
      vipTiers: policies.vipTiers.map((t) => (t.level === level ? { ...t, ...patch } : t)),
    });
  };

  const addTier = () => {
    onChange({
      ...policies,
      vipTiers: [
        ...policies.vipTiers,
        {
          level: nextLevel,
          name: `VIP ${nextLevel}档`,
          daily: null,
          weekly: null,
          monthly: null,
          total: null,
          batchLimit: 100,
        },
      ],
    });
  };

  const removeTier = (level: number) => {
    if (level === 1) return;
    onChange({
      ...policies,
      vipTiers: policies.vipTiers.filter((t) => t.level !== level),
    });
  };

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">四级下载配额与 VIP 等级策略</h2>
        </div>
        <Button
          type="primary"
          icon={<SaveOutlined />}
          loading={saving}
          disabled={loading || !dirty}
          onClick={onSave}
        >
          保存配额策略
        </Button>
      </div>

      <div className="pisa-panel-body">
        {loading ? (
          <Skeleton active paragraph={{ rows: 6 }} />
        ) : (
          <div className="space-y-5">
            <Alert
              type="info"
              showIcon
              message="优先级顺序：账号独立覆盖 > 有效 VIP 等级档 > 大众用户档 > 游客档；常规周期配额不足时自动消耗永久有效的「额外次数」（不占用日/周/月/总计）。"
            />

            <div className="space-y-2">
              <Space wrap>
                <Tag color="blue">全局下载限制</Tag>
                <span>单日下载上限：</span>
                <InputNumber min={1} max={1000000} precision={0}
                  value={policies.dailyHardLimit ?? 100} addonAfter="首/日"
                  onChange={(v) => {
                    if (typeof v === "number") onChange({ ...policies, dailyHardLimit: Math.max(1, Math.min(1000000, Math.trunc(v))) });
                  }} />
              </Space>
              <div className="text-xs pisa-text-secondary">单账号跨设备与单设备跨账号分别累计，包含常规和永久额外次数；所有 VIP 和游客均受设备硬上限限制，每日北京时间 0 点刷新，不影响播放。</div>
            </div>
            <Divider className="!my-2" />

            <div className="space-y-2.5">
              <Space wrap><Tag color="orange">设备周期配额（跨账号共享）</Tag>
                <Switch checked={policies.device!=null} checkedChildren="独立配置" unCheckedChildren="跟随账号档位" onChange={enabled=>onChange({...policies,device:enabled?{...policies.standard}:null})}/>
                <span className="text-xs pisa-text-secondary">常规次数与账号配额同时扣减；永久额外次数不占设备周期配额，但仍受单日最大下载量限制。</span>
              </Space>
              {policies.device!=null ? <QuotaLimitsRow limits={policies.device} onChange={device=>onChange({...policies,device})}/> : <div className="text-xs pisa-text-secondary">跟随当前游客、普通、有效 VIP 或账号独立配额档位；切换账号只变上限，不清空设备累计使用量。</div>}
            </div>
            <Divider className="!my-2" />
            {/* 1. 游客档 */}
            <div className="space-y-2.5">
              <div className="flex items-center justify-between flex-wrap gap-2">
                <Space wrap>
                  <Tag color="purple" style={{ marginInlineEnd: 0 }}>
                    游客档（未登录设备）
                  </Tag>
                  <span className="text-xs pisa-text-secondary">
                    未登录禁止批量下载，仅支持单曲下载；配额耗尽后弹窗引导登录
                  </span>
                </Space>
                <Button
                  size="small"
                  onClick={() =>
                    onChange({
                      ...policies,
                      guest: { daily: 2, weekly: 10, monthly: 30, total: 30 },
                    })
                  }
                >
                  恢复推荐 (2/10/30/30)
                </Button>
              </div>
              <QuotaLimitsRow
                limits={policies.guest}
                onChange={(guest) => onChange({ ...policies, guest })}
              />
            </div>

            <Divider className="!my-2" />

            {/* 2. 大众用户档 + 新注册赠送 + 单次批量下载上限 */}
            <div className="space-y-2.5">
              <div className="flex items-center justify-between flex-wrap gap-2">
                <Space wrap>
                  <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                    大众用户档（已注册非 VIP）
                  </Tag>
                  <span className="text-xs pisa-text-secondary">新注册赠送额外次数：</span>
                  <InputNumber
                    min={0}
                    max={1000000}
                    precision={0}
                    value={policies.registerGiftExtraCount}
                    addonAfter="次"
                    style={{ width: 144 }}
                    onChange={(v) =>
                      onChange({
                        ...policies,
                        registerGiftExtraCount:
                          typeof v === "number" ? Math.max(0, Math.trunc(v)) : 0,
                      })
                    }
                  />
                  <span className="text-xs pisa-text-secondary">单次批量上限：</span>
                  <InputNumber
                    min={1}
                    max={5000}
                    precision={0}
                    value={policies.standardBatchLimit}
                    addonAfter="首"
                    style={{ width: 136 }}
                    onChange={(v) =>
                      onChange({
                        ...policies,
                        standardBatchLimit:
                          typeof v === "number" ? Math.max(1, Math.min(5000, Math.trunc(v))) : 1,
                      })
                    }
                  />
                </Space>
                <Button
                  size="small"
                  onClick={() =>
                    onChange({
                      ...policies,
                      standard: { daily: 10, weekly: 100, monthly: 1000, total: null },
                      standardBatchLimit: 10,
                    })
                  }
                >
                  恢复推荐 (10/100/1000/不限 · 批量10首)
                </Button>
              </div>
              <QuotaLimitsRow
                limits={policies.standard}
                onChange={(standard) => onChange({ ...policies, standard })}
              />
            </div>

            <Divider className="!my-2" />

            {/* 3. VIP 等级档位 (1..N) */}
            <div className="space-y-3">
              <div className="flex items-center justify-between flex-wrap gap-2">
                <Space wrap>
                  <Tag color="gold" style={{ marginInlineEnd: 0 }}>
                    VIP 等级档（隐性，前端不展示）
                  </Tag>
                  <span className="text-xs pisa-text-secondary">
                    可动态新增 1..N 档，已有 VIP 默认归属 Lv1（含单次批量下载上限，启动时下发客户端校验）
                  </span>
                </Space>
                <Button type="dashed" icon={<PlusOutlined />} onClick={addTier}>
                  新增 VIP 档位（Lv{nextLevel}）
                </Button>
              </div>

              <div className="space-y-3">
                {policies.vipTiers.map((tier) => (
                  <div
                    key={tier.level}
                    className="rounded-lg p-3.5 space-y-3"
                    style={{
                      border: "1px solid var(--pisa-page-line)",
                      background: "var(--pisa-page-surface)",
                    }}
                  >
                    <div className="flex items-center justify-between gap-2 flex-wrap">
                      <Space wrap>
                        <Tag color="gold" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
                          Lv{tier.level}
                        </Tag>
                        <Input
                          maxLength={32}
                          value={tier.name}
                          style={{ width: 180 }}
                          onChange={(e) => updateTier(tier.level, { name: e.target.value })}
                          placeholder={`VIP ${tier.level}档`}
                        />
                        <span className="text-xs pisa-text-secondary">单次批量下载上限：</span>
                        <InputNumber
                          min={1}
                          max={5000}
                          precision={0}
                          value={tier.batchLimit}
                          addonAfter="首"
                          style={{ width: 136 }}
                          onChange={(v) =>
                            updateTier(tier.level, {
                              batchLimit:
                                typeof v === "number"
                                  ? Math.max(1, Math.min(5000, Math.trunc(v)))
                                  : 1,
                            })
                          }
                        />
                      </Space>
                      {tier.level !== 1 ? (
                        <Popconfirm
                          title={`确认删除 Lv${tier.level} 档位？`}
                          description="已属于该等级的 VIP 用户将回落至 Lv1 限额"
                          okText="确认删除"
                          cancelText="取消"
                          okButtonProps={{ danger: true }}
                          onConfirm={() => removeTier(tier.level)}
                        >
                          <Button danger size="small" icon={<DeleteOutlined />}>
                            删除档位
                          </Button>
                        </Popconfirm>
                      ) : null}
                    </div>
                    <QuotaLimitsRow
                      limits={{
                        daily: tier.daily,
                        weekly: tier.weekly,
                        monthly: tier.monthly,
                        total: tier.total,
                      }}
                      onChange={(next) => updateTier(tier.level, next)}
                    />
                  </div>
                ))}
              </div>
            </div>
          </div>
        )}
      </div>
    </section>
  );
}
