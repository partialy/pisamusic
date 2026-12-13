import { Alert, Button, Input, Select, Skeleton, Space, Table, Tag } from "antd";
import { PlusOutlined, DeleteOutlined, ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import type { DownloadQualityMappingConfig, DownloadSource, MappingKeys } from "../../api/downloadSourcePolicy";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";
import { musicSourceCode, musicSourceColor, musicSourceFullLabel } from "../../constants/musicSourceMeta";

const SOURCES: DownloadSource[] = ["kg-lite", "kw", "wy", "qq", "kg"];
const BAND_NAMES: Record<string, string> = {
  standard: "标准",
  higher: "较高",
  high: "高品质",
  lossless: "无损",
  hires: "Hi-Res",
  master: "母带",
};

export default function DownloadQualityMappingSection({
  editor,
}: {
  editor: DownloadPolicyEditor<DownloadQualityMappingConfig>;
}) {
  const { draft, error, loading, saving, dirty, change, save, reload } = editor;
  const disabled = !!loading || !!saving;
  const mapping = draft?.mapping;

  function setKeys(index: number, source: DownloadSource, keys: string[]) {
    if (!draft || !mapping) return;
    change({
      ...draft,
      mapping: {
        ...mapping,
        bands: mapping.bands.map((b, i) =>
          i === index ? { ...b, keys: { ...b.keys, [source]: keys } } : b,
        ),
      },
    });
  }

  function setSpecial(key: string, patch: { equivalents?: MappingKeys; downgradeTo?: string }) {
    if (!draft || !mapping) return;
    const value = { ...mapping.special[key]!, ...patch };
    change({ ...draft, mapping: { ...mapping, special: { ...mapping.special, [key]: value } } });
  }

  function addSpecial() {
    if (!draft || !mapping) return;
    const key = ["kg:viper_atmos", "kg:viper_clear"].find((k) => !Object.hasOwn(mapping.special, k));
    if (!key) return;
    change({ ...draft, mapping: { ...mapping, special: { ...mapping.special, [key]: { equivalents: {} } } } });
  }

  function keysEditor(source: DownloadSource, keys: string[], onChange: (keys: string[]) => void) {
    const catalog = draft?.catalog?.[source] ?? [];
    const options = catalog.map((t) => ({ value: t.key, label: `${t.label} (${t.key})` }));
    for (const key of keys) {
      if (!options.some((t) => t.value === key)) {
        options.push({ value: key, label: `${key}（未配置）` });
      }
    }
    return (
      <Select
        mode="multiple"
        size="small"
        value={keys}
        disabled={disabled}
        style={{ width: "100%" }}
        placeholder="无映射"
        aria-label={`${musicSourceCode(source)} 音质映射`}
        options={options}
        optionFilterProp="label"
        onChange={onChange}
      />
    );
  }

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div className="flex items-center gap-2 flex-wrap">
          <h2 className="pisa-panel-title">下载音质映射</h2>
          {draft && <Tag style={{ marginInlineEnd: 0 }}>版本 v{draft.revision}</Tag>}
        </div>
        <Space size={8} wrap>
          <Button icon={<ReloadOutlined />} disabled={disabled} onClick={() => void reload()}>
            刷新
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!draft || !dirty || disabled}
            onClick={() => draft && void save(draft)}
          >
            保存音质映射
          </Button>
        </Space>
      </div>

      <div className="pisa-panel-body">
        {error && (
          <Alert
            type="error"
            showIcon
            message={error}
            className="mb-3"
            action={!mapping && <Button size="small" onClick={() => void reload()}>重试</Button>}
          />
        )}
        {!mapping ? (
          <Skeleton active loading={loading || !error} paragraph={{ rows: 5 }} />
        ) : (
          <div className="space-y-4">
            <Alert
              showIcon
              type="info"
              message="从低到高排列。下拉框选择已配置的音质，选择顺序表示同档候选优先级；留空表示跳过。未配置的历史映射仍保留，但不参与取链。"
            />
            <Table
              size="small"
              bordered
              pagination={false}
              rowKey="id"
              dataSource={mapping.bands}
              scroll={{ x: 800 }}
              columns={[
                {
                  title: "统一档位",
                  dataIndex: "id",
                  width: 110,
                  render: (id: string) => <span className="font-medium">{BAND_NAMES[id] ?? id}</span>,
                },
                ...SOURCES.map((source) => ({
                  title: (
                    <Space size={4}>
                      <Tag color={musicSourceColor(source)} style={{ marginInlineEnd: 0 }}>
                        {musicSourceCode(source)}
                      </Tag>
                    </Space>
                  ),
                  key: source,
                  render: (
                    _: unknown,
                    row: DownloadQualityMappingConfig["mapping"]["bands"][number],
                    index: number,
                  ) => keysEditor(source, row.keys[source] ?? [], (keys) => setKeys(index, source, keys)),
                })),
              ]}
            />

            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <span className="text-sm font-semibold pisa-text-primary">特殊音质映射</span>
                <Button
                  size="small"
                  icon={<PlusOutlined />}
                  disabled={disabled || ["kg:viper_atmos", "kg:viper_clear"].every((k) => Object.hasOwn(mapping.special, k))}
                  onClick={addSpecial}
                >
                  新增特殊音质
                </Button>
              </div>

              {Object.entries(mapping.special).map(([key, value]) => (
                <div
                  key={key}
                  className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3 space-y-2.5"
                >
                  <Space wrap>
                    <Tag color={musicSourceColor("kg")} style={{ marginInlineEnd: 0 }}>
                      {musicSourceCode("kg")}
                    </Tag>
                    <Input value={key} disabled style={{ width: 180 }} />
                    <Select
                      allowClear
                      placeholder="不降档"
                      value={value.downgradeTo}
                      disabled={disabled}
                      style={{ width: 140 }}
                      options={mapping.bands.map((b) => ({ label: BAND_NAMES[b.id] ?? b.id, value: b.id }))}
                      onChange={(downgradeTo) => setSpecial(key, { downgradeTo })}
                    />
                    <Button
                      danger
                      icon={<DeleteOutlined />}
                      disabled={disabled}
                      onClick={() => {
                        if (!draft) return;
                        const special = { ...mapping.special };
                        delete special[key];
                        change({ ...draft, mapping: { ...mapping, special } });
                      }}
                    >
                      移除
                    </Button>
                  </Space>
                  <div className="grid grid-cols-1 md:grid-cols-3 gap-2.5">
                    {SOURCES.filter((s) => s !== "kg").map((source) => (
                      <div key={source} className="space-y-1">
                        <div className="flex items-center gap-1.5 text-xs pisa-text-secondary">
                          <Tag color={musicSourceColor(source)} style={{ marginInlineEnd: 0 }}>
                            {musicSourceCode(source)}
                          </Tag>
                          <span>{musicSourceFullLabel(source)}</span>
                        </div>
                        {keysEditor(source, value.equivalents[source] ?? [], (keys) =>
                          setSpecial(key, { equivalents: { ...value.equivalents, [source]: keys } }),
                        )}
                      </div>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}
      </div>
    </section>
  );
}
