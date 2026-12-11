import { Alert, Button, InputNumber, Radio, Skeleton, Space, Switch, Tag } from "antd";
import { ArrowDownOutlined, ArrowUpOutlined, ReloadOutlined, SaveOutlined, DeleteOutlined, PlusOutlined } from "@ant-design/icons";
import type { DownloadSource, DownloadSourcePolicy, DownloadSourceRule } from "../../api/downloadSourcePolicy";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";

const SOURCES: DownloadSource[] = ["wy", "kw", "qq", "kg"];
export const DOWNLOAD_SOURCE_COLORS: Record<DownloadSource, string> = { kg: "blue", wy: "red", kw: "gold", qq: "green" };

export default function DownloadSourceFallbackSection({ editor }: { editor: DownloadPolicyEditor<DownloadSourcePolicy> }) {
  const { draft, error, loading, saving, dirty, change, save, reload } = editor;
  const rule = draft?.rules.kg;
  const disabled = !!loading || !!saving;
  function update(patch: Partial<DownloadSourceRule>) {
    if (draft && rule) change({ ...draft, rules: { kg: { ...rule, ...patch } } });
  }
  function move(from: number, to: number) {
    if (!rule || to < 0 || to >= rule.sources.length - 1) return;
    const next = [...rule.sources];
    [next[from], next[to]] = [next[to]!, next[from]!];
    update({ sources: next });
  }
  const fields = [
    ["minMatchScore", "最低匹配分数", .7, 1, .01],
    ["maxDurationDiffSec", "最大时长偏差（秒）", 0, 15, 1],
    ["searchLimit", "单源搜索数量", 1, 20, 1],
    ["matchCacheTtlSec", "匹配缓存（秒）", 60, 604800, 1],
    ["negativeCacheTtlSec", "未匹配缓存（秒）", 0, 3600, 1],
  ] as const;
  return <section className="pisa-panel">
    <div className="pisa-panel-head"><h3 className="pisa-panel-title">下载换源策略</h3>
      <Space wrap><Button icon={<ReloadOutlined />} disabled={disabled} onClick={() => void reload()}>刷新</Button>
      <Button type="primary" icon={<SaveOutlined />} disabled={!draft || !dirty || disabled || !!(rule?.enabled && rule.sources.length < 2)} loading={saving} onClick={() => draft && void save(draft)}>保存</Button></Space>
    </div>
    <div className="pisa-panel-body">
      {error && <Alert type="error" showIcon message={error} />}
      {!rule ? <Skeleton active loading={loading || !error} /> : <Space direction="vertical" size="middle" style={{ width:"100%" }}>
        <Alert type="info" showIcon message={<span>仅作用于 <Tag color="blue">KG</Tag> 普通在线歌曲下载。音质优先，同档按音源顺序尝试；不影响播放策略。</span>} />
        <Space><Switch checked={rule.enabled} disabled={disabled} onChange={enabled => update({enabled})}/>启用下载换源</Space>
        <Radio.Group value={rule.mode} disabled={disabled} onChange={e => update({ mode:e.target.value })}>
          <Radio value="prefer">优先换源</Radio><Radio value="failure">原源失败后换源</Radio>
        </Radio.Group>
        <Space><Switch checked={rule.allowQualityDowngrade} disabled={disabled} onChange={allowQualityDowngrade => update({allowQualityDowngrade})}/>允许逐档降级</Space>
        <div>音源优先级（同档）</div>
        {rule.sources.map((source, index) => <Space key={source} wrap>
          <span>{index+1}.</span><Tag color={DOWNLOAD_SOURCE_COLORS[source]}>{source.toUpperCase()}</Tag>
          {source === "kg" ? <span>原源兜底</span> : <>
            <Button size="small" aria-label="上移" icon={<ArrowUpOutlined/>} disabled={disabled || index===0} onClick={() => move(index,index-1)}/>
            <Button size="small" aria-label="下移" icon={<ArrowDownOutlined/>} disabled={disabled || index>=rule.sources.length-2} onClick={() => move(index,index+1)}/>
            <Button size="small" aria-label="移除" icon={<DeleteOutlined/>} disabled={disabled} onClick={() => update({sources:rule.sources.filter(s => s!==source)})}/>
          </>}
        </Space>)}
        <Space wrap>{SOURCES.filter(s => !rule.sources.includes(s) && s!=="kg").map(source =>
          <Button key={source} icon={<PlusOutlined/>} disabled={disabled} onClick={() => update({sources:[...rule.sources.filter(s => s!=="kg"), source, "kg"]})}><Tag color={DOWNLOAD_SOURCE_COLORS[source]}>{source.toUpperCase()}</Tag></Button>)}</Space>
        {fields.map(([key,label,min,max,step]) => <Space key={key} wrap><span>{label}</span>
          <InputNumber aria-label={label} min={min} max={max} step={step} value={rule[key]} disabled={disabled} onChange={value => { if(value!==null) update({[key]:value}); }}/></Space>)}
      </Space>}
    </div>
  </section>;
}
