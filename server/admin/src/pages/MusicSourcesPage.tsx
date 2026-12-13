import { useEffect } from "react";
import {
  Alert,
  Button,
  ConfigProvider,
  Input,
  Popconfirm,
  Skeleton,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
} from "antd";
import {
  DatabaseOutlined,
  ReloadOutlined,
  SaveOutlined,
  UndoOutlined,
} from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { useAdminConfigSection } from "../hooks/useAdminConfigSection";
import { useMusicSourcesDraft } from "../hooks/useMusicSourcesDraft";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import EndpointDomainReplaceForm from "../components/tabs/EndpointDomainReplaceForm";
import MusicQualityCatalogTable from "../components/musicSources/MusicQualityCatalogTable";
import {
  musicCapabilityLabels,
  musicEndpointKeys,
  musicSourceIds,
  musicSourceNames,
  type MusicCapability,
  type MusicSourceConfig,
  type MusicSourceId,
  type MusicSourcesConfig,
} from "../types/musicSources";

const readonlyCapabilityKeys = (
  Object.keys(musicCapabilityLabels) as MusicCapability[]
).filter((cap) => cap !== "download");

function renderSupportStatus(supported: boolean) {
  return supported ? (
    <Tag color="success" style={{ marginInlineEnd: 0 }}>
      支持
    </Tag>
  ) : (
    <Tag color="warning" style={{ marginInlineEnd: 0 }}>
      待适配
    </Tag>
  );
}

const legacyKeys: Partial<
  Record<MusicSourceId, readonly (typeof musicEndpointKeys)[number][]>
> = {
  kg: ["kgBaseUrl", "kgSongUrl", "kgProxyUrl"],
  wy: ["wyBaseUrl", "wySongUrl", "wySongUrlV1", "wyProxyUrl"],
  // W 搜索已由 Pisa Server 直接请求上游，无需配置旧代理地址。
};

function addresses(config: MusicSourcesConfig): Record<string, string> {
  return Object.fromEntries(
    Object.entries({
      ...config.legacyEndpoints,
      msBaseUrl: config.serviceBaseUrl,
      ...Object.fromEntries(
        musicSourceIds.flatMap((id) => {
          const url = config.sources[id]?.serviceBaseUrl;
          return url ? [[id, url]] : [];
        }),
      ),
    }).filter(([, url]) => url?.trim()),
  );
}

export default function MusicSourcesPage() {
  const navigate = useNavigate();
  const { registerPageActions, refreshCurrentPage } = useAdminLayout();
  const { baseline, draft, dirty: changed, loading, saving, error, setDraft, discard, reload, save } =
    useMusicSourcesDraft("musicSources");
  useAdminConfigSection(Boolean(draft));

  useEffect(() => {
    registerPageActions({ refresh: reload });
    return () => registerPageActions(null);
  }, [registerPageActions, reload]);

  const availableSources =
    draft && baseline
      ? musicSourceIds.filter(
          (id) => draft.sources[id] && baseline.supported[id],
        )
      : [];

  const updateSource = (
    id: MusicSourceId,
    patch: Partial<MusicSourceConfig>,
  ) => {
    if (!draft) return;
    setDraft({
      ...draft,
      sources: {
        ...draft.sources,
        [id]: { ...draft.sources[id], ...patch },
      },
    });
  };

  const updateLegacy = (key: string, value: string) => {
    if (!draft) return;
    setDraft({
      ...draft,
      legacyEndpoints: { ...draft.legacyEndpoints, [key]: value },
    });
  };

  const before = baseline ? addresses(baseline.config) : {};
  const after = draft ? addresses(draft) : {};
  const changedAddressKeys = Array.from(
    new Set([...Object.keys(before), ...Object.keys(after)]),
  ).filter((key) => before[key] !== after[key]);

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">音源配置</h1>
            <Tag style={{ marginInlineEnd: 0 }}>权限与配额</Tag>
            {changed ? (
              <Tag color="warning" style={{ marginInlineEnd: 0 }}>
                有未保存修改
              </Tag>
            ) : null}
          </div>
          <p className="pisa-page-desc">
            管理外部音源启用、试运行、下载开关、服务地址与音质档位目录；修改后需点击保存生效
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            icon={<DatabaseOutlined />}
            onClick={() => navigate("/music-cache")}
          >
            缓存管理
          </Button>
          {changed && baseline ? (
            <Popconfirm
              title="放弃当前未保存的修改？"
              description="将恢复为服务端最新已保存的音源配置。"
              okText="放弃修改"
              cancelText="继续编辑"
              okButtonProps={{ danger: true }}
              onConfirm={discard}
            >
              <Button icon={<UndoOutlined />} disabled={saving}>
                放弃修改
              </Button>
            </Popconfirm>
          ) : null}
          <Button
            icon={<ReloadOutlined />}
            loading={loading}
            disabled={saving}
            onClick={refreshCurrentPage}
          >
            刷新
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            disabled={!changed || loading}
            loading={saving}
            onClick={() => void save()}
          >
            保存音源配置
          </Button>
        </div>
      </header>

      {error ? (
        <Alert
          showIcon
          type="error"
          message={error}
          action={
            !draft ? (
              <Button size="small" onClick={refreshCurrentPage}>
                重试
              </Button>
            ) : undefined
          }
        />
      ) : null}

      {!draft || !baseline ? (
        <section className="pisa-panel">
          <div className="pisa-panel-body">
            <Skeleton active paragraph={{ rows: 8 }} />
          </div>
        </section>
      ) : (
        <ConfigProvider componentDisabled={saving}>
          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h2 className="pisa-panel-title">客户端音乐接口路由</h2>
              <Tag color={baseline.config.apiRouteMode === "proxy" ? "warning" : "default"}>
                已生效：{baseline.config.apiRouteMode === "proxy" ? "全局代理" : "官方直连"}
              </Tag>
            </div>
            <div className="pisa-panel-body">
              <Space direction="vertical" size="middle" style={{ width: "100%" }}>
                <Space>
                  <Switch checked={draft.apiRouteMode === "proxy"} onChange={(checked) =>
                    setDraft({ ...draft, apiRouteMode: checked ? "proxy" : "direct" })} />
                  <Typography.Text strong>一键启用全局代理</Typography.Text>
                </Space>
                <Alert showIcon type={draft.apiRouteMode === "proxy" ? "warning" : "info"}
                  message={draft.apiRouteMode === "proxy" ? "保存后，已迁移且有等价代理的请求直接使用自建代理。" : "正常模式：已迁移的音乐接口优先或仅访问官方服务器。"}
                  description="当前覆盖 KG/WY 普通搜索、KG 联想词及搜索热词。其他音源与模块保持原链路，随迁移逐步扩展；普通播放/下载取链、平台接口、个人云盘和本地批量词图不受开关影响。客户端按需刷新，最多约 30 秒检查一次，旧版忽略该字段。" />
              </Space>
            </div>
          </section>
          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h2 className="pisa-panel-title">基础服务地址</h2>
              <span className="text-xs pisa-text-tertiary">
                未单独覆盖的音源默认继承公共 music-service 地址
              </span>
            </div>
            <div className="pisa-panel-body">
              <div className="pisa-panel-grid-2">
                <div className="space-y-1.5">
                  <div className="text-sm font-medium pisa-text-primary">
                    公共 music-service 地址
                  </div>
                  <Input
                    value={draft.serviceBaseUrl}
                    placeholder="https://gateway.partialy.cn/music-service/"
                    className="pisa-mono"
                    onChange={(event) =>
                      setDraft({ ...draft, serviceBaseUrl: event.target.value })
                    }
                  />
                </div>
                <div className="space-y-1.5">
                  <div className="text-sm font-medium pisa-text-primary">
                    旧版共用代理地址
                  </div>
                  <Input
                    value={draft.legacyEndpoints.proxyBaseUrl ?? ""}
                    placeholder="可选，兼容旧版上游代理"
                    className="pisa-mono"
                    onChange={(event) =>
                      updateLegacy("proxyBaseUrl", event.target.value)
                    }
                  />
                </div>
              </div>
            </div>
          </section>

          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h2 className="pisa-panel-title">音源能力矩阵</h2>
              <span className="text-xs pisa-text-tertiary">
                展开音源行可配置独立地址覆盖与试运行标签文案
              </span>
            </div>
            <div className="pisa-panel-body">
              <Table<MusicSourceId>
                size="middle"
                bordered
                rowKey={(id) => id}
                pagination={false}
                dataSource={availableSources}
                scroll={{ x: 1020 }}
                expandable={{
                  rowExpandable: (id) => id !== "cloud",
                  expandedRowRender: (id) => (
                    <div
                      className="rounded-lg p-3.5 space-y-3"
                      style={{
                        border: "1px solid var(--pisa-page-line)",
                        background: "var(--pisa-page-subtle)",
                      }}
                    >
                      <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
                        {legacyKeys[id]?.map((key) => (
                          <div key={key} className="space-y-1">
                            <div className="text-xs font-medium pisa-text-secondary pisa-mono">
                              {key}
                            </div>
                            <Input
                              value={draft.legacyEndpoints[key] ?? ""}
                              className="pisa-mono"
                              onChange={(event) =>
                                updateLegacy(key, event.target.value)
                              }
                            />
                          </div>
                        ))}
                        {id !== "kg" && id !== "wy" ? (
                          <div className="space-y-1">
                            <div className="text-xs font-medium pisa-text-secondary">
                              {id === "kg-lite"
                                ? "酷狗概念版独立服务地址（不继承公共地址）"
                                : "music-service 地址覆盖"}
                            </div>
                            <Input
                              allowClear
                              value={draft.sources[id].serviceBaseUrl ?? ""}
                              placeholder={
                                id === "kg-lite"
                                  ? "https://gateway.partialy.cn/kg-lite-service/（必填后才可启用）"
                                  : draft.serviceBaseUrl || "继承公共地址"
                              }
                              className="pisa-mono"
                              onChange={(event) =>
                                updateSource(id, {
                                  serviceBaseUrl:
                                    event.target.value || undefined,
                                })
                              }
                            />
                          </div>
                        ) : null}
                        <div className="space-y-1">
                          <div className="text-xs font-medium pisa-text-secondary">
                            试运行标签文案（仅开启试运行时在客户端显示）
                          </div>
                          <Input
                            allowClear
                            maxLength={16}
                            placeholder="试运行"
                            value={draft.sources[id].trialLabel ?? ""}
                            onChange={(event) =>
                              updateSource(id, {
                                trialLabel: event.target.value,
                              })
                            }
                          />
                        </div>
                      </div>

                      {id === "kw" ? (
                        <div
                          className="flex flex-wrap items-center gap-4 pt-2"
                          style={{ borderTop: "1px solid var(--pisa-page-line)" }}
                        >
                          <Space size={8}>
                            <span className="text-xs pisa-text-primary">旧搜索 W</span>
                            <Switch
                              size="small"
                              checked={draft.kuwo.legacySearch}
                              onChange={(legacySearch) =>
                                setDraft({
                                  ...draft,
                                  kuwo: { ...draft.kuwo, legacySearch },
                                })
                              }
                            />
                          </Space>
                          <Space size={8}>
                            <span className="text-xs pisa-text-primary">新搜索 WN</span>
                            <Switch
                              size="small"
                              checked={draft.kuwo.musicServiceSearch}
                              onChange={(musicServiceSearch) =>
                                setDraft({
                                  ...draft,
                                  kuwo: { ...draft.kuwo, musicServiceSearch },
                                })
                              }
                            />
                          </Space>
                          <Typography.Text type="secondary" className="text-xs">
                            W 和 WN 的播放与下载均通过 WN 取链
                          </Typography.Text>
                        </div>
                      ) : null}
                    </div>
                  ),
                }}
                columns={[
                  {
                    title: "音源",
                    width: 136,
                    render: (_, id) => (
                      <Space size={6}>
                        <span className="font-medium pisa-text-primary">
                          {musicSourceNames[id]}
                        </span>
                        {id === "kg-lite" ? (
                          <Tag color="#A855F7" style={{ marginInlineEnd: 0 }}>
                            KL
                          </Tag>
                        ) : null}
                      </Space>
                    ),
                  },
                  {
                    title: "启用",
                    width: 76,
                    align: "center",
                    render: (_, id) =>
                      id === "cloud" ? (
                        <span className="pisa-text-tertiary">—</span>
                      ) : (
                        <Switch
                          size="small"
                          aria-label={`启用${musicSourceNames[id]}`}
                          checked={draft.sources[id].enabled}
                          disabled={baseline.supported[id].length === 0}
                          onChange={(enabled) => updateSource(id, { enabled })}
                        />
                      ),
                  },
                  {
                    title: "试运行",
                    width: 84,
                    align: "center",
                    render: (_, id) =>
                      id === "cloud" ? (
                        <span className="pisa-text-tertiary">—</span>
                      ) : (
                        <Switch
                          size="small"
                          aria-label={`${musicSourceNames[id]}试运行`}
                          checked={draft.sources[id].trial}
                          onChange={(trial) => updateSource(id, { trial })}
                        />
                      ),
                  },
                  {
                    title: "下载",
                    width: 84,
                    align: "center",
                    render: (_, id) => {
                      if (!baseline.supported[id].includes("download"))
                        return renderSupportStatus(false);
                      const disabled = draft.sources[id].disabledCapabilities;
                      return (
                        <Switch
                          size="small"
                          aria-label={`${musicSourceNames[id]}下载`}
                          checked={!disabled.includes("download")}
                          disabled={
                            saving ||
                            (id !== "cloud" && !draft.sources[id].enabled)
                          }
                          onChange={(enabled) =>
                            updateSource(id, {
                              disabledCapabilities: enabled ? [] : ["download"],
                            })
                          }
                        />
                      );
                    },
                  },
                  {
                    title: "歌曲分享",
                    width: 92,
                    align: "center",
                    render: (_, id) =>
                      renderSupportStatus(
                        id !== "kg-lite" && baseline.supported[id].includes("play"),
                      ),
                  },
                  {
                    title: "一起听",
                    width: 84,
                    align: "center",
                    render: (_, id) =>
                      renderSupportStatus(
                        id !== "kg-lite" && baseline.supported[id].includes("play"),
                      ),
                  },
                  ...readonlyCapabilityKeys.map((capability) => ({
                    title: musicCapabilityLabels[capability],
                    width: 92,
                    align: "center" as const,
                    render: (_: unknown, id: MusicSourceId) => {
                      if (
                        id === "cloud" &&
                        !baseline.supported[id].includes(capability)
                      )
                        return <span className="pisa-text-tertiary">—</span>;
                      return renderSupportStatus(
                        baseline.supported[id].includes(capability),
                      );
                    },
                  })),
                  {
                    title: "服务地址",
                    ellipsis: true,
                    render: (_, id) => {
                      const val =
                        id === "cloud"
                          ? ""
                          : id === "kg" || id === "wy"
                            ? draft.legacyEndpoints[
                                id === "kg" ? "kgBaseUrl" : "wyBaseUrl"
                              ]
                            : id === "kg-lite"
                              ? draft.sources[id].serviceBaseUrl || ""
                              : draft.sources[id].serviceBaseUrl ||
                                draft.serviceBaseUrl;
                      return val ? (
                        <span className="pisa-mono pisa-text-secondary" title={val}>
                          {val}
                        </span>
                      ) : id === "kg-lite" ? (
                        <Typography.Text type="warning" className="text-xs">
                          未配置独立地址
                        </Typography.Text>
                      ) : (
                        <span className="pisa-text-tertiary">—</span>
                      );
                    },
                  },
                ]}
              />
            </div>
          </section>

          {baseline.qualityDefaults ? (
            <MusicQualityCatalogTable
              defaults={baseline.qualityDefaults}
              overrides={draft.qualityOverrides}
              qqPresets={baseline.qqQualityPresets}
              onChange={(qualityOverrides) =>
                setDraft(
                  (current) =>
                    current && {
                      ...current,
                      qualityOverrides:
                        Object.keys(qualityOverrides).length ||
                        baseline.config.qualityOverrides
                          ? qualityOverrides
                          : undefined,
                    },
                )
              }
            />
          ) : null}

          <div id="admin-config-source-domains">
            <EndpointDomainReplaceForm
              endpoints={after}
              themeColor=""
              saveLabel="保存音源配置"
              onReplace={(replaced) => {
                setDraft({
                  ...draft,
                  serviceBaseUrl: replaced.msBaseUrl ?? draft.serviceBaseUrl,
                  legacyEndpoints: {
                    ...draft.legacyEndpoints,
                    ...Object.fromEntries(
                      musicEndpointKeys.flatMap((key) =>
                        replaced[key] ? [[key, replaced[key]]] : [],
                      ),
                    ),
                  },
                  sources: {
                    ...draft.sources,
                    ...Object.fromEntries(
                      availableSources.flatMap((id) =>
                        replaced[id]
                          ? [
                              [
                                id,
                                { ...draft.sources[id], serviceBaseUrl: replaced[id] },
                              ],
                            ]
                          : [],
                      ),
                    ),
                  },
                });
              }}
            />
          </div>

          {changedAddressKeys.length > 0 ? (
            <section className="pisa-panel">
              <div className="pisa-panel-head">
                <h2 className="pisa-panel-title">地址修改预览</h2>
                <Tag color="warning" style={{ marginInlineEnd: 0 }}>
                  共 {changedAddressKeys.length} 项待保存
                </Tag>
              </div>
              <div className="pisa-panel-body space-y-2">
                {changedAddressKeys.map((key) => (
                  <div
                    key={key}
                    className="rounded-md px-3 py-2 pisa-mono break-all"
                    style={{
                      border: "1px solid var(--pisa-page-line)",
                      background: "var(--pisa-page-subtle)",
                    }}
                  >
                    <span className="font-semibold pisa-text-primary mr-2">
                      {key}
                    </span>
                    <Typography.Text type="secondary" delete>
                      {before[key] || "空"}
                    </Typography.Text>
                    <span className="mx-2 pisa-text-tertiary">→</span>
                    <span style={{ color: "var(--pisa-shell-accent-text, #1677ff)" }}>
                      {after[key] || "空"}
                    </span>
                  </div>
                ))}
              </div>
            </section>
          ) : null}
        </ConfigProvider>
      )}
    </div>
  );
}
