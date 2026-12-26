import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Descriptions, Modal, Progress, Space, Tag, Typography, message } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { clearMusicCacheLayer, requestMusicCacheRuntime } from "../../api/musicCache";
import type { MusicCacheRuntime } from "../../types/musicCache";

const mib = (bytes: number | null | undefined) => bytes == null ? "—" : (bytes / 1048576).toFixed(2) + " MiB";
const ratio = (value: number, limit: number) => Math.min(100, Math.round(value / Math.max(1, limit) * 100));
type Layer = "expired" | "memory" | "redis";
const labels: Record<Layer, string> = { expired: "清理已过期", memory: "清空本地内存", redis: "清理 Redis 业务键" };

const roleLabels: Record<NonNullable<MusicCacheRuntime["memory"]["role"]>, string> = {
  standalone: "单机",
  master: "主节点",
  worker: "从机",
};

function memoryStatusTag(memory: MusicCacheRuntime["memory"]) {
  if (memory.enabled) return <Tag color="success">已启用</Tag>;
  if (memory.disabledReason === "worker_role") return <Tag>已关闭（从机不启用）</Tag>;
  if (memory.disabledReason === "policy_disabled") return <Tag>已关闭（后台已关闭）</Tag>;
  return <Tag>已关闭</Tag>;
}

export default function MusicCacheRuntimeCard({
  reloadToken,
  onMutated,
  onRuntimeLoaded,
}: {
  reloadToken: number;
  onMutated: () => void;
  onRuntimeLoaded?: (runtime: MusicCacheRuntime) => void;
}) {
  const [data, setData] = useState<MusicCacheRuntime>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const [mutating, setMutating] = useState(false);
  const refresh = useCallback(() => setAttempt(n => n + 1), []);
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true); setError("");
    requestMusicCacheRuntime(controller.signal).then(result => {
      if (!controller.signal.aborted) {
        setData(result);
        onRuntimeLoaded?.(result);
      }
    })
      .catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : "读取缓存运行状态失败"); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [reloadToken, attempt]);
  function clear(layer: Layer) {
    Modal.confirm({
      title: labels[layer], okText: "确认", cancelText: "取消", okButtonProps: { danger: layer !== "expired" },
      content: layer === "redis" ? "只删除取链业务键并同步清空当前主节点本地内存缓存，不影响数据库持久层或其他业务，缓存将在后续请求时自动回填。" : "仅影响当前 Server 实例，保留 Redis 与数据库持久层。",
      onOk: async () => {
        setMutating(true);
        try {
          const result = await clearMusicCacheLayer(layer);
          if (result.truncated) void message.warning("本次清理未覆盖全部业务键，可再次执行");
          else void message.success("已清理 " + result.removed + " 条");
          refresh(); onMutated();
        } catch (reason) { void message.error(reason instanceof Error ? reason.message : "清理失败"); }
        finally { setMutating(false); }
      },
    });
  }
  const memory = data?.memory, redis = data?.redis, counters = memory?.counters;
  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <h2 className="pisa-panel-title">缓存运行状态</h2>
        <Space wrap>
          <Button icon={<ReloadOutlined />} loading={loading} onClick={refresh}>刷新</Button>
          <Button disabled={!memory} loading={mutating} onClick={() => clear("expired")}>{labels.expired}</Button>
          <Button danger disabled={!memory} loading={mutating} onClick={() => clear("memory")}>{labels.memory}</Button>
          <Button danger disabled={!redis?.ready} loading={mutating} onClick={() => clear("redis")}>{labels.redis}</Button>
        </Space>
      </div>
      <div className="pisa-panel-body space-y-4">
        {error && <Alert showIcon type="error" message={error} />}
        {memory && redis && counters ? <>
          <div className="pisa-panel-grid-2">
            <div className="space-y-2">
              <Space wrap>
                <Typography.Text strong>本地内存缓存</Typography.Text>
                <Tag>PID {memory.instance}</Tag>
                {memory.role ? <Tag color={memory.role === "master" ? "blue" : "default"}>{roleLabels[memory.role]}</Tag> : null}
                {memoryStatusTag(memory)}
              </Space>
              <Typography.Text>{memory.size} / {memory.capacity} 条（有效 {memory.valid} · 过期 {memory.expired}）</Typography.Text>
              <Progress percent={ratio(memory.size, memory.capacity)} />
              <Typography.Text>估算容量 {mib(memory.estimatedBytes)} / {mib(memory.maxEstimatedBytes)}</Typography.Text>
              <Progress percent={ratio(memory.estimatedBytes, memory.maxEstimatedBytes)} />
              <Typography.Text type="secondary">清理间隔 {memory.cleanupSeconds} 秒 · 累计过期清理 {counters.expired} · 容量淘汰 {counters.evicted}</Typography.Text>
            </div>
            <div className="space-y-2">
              <Space><Typography.Text strong>Redis 共享缓存</Typography.Text><Tag color={redis.ready ? "success" : "default"}>{redis.ready ? "已连接" : redis.configured ? "连接不可用" : "未配置"}</Tag></Space>
              <Descriptions size="small" column={1} items={[
                { key: "keys", label: "业务键", children: redis.ready ? redis.keys + (redis.truncated ? "+" : "") : "—" },
                { key: "soft", label: "业务键软上限", children: (redis.softMaxEntries || "不限制") + " · 准入计数 " + (redis.observedEntries ?? "—") + " · 暂缓写入 " + counters.redisAdmissionSkipped },
                { key: "bytes", label: "业务估算占用", children: redis.ready ? mib(redis.estimatedBytes) + (redis.truncated ? "（部分扫描）" : "") + " · 样本 " + redis.sampledKeys : "—" },
                { key: "used", label: "实例已用 / 上限", children: mib(redis.usedMemory) + " / " + (redis.maxMemory === 0 ? "未限制" : mib(redis.maxMemory)) },
                { key: "policy", label: "实例淘汰策略", children: redis.policy ?? "—" },
                { key: "latency", label: "最近命令耗时", children: counters.redisLastLatencyMs == null ? "—" : counters.redisLastLatencyMs + " ms" },
                { key: "errors", label: "错误 / 超时 / 写入失败", children: counters.redisErrors + " / " + counters.redisTimeouts + " / " + counters.redisWriteFailures },
              ]} />
              {redis.ready && redis.maxMemory != null && redis.maxMemory > 0 && redis.usedMemory != null && <Progress percent={ratio(redis.usedMemory, redis.maxMemory)} />}
              <Typography.Text type="secondary">共享层统计每 60 秒采样；实例内存包含其他业务，容量与淘汰策略仅供查看。</Typography.Text>
            </div>
          </div>
          <Descriptions title="Server 进程内存（当前实例）" size="small" column={{ xs: 1, sm: 2, lg: 4 }} items={[
            { key: "rss", label: "RSS", children: mib(memory.process.rss) },
            { key: "heapUsed", label: "堆已用", children: mib(memory.process.heapUsed) },
            { key: "heapTotal", label: "堆分配", children: mib(memory.process.heapTotal) },
            { key: "external", label: "外部内存", children: mib(memory.process.external) },
          ]} />
          <Descriptions title="分层命中 / 回源（本进程累计）" size="small" column={{ xs: 1, sm: 2, lg: 4 }} items={[
            { key: "memory", label: "本地命中", children: counters.memoryHits },
            { key: "redis", label: "Redis 命中", children: counters.redisHits },
            { key: "db", label: "数据库命中", children: counters.dbHits },
            { key: "origin", label: "回源尝试", children: counters.origin },
          ]} />
          <Typography.Text type="secondary">本地容量为序列化数据及固定开销估算，并非真实 V8 堆占用；分层计数按实际共享取链任务记录，重启归零。</Typography.Text>
        </> : <Typography.Text type="secondary">{loading ? "加载中…" : "暂无运行数据"}</Typography.Text>}
      </div>
    </section>
  );
}
