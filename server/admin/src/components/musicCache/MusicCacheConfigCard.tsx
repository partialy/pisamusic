import { Button, Card, Input, InputNumber, Select, Space, Switch, Typography } from "antd";
import { SaveOutlined } from "@ant-design/icons";
import { adminCardClasses } from "../../constants/theme";
import {
  musicSourceIds, musicSourceNames, type MusicLinkCachePolicy, type MusicSourceId,
} from "../../types/musicSources";

const DEFAULT_MINUTES = 10;
const DEFAULT_KG_REFRESH_DAYS = 7;
const cacheSourceIds: (MusicSourceId | "cloud")[] = ["cloud", ...musicSourceIds.filter(id => id !== "kg" && id !== "cloud")];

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
 * 音源覆盖留空即继承默认分钟，酷狗持久化刷新按天独立设置。
 */
export default function MusicCacheConfigCard({ policy, saving, dirty, onChange, onSave }: MusicCacheConfigCardProps) {
  const current: MusicLinkCachePolicy = policy ?? {
    defaultMinutes: DEFAULT_MINUTES, kgRefreshDays: DEFAULT_KG_REFRESH_DAYS, sourceMinutes: {},
    kgPersistence: true, kgDfid: "", mediaHosts: [],
  };
  const updateSourceMinutes = (id: MusicSourceId | "cloud", minutes: number | null) => {
    const sourceMinutes = { ...current.sourceMinutes };
    if (minutes === null) delete sourceMinutes[id];
    else sourceMinutes[id] = minutes;
    onChange({ ...current, sourceMinutes });
  };

  return <Card
    className={adminCardClasses}
    title="缓存配置"
    extra={<Button type="primary" icon={<SaveOutlined />} loading={saving} disabled={!dirty}
      onClick={onSave}>保存缓存配置</Button>}
  >
    <Space direction="vertical" size="middle" className="w-full">
      <Space wrap size="large">
        <label className="block">默认缓存（分钟）
          <InputNumber min={1} max={1440} precision={0} className="ml-2" value={current.defaultMinutes}
            onChange={value => value !== null && onChange({ ...current, defaultMinutes: value })} />
        </label>
        <label className="block">酷狗持久化刷新（天）
          <InputNumber min={1} max={90} precision={0} disabled={!current.kgPersistence} className="ml-2" value={current.kgRefreshDays}
            onChange={value => value !== null && onChange({ ...current, kgRefreshDays: value })} />
        </label>
      </Space>
      <Space wrap size="large">
        <label>酷狗持久化缓存 <Switch className="ml-2" checked={current.kgPersistence} onChange={kgPersistence => onChange({ ...current, kgPersistence })} /></label>
        <Typography.Text type="secondary">关闭后仅使用热点缓存，不删除数据库记录。</Typography.Text>
      </Space>
      <label className="block">酷狗 DFID
        <Input className="mt-2" maxLength={64} value={current.kgDfid} placeholder="留空时自动注册" allowClear
          onChange={event => onChange({ ...current, kgDfid: event.target.value })} />
      </label>
      <label className="block">额外可信媒体主机
        <Select mode="tags" className="mt-2 w-full" value={current.mediaHosts} tokenSeparators={[","]}
          placeholder="输入主机名后按回车" onChange={(mediaHosts: string[]) => onChange({ ...current, mediaHosts })} />
        <Typography.Text type="secondary">内置白名单始终有效，仅填写精确主机名。</Typography.Text>
      </label>
      <div>
        <Typography.Text strong>音源覆盖</Typography.Text>
        <Typography.Text type="secondary" className="ml-2">留空继承默认 {current.defaultMinutes} 分钟；酷狗走持久化刷新，不单独配置。</Typography.Text>
        <div className="mt-3 grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {cacheSourceIds.map(id => <label key={id} className="flex items-center justify-between gap-2">
            <span className="truncate">{sourceLabel(id)}</span>
            <InputNumber min={1} max={1440} precision={0} className="w-28" placeholder={String(current.defaultMinutes)}
              value={current.sourceMinutes[id] ?? null} onChange={value => updateSourceMinutes(id, value)} />
          </label>)}
        </div>
      </div>
      <Typography.Text type="secondary">
        缓存键由音源、取链地址与请求体计算，命中前会先探测直链可用性；未命中的取链会写入新缓存。
      </Typography.Text>
    </Space>
  </Card>;
}
