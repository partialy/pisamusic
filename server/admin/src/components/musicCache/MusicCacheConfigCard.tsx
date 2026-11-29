import { Button, Card, InputNumber, Space, Typography } from "antd";
import { SaveOutlined } from "@ant-design/icons";
import { adminCardClasses } from "../../constants/theme";
import {
  musicSourceIds, musicSourceNames, type MusicLinkCachePolicy, type MusicSourceId,
} from "../../types/musicSources";

const DEFAULT_MINUTES = 10;
const DEFAULT_KG_REFRESH_DAYS = 7;
const cacheSourceIds: (MusicSourceId | "cloud")[] = ["cloud", ...musicSourceIds.filter(id => id !== "kg")];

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
          <InputNumber min={1} max={90} precision={0} className="ml-2" value={current.kgRefreshDays}
            onChange={value => value !== null && onChange({ ...current, kgRefreshDays: value })} />
        </label>
      </Space>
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
