import { Button, Input, InputNumber, Space, Switch, Typography } from "antd";
import { SaveOutlined } from "@ant-design/icons";
import {
  musicSourceIds,
  musicSourceNames,
  type MusicLinkCachePolicy,
  type MusicSourceId,
} from "../../types/musicSources";

const DEFAULT_MINUTES = 10;
const DEFAULT_KG_REFRESH_DAYS = 7;
const cacheSourceIds: (MusicSourceId | "cloud")[] = [
  "cloud",
  ...musicSourceIds.filter((id) => id !== "kg" && id !== "cloud"),
];

function sourceLabel(id: MusicSourceId | "cloud") {
  return id === "cloud" ? "网盘" : musicSourceNames[id];
}

type MusicCacheConfigCardProps = {
  policy?: MusicLinkCachePolicy;
  saving: boolean;
  dirty: boolean;
  onChange: (policy: MusicLinkCachePolicy) => void;
  onSave: () => void;
};

/**
 * 取链缓存策略配置，从音源配置页抽离。
 * 音源覆盖留空即继承默认分钟，酷狗各缓存层刷新按天独立设置。
 */
export default function MusicCacheConfigCard({
  policy,
  saving,
  dirty,
  onChange,
  onSave,
}: MusicCacheConfigCardProps) {
  const current: MusicLinkCachePolicy = policy ?? {
    defaultMinutes: DEFAULT_MINUTES,
    kgRefreshDays: DEFAULT_KG_REFRESH_DAYS,
    sourceMinutes: {},
    kgPersistence: true,
    probeEnabled: true,
    kgDfid: "",
  };

  const updateSourceMinutes = (
    id: MusicSourceId | "cloud",
    minutes: number | null,
  ) => {
    const sourceMinutes = { ...current.sourceMinutes };
    if (minutes === null) delete sourceMinutes[id];
    else sourceMinutes[id] = minutes;
    onChange({ ...current, sourceMinutes });
  };

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">缓存策略配置</h2>
        </div>
        <Button
          type="primary"
          icon={<SaveOutlined />}
          loading={saving}
          disabled={!dirty}
          onClick={onSave}
        >
          保存缓存配置
        </Button>
      </div>

      <div className="pisa-panel-body space-y-4">
        <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">
              默认缓存有效期（分钟）
            </div>
            <InputNumber
              min={1}
              max={1440}
              precision={0}
              addonAfter="分钟"
              style={{ width: "100%" }}
              value={current.defaultMinutes}
              onChange={(value) =>
                value !== null &&
                onChange({ ...current, defaultMinutes: value })
              }
            />
          </div>

          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">
              酷狗缓存有效期（天）
            </div>
            <InputNumber
              min={1}
              max={90}
              precision={0}
              addonAfter="天"
              style={{ width: "100%" }}
              value={current.kgRefreshDays}
              onChange={(value) =>
                value !== null &&
                onChange({ ...current, kgRefreshDays: value })
              }
            />
          </div>

          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">
              酷狗 DFID
            </div>
            <Input
              maxLength={64}
              value={current.kgDfid}
              placeholder="留空时自动注册"
              className="pisa-mono"
              allowClear
              onChange={(event) =>
                onChange({ ...current, kgDfid: event.target.value })
              }
            />
          </div>
        </div>

        <div className="pisa-panel-grid-2">
          <div
            className="flex items-start justify-between gap-3 rounded-lg p-3"
            style={{
              border: "1px solid var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            <div className="min-w-0">
              <div className="text-sm font-medium pisa-text-primary">
                取链探测
              </div>
              <div className="text-xs pisa-text-tertiary mt-0.5">
                关闭后跳过媒体可达性探测，失效链接可能直接发给客户端；独立健康检测不受影响。
              </div>
            </div>
            <Switch
              checked={current.probeEnabled !== false}
              onChange={(probeEnabled) =>
                onChange({ ...current, probeEnabled })
              }
            />
          </div>

          <div
            className="flex items-start justify-between gap-3 rounded-lg p-3"
            style={{
              border: "1px solid var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            <div className="min-w-0">
              <div className="text-sm font-medium pisa-text-primary">
                酷狗持久化缓存
              </div>
              <div className="text-xs pisa-text-tertiary mt-0.5">
                关闭后仅使用内存和 Redis，仍按配置天数缓存，不删除数据库记录。
              </div>
            </div>
            <Switch
              checked={current.kgPersistence}
              onChange={(kgPersistence) =>
                onChange({ ...current, kgPersistence })
              }
            />
          </div>
        </div>

        <div className="space-y-2.5">
          <Space wrap size={8}>
            <span className="text-sm font-medium pisa-text-primary">
              音源独立覆盖
            </span>
            <Typography.Text type="secondary" className="text-xs">
              留空继承默认 {current.defaultMinutes} 分钟；酷狗所有缓存层统一按上方天数设置
            </Typography.Text>
          </Space>

          <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-4">
            {cacheSourceIds.map((id) => (
              <div
                key={id}
                className="flex items-center justify-between gap-2 rounded-md px-3 py-2"
                style={{
                  border: "1px solid var(--pisa-page-line)",
                  background: "var(--pisa-page-subtle)",
                }}
              >
                <span className="truncate text-xs font-medium pisa-text-primary">
                  {sourceLabel(id)}
                </span>
                <InputNumber
                  size="small"
                  min={1}
                  max={1440}
                  precision={0}
                  style={{ width: 96 }}
                  placeholder={String(current.defaultMinutes)}
                  value={current.sourceMinutes[id] ?? null}
                  onChange={(value) => updateSourceMinutes(id, value)}
                />
              </div>
            ))}
          </div>
        </div>

        <Typography.Text type="secondary" className="block text-xs">
          缓存键由音源、取链地址与请求体计算，命中前会先探测直链可用性；上游更早过期时以其为准，回填不会延长原有效期。
        </Typography.Text>
      </div>
    </section>
  );
}
