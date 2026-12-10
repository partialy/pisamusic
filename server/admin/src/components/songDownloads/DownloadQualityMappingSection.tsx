import { Alert, Button, Input, Select, Skeleton, Space, Table, Tag } from "antd";
import { PlusOutlined, DeleteOutlined, ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import type { DownloadQualityMappingConfig, DownloadSource, MappingKeys } from "../../api/downloadSourcePolicy";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";
import { DOWNLOAD_SOURCE_COLORS } from "./DownloadSourceFallbackSection";

const SOURCES: DownloadSource[] = ["kg", "wy", "kw", "qq"];
const BAND_NAMES: Record<string,string> = { standard:"标准", higher:"较高", high:"高品质", lossless:"无损", hires:"Hi-Res", master:"母带" };

export default function DownloadQualityMappingSection({ editor }: { editor: DownloadPolicyEditor<DownloadQualityMappingConfig> }) {
  const { draft, error, loading, saving, dirty, change, save, reload } = editor;
  const disabled = !!loading || !!saving;
  const mapping = draft?.mapping;
  function setKeys(index: number, source: DownloadSource, keys: string[]) {
    if (!draft || !mapping) return;
    change({ ...draft, mapping: { ...mapping, bands: mapping.bands.map((b,i)=>i===index?{ ...b, keys:{...b.keys,[source]:keys} }:b) } });
  }
  function setSpecial(key: string, patch: { equivalents?: MappingKeys; downgradeTo?: string }) {
    if (!draft || !mapping) return;
    const value = { ...mapping.special[key]!, ...patch };
    change({...draft,mapping:{...mapping,special:{...mapping.special,[key]:value}}});
  }
  function addSpecial() {
    if (!draft || !mapping) return;
    const key = ["kg:viper_atmos","kg:viper_clear"].find(k => !Object.hasOwn(mapping.special,k));
    if (!key) return;
    change({...draft,mapping:{...mapping,special:{...mapping.special,[key]:{equivalents:{}}}}});
  }
  function keysEditor(source: DownloadSource, keys: string[], onChange: (keys:string[])=>void) {
    const catalog=draft?.catalog?.[source]??[];
    const options=catalog.map(t=>({value:t.key,label:t.label+" ("+t.key+")"}));
    for(const key of keys)if(!options.some(t=>t.value===key))options.push({value:key,label:key+"（未配置）"});
    return <Select mode="multiple" size="small" value={keys} disabled={disabled} style={{width:"100%"}} placeholder="无映射" aria-label={source.toUpperCase()+" 音质映射"}
      options={options} optionFilterProp="label" onChange={onChange} />;
  }
  return <section className="pisa-panel">
    <div className="pisa-panel-header"><h3 className="pisa-panel-title">下载音质映射</h3>
      <Space><Button icon={<ReloadOutlined/>} disabled={disabled} onClick={() => void reload()}>刷新</Button>
      <Button type="primary" icon={<SaveOutlined/>} loading={saving} disabled={!draft || !dirty || disabled} onClick={()=>draft && void save(draft)}>保存</Button></Space>
    </div>
    <div className="pisa-panel-body">
      {error && <Alert type="error" showIcon message={error}/>}
      {!mapping ? <Skeleton active loading={loading || !error}/> : <Space direction="vertical" size="middle" style={{width:"100%"}}>
        <Alert showIcon type="info" message="从低到高排列。下拉框选择已配置的音质，选择顺序表示同档候选优先级；空格表示跳过。未配置的历史映射仍保留，但不参与取链。" />
        <Table size="small" pagination={false} rowKey="id" dataSource={mapping.bands} scroll={{x:800}}
          columns={[
            { title:"统一档位", dataIndex:"id", width:100, render:(id:string)=>BAND_NAMES[id]??id },
            ...SOURCES.map(source=>({ title:<Tag color={DOWNLOAD_SOURCE_COLORS[source]}>{source.toUpperCase()}</Tag>, key:source,
              render:(_:unknown,row:DownloadQualityMappingConfig["mapping"]["bands"][number],index:number)=>keysEditor(source,row.keys[source]??[],keys=>setKeys(index,source,keys)) })),
          ]}/>
        <Space><strong>特殊音质</strong><Button icon={<PlusOutlined/>} disabled={disabled || ["kg:viper_atmos","kg:viper_clear"].every(k=>Object.hasOwn(mapping.special,k))} onClick={addSpecial}>新增</Button></Space>
        {Object.entries(mapping.special).map(([key,value])=><div key={key} style={{border:"1px solid var(--ant-color-border-secondary)",padding:12,borderRadius:6}}>
          <Space wrap><Tag color="blue">KG</Tag><Input value={key} disabled style={{width:180}}/>
            <Select allowClear placeholder="不降档" value={value.downgradeTo} disabled={disabled} style={{width:140}}
              options={mapping.bands.map(b=>({label:BAND_NAMES[b.id]??b.id,value:b.id}))} onChange={downgradeTo=>setSpecial(key,{downgradeTo})}/>
            <Button danger icon={<DeleteOutlined/>} disabled={disabled} onClick={()=>{if(!draft)return;const special={...mapping.special};delete special[key];change({...draft,mapping:{...mapping,special}});}}>移除</Button></Space>
          {SOURCES.filter(s=>s!=="kg").map(source=><div key={source} style={{marginTop:8}}><Tag color={DOWNLOAD_SOURCE_COLORS[source]}>{source.toUpperCase()}</Tag>
            {keysEditor(source,value.equivalents[source]??[],keys=>setSpecial(key,{equivalents:{...value.equivalents,[source]:keys}}))}</div>)}
        </div>)}
      </Space>}
    </div>
  </section>;
}
