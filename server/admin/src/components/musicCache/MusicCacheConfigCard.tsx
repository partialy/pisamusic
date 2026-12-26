import { Button, Input, InputNumber, Space, Switch, Typography } from "antd";
import { SaveOutlined } from "@ant-design/icons";
import {
  musicSourceIds,
  musicSourceNames,
  type MusicLinkCachePolicy,
  type MusicSourceId,
} from "../../types/musicSources";

const DEFAULT_MINUTES = 10;
const MAX_MINUTES = 30 * 24 * 60;
const DEFAULT_PERSISTENT_MINUTES = 12 * 60;
const persistentSourceIds: readonly MusicSourceId[] = ["soda", "migu", "fivesing", "kg"];
const cacheSourceIds: (MusicSourceId | "cloud")[] = [
  "cloud",
  ...musicSourceIds.filter((id) => id !== "kg" && id !== "cloud"),
];

function sourceLabel(id: MusicSourceId | "cloud") {
  return id === "cloud" ? "网盘" : musicSourceNames[id];
}

type MusicCacheConfigCardProps = {
  policy?: MusicLinkCachePolicy;
  nodeRole?: "standalone" | "master" | "worker";
  saving: boolean;
  dirty: boolean;
  onChange: (policy: MusicLinkCachePolicy) => void;
  onSave: () => void;
};

/**
 * 取链缓存策略配置，从音源配置页抽离。
 * 酷狗各缓存层统一使用分钟时长，其他音源可独立覆盖默认值。
 */
export default function MusicCacheConfigCard({
  policy,
  nodeRole,
  saving,
  dirty,
  onChange,
  onSave,
}: MusicCacheConfigCardProps) {
  const isWorker = nodeRole === "worker";
  const current: MusicLinkCachePolicy = policy ?? {
    defaultMinutes: DEFAULT_MINUTES,
    kgRefreshMinutes: DEFAULT_PERSISTENT_MINUTES,
    sourceMinutes: {},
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
              max={MAX_MINUTES}
              aria-label="默认缓存有效期（分钟）"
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
              酷狗缓存有效期（分钟）
            </div>
            <InputNumber
              min={1}
              max={MAX_MINUTES}
              aria-label="酷狗缓存有效期（分钟）"
              precision={0}
              addonAfter="分钟"
              style={{ width: "100%" }}
              value={current.kgRefreshMinutes}
              onChange={(value) =>
                value !== null &&
                onChange({ ...current, kgRefreshMinutes: value })
              }
            />
          </div>

          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">
              酷狗匿名请求 DFID
            </div>
            <Input
              maxLength={64}
              value={current.kgDfid}
              placeholder="仅匿名请求，托管账号独立注册"
              className="pisa-mono"
              allowClear
              onChange={(event) =>
                onChange({ ...current, kgDfid: event.target.value })
              }
            />
          </div>
        </div>

        <div className="grid grid-cols-1 gap-4 md:grid-cols-4">
          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">本地内存缓存</div>
            <Switch checked={current.memoryEnabled !== false} disabled={isWorker} onChange={memoryEnabled => onChange({ ...current, memoryEnabled })} />
          </div>
          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">最大条目数</div>
            <InputNumber min={1} max={100000} precision={0} addonAfter="条" style={{ width: "100%" }} value={current.memoryMaxEntries ?? 3000}
              disabled={isWorker || current.memoryEnabled === false} onChange={memoryMaxEntries => memoryMaxEntries !== null && onChange({ ...current, memoryMaxEntries })} />
          </div>
          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">估算容量上限</div>
            <InputNumber min={1} max={512} precision={0} addonAfter="MiB" style={{ width: "100%" }} value={current.memoryMaxSizeMB ?? 32}
              disabled={isWorker || current.memoryEnabled === false} onChange={memoryMaxSizeMB => memoryMaxSizeMB !== null && onChange({ ...current, memoryMaxSizeMB })} />
          </div>
          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">过期清理间隔</div>
            <InputNumber min={1} max={3600} precision={0} addonAfter="秒" style={{ width: "100%" }} value={current.memoryCleanupIntervalSeconds ?? 60}
              onChange={memoryCleanupIntervalSeconds => memoryCleanupIntervalSeconds !== null && onChange({ ...current, memoryCleanupIntervalSeconds })} />
          </div>
        </div>
        {isWorker ? (
          <Typography.Text type="secondary" className="block text-xs">
            从机节点仅执行纯回源，本地内存缓存由运行角色强制关闭。
          </Typography.Text>
        ) : nodeRole === "master" ? (
          <Typography.Text type="secondary" className="block text-xs">
            当前为主节点：本地内存缓存由主节点集中维护并优先读取，未命中才查 Redis/数据库或派发从机回源。
          </Typography.Text>
        ) : null}
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <div className="space-y-1.5">
            <div className="text-sm font-medium pisa-text-primary">Redis 业务键软上限</div>
            <InputNumber min={0} max={50000} precision={0} addonAfter="键" style={{ width: "100%" }} value={current.redisSoftMaxEntries ?? 0}
              onChange={redisSoftMaxEntries => redisSoftMaxEntries !== null && onChange({ ...current, redisSoftMaxEntries })} />
          </div>
          <Typography.Text type="secondary">0 表示不限制。达到软上限后暂缓写入新键，已有键可更新；不主动删除 Redis 键。多实例及采样期间可能短时超限。</Typography.Text>
        </div>
        <Typography.Text type="secondary" className="text-xs">本地内存优先读取，未命中依次查 Redis 与持久化层（多机模式下集中由主节点维护）；容量按条数和估算字节双重限制，缩容立即淘汰，按 LRU + TTL 清理。</Typography.Text>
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
                持久化缓存
              </div>
              <div className="text-xs pisa-text-tertiary mt-0.5">
                {persistentSourceIds.map(sourceLabel).join("、")}的取链缓存保存到数据库，服务重启后仍可使用有效记录。
              </div>
            </div>
          </div>
        </div>

        <div className="space-y-2.5">
          <Space wrap size={8}>
            <span className="text-sm font-medium pisa-text-primary">
              音源独立覆盖
            </span>
            <Typography.Text type="secondary" className="text-xs">
              汽水、咪咕和 5sing 留空使用 {DEFAULT_PERSISTENT_MINUTES} 分钟，其余留空继承默认 {current.defaultMinutes} 分钟。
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
                  max={MAX_MINUTES}
                  aria-label={`${sourceLabel(id)}缓存有效期（分钟）`}
                  precision={0}
                  style={{ width: 96 }}
                  placeholder={String(persistentSourceIds.includes(id) ? DEFAULT_PERSISTENT_MINUTES : current.defaultMinutes)}
                  value={current.sourceMinutes[id] ?? null}
                  onChange={(value) => updateSourceMinutes(id, value)}
                />
              </div>
            ))}
          </div>
        </div>

        <Typography.Text type="secondary" className="block text-xs">
          各项有效期最多填写 {MAX_MINUTES} 分钟（30 天）。上游更早过期时以其为准，回填沿用原有效期。
        </Typography.Text>
      </div>
    </section>
  );
}
