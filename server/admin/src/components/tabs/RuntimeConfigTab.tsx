import { useCallback, useEffect, useMemo } from "react";
import { useLocation, useNavigate, useNavigationType, useSearchParams } from "react-router-dom";
import {
  Alert,

  Button,

  Col,
  Empty,
  Input,
  InputNumber,
  Modal,
  Row,
  Select,
  Space,
  Spin,
  Switch,
  Tag,
  Tooltip,
  message,
} from "antd";
import {
  CloudServerOutlined,
  FilterOutlined,
  KeyOutlined,
  ReloadOutlined,
  RollbackOutlined,
  SaveOutlined,
  SearchOutlined,

  UndoOutlined,
} from "@ant-design/icons";
import { fetchRuntimeConfig, updateRuntimeConfig, updateRuntimeConfigSecrets } from "../../api/client";
import { MODAL_WIDTH } from "../../constants/theme";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../../hooks/useAdminWorkspaceStore";
import { isStorageSetting } from "../../constants/storageSettings";
import { isPlaybackDownloadSetting } from "../../constants/playbackDownloadSettings";
import type { RuntimeConfigChange, RuntimeConfigGroup, RuntimeConfigItem, RuntimeConfigResponse } from "../../types/runtimeConfig";

function formatHumanReadableHint(value: any, unit?: string): string {
  if (typeof value !== "number") return "";

  if (unit === "秒") {
    if (value >= 86400 && value % 86400 === 0) return `(${value / 86400} 天)`;
    if (value >= 3600 && value % 3600 === 0) return `(${value / 3600} 小时)`;
    if (value >= 60 && value % 60 === 0) return `(${value / 60} 分钟)`;
  }
  if (unit === "毫秒") {
    if (value >= 86400000 && value % 86400000 === 0) return `(${value / 86400000} 天)`;
    if (value >= 3600000 && value % 3600000 === 0) return `(${value / 3600000} 小时)`;
    if (value >= 60000 && value % 60000 === 0) return `(${value / 60000} 分钟)`;
    if (value >= 1000 && value % 1000 === 0) return `(${value / 1000} 秒)`;
  }
  if (unit === "字节") {
    if (value >= 1073741824 && value % 1073741824 === 0) return `(${value / 1073741824} GB)`;
    if (value >= 1048576 && value % 1048576 === 0) return `(${value / 1048576} MB)`;
    if (value >= 1024 && value % 1024 === 0) return `(${value / 1024} KB)`;
  }
  return "";
}

function areValuesEqual(a: any, b: any): boolean {
  if (Array.isArray(a) && Array.isArray(b)) {
    if (a.length !== b.length) return false;
    for (let i = 0; i < a.length; i++) {
      if (a[i] !== b[i]) return false;
    }
    return true;
  }
  return a === b;
}

const GROUP_ORDER: { group: RuntimeConfigGroup; label: string; icon: string }[] = [
  { group: "download_security", label: "下载安全", icon: "🛡️" },
  { group: "download_rate_limit", label: "下载限流", icon: "⚡" },
  { group: "web_music_rate_limit", label: "网页音乐限流", icon: "🎵" },
  { group: "bot_blocking", label: "爬虫拦截", icon: "🤖" },
  { group: "auth", label: "认证与会话", icon: "🔐" },
  { group: "verification", label: "验证码", icon: "🔑" },
  { group: "storage", label: "对象存储", icon: "☁️" },
  { group: "song_download", label: "下载相关策略", icon: "⬇️" },
  { group: "analytics", label: "统计与留存", icon: "📊" },
  { group: "sync", label: "数据同步", icon: "🔄" },
  { group: "listening", label: "听歌上报", icon: "🎧" },
  { group: "listen_together", label: "一起听", icon: "👥" },
  { group: "fault_reports", label: "故障上报", icon: "🐛" },
  { group: "feedback", label: "用户反馈", icon: "💬" },
  { group: "shares", label: "分享数据", icon: "🔗" },
  { group: "announcement", label: "公告管理", icon: "📢" },
  { group: "http", label: "HTTP限制", icon: "🌐" },
  { group: "encryption", label: "加密安全", icon: "🔒" },
];

const isGeneralSetting = ({ key }: RuntimeConfigItem) => !isStorageSetting(key) && !isPlaybackDownloadSetting(key);

const ROUTE_KEY = "runtimeConfig";
type Workspace = {
  loaded: boolean; loading: boolean; saving: boolean; savingSecret: boolean;
  items: RuntimeConfigItem[]; snapshot: Record<string, any>; draftValues: Record<string, any>;
  keyword: string; lastSection?: string | null; secretModalItem: RuntimeConfigItem | null;
  secretInputValue: string; loadError?: string; saveError?: string; secretError?: string;
};

function dirtyKeysFor(state: Workspace) {
  return state.items.filter(item => !item.sensitive && item.adminEditable
    && !areValuesEqual(state.draftValues[item.key], state.snapshot[item.key] ?? item.value)).map(item => item.key);
}
function normalizeResponse(res: RuntimeConfigResponse) {
  const items = res.items.filter(isGeneralSetting).map(item => item.sensitive
    ? { ...item, value: undefined, defaultValue: undefined } : item);
  const snapshot: Record<string, any> = {};
  for (const item of items) if (!item.sensitive) snapshot[item.key] = res.snapshot[item.key] ?? item.value;
  return { items, snapshot, draftValues: { ...snapshot } };
}

export default function RuntimeConfigTab(_props: { themeColor: string }) {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const { key: locationKey } = useLocation();
  const navigationType = useNavigationType();
  const section = searchParams.get("section");
  const selectedGroup = GROUP_ORDER.find(({ group }) => group === section)?.group ?? "all";
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const [modal, modalHolder] = Modal.useModal();
  const [messageApi, messageHolder] = message.useMessage();
  const { snapshot: workspace, read, update } = useAdminWorkspaceStore<Workspace>(ROUTE_KEY, {
    loaded: false, loading: false, saving: false, savingSecret: false, items: [], snapshot: {}, draftValues: {},
    keyword: "", secretModalItem: null, secretInputValue: "",
  });
  const { loaded, loading, saving, savingSecret, items, snapshot, draftValues, keyword,
    secretModalItem, secretInputValue, loadError, saveError, secretError } = workspace;
  const busy = loading || saving || savingSecret;
  const patch = useCallback((changes: Partial<Workspace>) => {
    if (update(changes)) setTabDirty(ROUTE_KEY, dirtyKeysFor(read()).length > 0 || Boolean(read().secretInputValue));
  }, [update, read, setTabDirty]);

  useEffect(() => {
    if (read().lastSection !== section) patch({ lastSection: section,
      ...(section && navigationType === "PUSH" ? { keyword: "" } : {}) });
  }, [locationKey, navigationType, section, patch, read]);

  function changeGroup(group: RuntimeConfigGroup | "all") {
    const next = new URLSearchParams(searchParams);
    if (group === "all") next.delete("section");
    else next.set("section", group);
    setSearchParams(next, { replace: true });
  }

  const loadData = useCallback(async () => {
    const current = read();
    if (current.loading || current.saving || current.savingSecret) return;
    patch({ loading: true, loadError: undefined });
    try {
      const res = await fetchRuntimeConfig();
      patch({ ...normalizeResponse(res), loaded: true, saveError: undefined, secretModalItem: null, secretInputValue: "", secretError: undefined });
    } catch (err) {
      patch({ loadError: err instanceof Error ? err.message : "加载配置失败" });
    } finally { patch({ loading: false }); }
  }, [patch, read]);

  useEffect(() => {
    if (!read().loaded && !read().loading && !read().loadError) void loadData();
  }, [loadData, read]);
  useEffect(() => {
    registerPageActions({ refresh: loadData });
    return () => registerPageActions(null);
  }, [registerPageActions, loadData]);

  const dirtyKeys = useMemo(() => new Set(dirtyKeysFor(workspace)), [workspace]);
  const dirtyCount = dirtyKeys.size;
  function handleFieldChange(key: string, val: any) {
    const current = read();
    if (current.loading || current.saving || current.savingSecret) return;
    patch({ draftValues: { ...current.draftValues, [key]: val }, saveError: undefined });
  }
  function handleResetFieldToDefault(item: RuntimeConfigItem) { handleFieldChange(item.key, item.defaultValue); }
  function handleDiscardChanges() {
    modal.confirm({
      title: "确认放弃所有未保存修改？",
      content: "当前共有 " + dirtyCount + " 项配置已被修改，放弃后将恢复为服务器当前值。",
      okText: "放弃修改", okType: "danger", cancelText: "取消", autoFocusButton: "cancel",
      onOk: () => patch({ draftValues: { ...read().snapshot }, saveError: undefined }),
    });
  }

  async function handleSave() {
    const current = read();
    if (current.loading || current.saving || current.savingSecret) return;
    const changes: RuntimeConfigChange[] = dirtyKeysFor(current).map(key => ({ key, value: current.draftValues[key] }));
    if (!changes.length) { void messageApi.info("暂无任何修改"); return; }
    for (const change of changes) {
      const item = current.items.find(item => item.key === change.key);
      if (item?.type === "number" && (typeof change.value !== "number" || !Number.isFinite(change.value)
        || (item.min !== undefined && change.value < item.min) || (item.max !== undefined && change.value > item.max))) {
        patch({ saveError: "请检查「" + item.label + "」的数值和允许范围。" }); return;
      }
    }
    patch({ saving: true, saveError: undefined });
    try {
      const res = await updateRuntimeConfig(changes);
      patch({ ...normalizeResponse(res), loaded: true });
      void messageApi.success("运行策略已保存，请按各配置项的生效提示确认。");
    } catch (err) { patch({ saveError: err instanceof Error ? err.message : "保存配置失败" }); }
    finally { patch({ saving: false }); }
  }

  function handleOpenSecretModal(item: RuntimeConfigItem) {
    if (read().loading || read().saving || read().savingSecret) return;
    patch({ secretModalItem: item, secretInputValue: "", secretError: undefined });
  }
  function closeSecret() {
    if (read().savingSecret) return;
    const clear = () => patch({ secretModalItem: null, secretInputValue: "", secretError: undefined });
    if (!read().secretInputValue) clear();
    else modal.confirm({ title: "放弃未保存的密钥？", content: "新输入的密钥将被清除。", okText: "放弃", cancelText: "继续编辑", autoFocusButton: "cancel", onOk: clear });
  }
  async function handleSaveSecret() {
    const current = read();
    const item = current.secretModalItem;
    if (!item || current.loading || current.saving || current.savingSecret) return;
    const value = current.secretInputValue.trim();
    if (!value) { patch({ secretError: "请输入新的密钥明文值" }); return; }
    patch({ savingSecret: true, secretError: undefined });
    try {
      const res = await updateRuntimeConfigSecrets([{ key: item.key, value }]);
      const normalized = normalizeResponse(res);
      const dirty = new Set(dirtyKeysFor(current));
      for (const field of normalized.items) if (field.adminEditable && !field.sensitive && dirty.has(field.key)) {
        normalized.draftValues[field.key] = current.draftValues[field.key];
      }
      patch({ ...normalized, secretModalItem: null, secretInputValue: "", secretError: undefined });
      void messageApi.success("敏感配置「" + item.label + "」已更新");
    } catch (err) { patch({ secretError: err instanceof Error ? err.message : "更新敏感配置失败" }); }
    finally { patch({ savingSecret: false }); }
  }

  // 过滤后的项目
  const filteredItems = useMemo(() => {
    return items.filter((item) => {
      if (selectedGroup !== "all" && item.group !== selectedGroup) return false;
      if (keyword.trim()) {
        const kw = keyword.trim().toLowerCase();
        const matchLabel = item.label.toLowerCase().includes(kw);
        const matchKey = item.key.toLowerCase().includes(kw);
        const matchDesc = (item.description || "").toLowerCase().includes(kw);
        if (!matchLabel && !matchKey && !matchDesc) return false;
      }
      return true;
    });
  }, [items, selectedGroup, keyword]);

  // 按组组织分组
  const groupedSections = useMemo(() => {
    const map = new Map<string, RuntimeConfigItem[]>();
    for (const item of filteredItems) {
      const list = map.get(item.group) || [];
      list.push(item);
      map.set(item.group, list);
    }
    return GROUP_ORDER.filter((g) => map.has(g.group)).map((g) => ({
      ...g,
      items: map.get(g.group) || [],
    }));
  }, [filteredItems]);

  const openStorage = () => navigate("/system/storage?section=provider");
  const openDownloadQuota = () => navigate("/download-quota?section=download-tiers");
  const migratedStorage = loaded && section === "storage" && !items.some(item => item.group === "storage");
  const migratedDownloads = loaded && section === "song_download" && !items.some(item => item.group === "song_download");
  return (
    <div className="pisa-page">
      {modalHolder}{messageHolder}
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row"><h1 className="pisa-page-title">运行策略</h1><Tag>共 {items.length} 项</Tag>{dirtyCount > 0 && <Tag color="warning">{dirtyCount} 项待保存</Tag>}</div>
          <p className="pisa-page-desc">管理服务端技术策略，保存到当前运行数据库，部分配置需重启后生效。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<CloudServerOutlined />} onClick={openStorage}>对象存储</Button>
          <Button onClick={openDownloadQuota}>播放与下载</Button>
          <Button icon={<ReloadOutlined spin={loading} />} onClick={refreshCurrentPage} disabled={busy}>刷新</Button>
          {dirtyCount > 0 && <Button icon={<RollbackOutlined />} onClick={handleDiscardChanges} disabled={busy}>放弃修改</Button>}
          <Button type="primary" icon={<SaveOutlined />} onClick={() => void handleSave()} loading={saving} disabled={busy || dirtyCount === 0}>保存全部修改 ({dirtyCount})</Button>
        </div>
      </header>
      {loadError && <Alert type="error" showIcon message={loadError} description={loaded ? "原有草稿已保留。" : undefined} action={<Button size="small" onClick={refreshCurrentPage}>重试</Button>} />}
      {saveError && <Alert type="error" showIcon message={saveError} description="未保存的修改已保留。" />}
      {migratedStorage && <Alert showIcon type="info" message="对象存储已迁移到独立页面" action={<Button onClick={openStorage}>打开对象存储</Button>} />}
      {migratedDownloads && <Alert showIcon type="info" message="下载配额已迁移到播放与下载" action={<Button onClick={openDownloadQuota}>打开播放与下载</Button>} />}
      <section className="pisa-panel"><div className="pisa-panel-body">
        {/* 筛选与搜索工具条 */}
        <div className="pisa-toolbar-filters">
          <div className="w-full sm:w-64">
            <Select
              className="w-full"
              value={selectedGroup}
              onChange={changeGroup}
              prefix={<FilterOutlined className="pisa-text-tertiary" />}
              options={[
                { value: "all", label: `全部策略分组 (${items.length})` },
                ...GROUP_ORDER
                  .map((g) => ({
                    ...g,
                    count: items.filter((i) => i.group === g.group).length,
                  }))
                  .filter((g) => g.count > 0 || g.group === selectedGroup)
                  .map((g) => ({
                    value: g.group,
                    label: `${g.label} (${g.count})`,
                  })),
              ]}
            />
          </div>

          <div className="w-full sm:flex-1">
            <Input
              placeholder="搜索配置名称、Key 或说明关键词..."
              prefix={<SearchOutlined className="pisa-text-tertiary" />}
              value={keyword}
              onChange={(e) => patch({ keyword: e.target.value })}
              allowClear
            />
          </div>
        </div>
      </div></section>

      {/* 配置分组渲染 */}
      <Spin spinning={loading}>
        {groupedSections.length === 0 ? (
          <section className="pisa-panel"><div className="pisa-panel-body py-8 text-center"><Empty description={loading ? "正在加载配置" : "没有匹配的策略配置项"} /></div></section>
        ) : (
          <div className="space-y-4">
            {groupedSections.map((section) => (
              <section key={section.group} className="pisa-panel">
                <div className="pisa-panel-head"><h2 className="pisa-panel-title">{section.label}</h2><Tag>{section.items.length} 项</Tag></div>
                <div className="pisa-panel-body divide-y divide-[var(--pisa-page-line)]">
                  {section.items.map((item) => {
                    const isDirty = dirtyKeys.has(item.key);
                    const val = Object.prototype.hasOwnProperty.call(draftValues, item.key) ? draftValues[item.key] : item.value;
                    const orig = snapshot[item.key] ?? item.value;
                    const isDefault = areValuesEqual(val, item.defaultValue);
                    const hint = formatHumanReadableHint(val, item.unit);

                    return (
                      <div
                        key={item.key}
                        className={`py-3.5 px-2 transition-colors duration-200 ${
                          isDirty ? "bg-[var(--pisa-page-hover)] rounded-md" : ""
                        }`}
                      >
                        <Row gutter={[16, 8]} align="middle">
                          {/* 左侧说明与 Key */}
                          <Col xs={24} md={10} lg={11}>
                            <div className="space-y-1">
                              <div className="flex items-center gap-2 flex-wrap">
                                <span className="font-semibold text-sm pisa-text-primary">
                                  {item.label}
                                </span>
                                {isDirty && (
                                  <Tag color="warning" className="!mr-0 text-xs">
                                    已修改
                                  </Tag>
                                )}
                                {!item.adminEditable && (
                                  <Tag color="default" className="!mr-0 text-xs">
                                    系统只读
                                  </Tag>
                                )}
                                {item.restartRequired && (
                                  <Tag color="orange" className="!mr-0 text-xs">
                                    需重启生效
                                  </Tag>
                                )}
                                {item.sensitive && (
                                  <Tag color="purple" className="!mr-0 text-xs">
                                    敏感密钥
                                  </Tag>
                                )}
                              </div>
                              <div className="font-mono text-xs pisa-text-tertiary select-all">
                                {item.key}
                              </div>
                              {item.description && (
                                <p className="text-xs pisa-text-secondary leading-relaxed">
                                  {item.description}
                                </p>
                              )}
                            </div>
                          </Col>

                          {/* 中间编辑控件 */}
                          <Col xs={24} md={10} lg={9}>
                            <div className="space-y-1">
                              {item.sensitive ? (
                                <div className="flex items-center gap-2">
                                  <Tag color={item.hasValue ? "success" : "default"} className="!mr-0">
                                    {item.hasValue ? "已设置" : "未设置"}
                                  </Tag>
                                  <span className="text-xs pisa-text-tertiary">
                                    敏感密钥不明文回显，需通过独立弹窗更新
                                  </span>
                                </div>
                              ) : (
                                <>
                                  {item.type === "number" && (
                                    <div className="flex items-center gap-2">
                                      <InputNumber
                                        value={val}
                                        onChange={(n) => handleFieldChange(item.key, n)}
                                        min={item.min}
                                        max={item.max}
                                        disabled={!item.adminEditable || busy}
                                        className="w-full max-w-xs"
                                        addonAfter={item.unit}
                                      />
                                      {hint && (
                                        <span className="text-xs pisa-text-secondary font-medium">
                                          {hint}
                                        </span>
                                      )}
                                    </div>
                                  )}

                                  {item.type === "string[]" && (
                                    <Select
                                      mode="tags"
                                      value={Array.isArray(val) ? val : []}
                                      onChange={(arr) => handleFieldChange(item.key, arr)}
                                      placeholder="输入后回车添加项"
                                      className="w-full"
                                      disabled={!item.adminEditable || busy}
                                    />
                                  )}

                                  {item.type === "boolean" && (
                                    <Switch
                                      checked={Boolean(val)}
                                      onChange={(b) => handleFieldChange(item.key, b)}
                                      disabled={!item.adminEditable || busy}
                                      checkedChildren="开启"
                                      unCheckedChildren="关闭"
                                    />
                                  )}

                                  {item.type === "string" && Boolean(item.options?.length) && (
                                    <Select
                                      value={String(val ?? "")}
                                      onChange={(next) => handleFieldChange(item.key, next)}
                                      disabled={!item.adminEditable || busy}
                                      className="w-full max-w-md"
                                      options={item.options?.map(value => ({ value, label: value === "qiniu" ? "七牛" : value === "r2" ? "Cloudflare R2" : value }))}
                                    />
                                  )}

                                  {item.type === "string" && !item.options?.length && (
                                    <Input
                                      value={String(val ?? "")}
                                      onChange={(e) => handleFieldChange(item.key, e.target.value)}
                                      disabled={!item.adminEditable || busy}
                                      className="w-full max-w-md"
                                    />
                                  )}

                                  {/* 默认值对比说明 */}
                                  <div className="text-[11px] pisa-text-tertiary flex items-center gap-2">
                                    <span>
                                      默认值:{" "}
                                      <span className="font-mono font-medium">
                                        {Array.isArray(item.defaultValue)
                                          ? `[ ${item.defaultValue.join(", ")} ]`
                                          : String(item.defaultValue)}
                                      </span>
                                      {item.unit ? ` ${item.unit}` : ""}
                                    </span>
                                    {item.min !== undefined && item.max !== undefined && (
                                      <span>(范围: {item.min} ~ {item.max})</span>
                                    )}
                                  </div>
                                </>
                              )}
                            </div>
                          </Col>

                          {/* 右侧动作 */}
                          <Col xs={24} md={4} lg={4} className="text-right">
                            <Space size="small">
                              {item.sensitive ? (
                                item.adminEditable && (
                                  <Button
                                    size="small"
                                    icon={<KeyOutlined />}
                                    onClick={() => handleOpenSecretModal(item)}
                                    disabled={busy}
                                  >
                                    修改密钥
                                  </Button>
                                )
                              ) : (
                                <>
                                  {!isDefault && item.adminEditable && (
                                    <Tooltip title="恢复为系统内置默认值">
                                      <Button
                                        size="small"
                                        type="text"
                                        icon={<UndoOutlined />}
                                        onClick={() => handleResetFieldToDefault(item)}
                                        disabled={busy}
                                        className="text-xs pisa-text-secondary hover:text-blue-500"
                                      >
                                        默认值
                                      </Button>
                                    </Tooltip>
                                  )}
                                  {isDirty && (
                                    <Tooltip title="撤销本次未保存的修改">
                                      <Button
                                        size="small"
                                        type="text"
                                        onClick={() => handleFieldChange(item.key, orig)}
                                        disabled={busy}
                                        className="text-xs text-amber-600"
                                      >
                                        撤销
                                      </Button>
                                    </Tooltip>
                                  )}
                                </>
                              )}
                            </Space>
                          </Col>
                        </Row>
                      </div>
                    );
                  })}
                </div>
              </section>
            ))}
          </div>
        )}
      </Spin>

      <Modal
        title={secretModalItem ? `修改密钥：${secretModalItem.label}` : "修改敏感密钥"}
        open={Boolean(secretModalItem)}
        onOk={() => void handleSaveSecret()}
        onCancel={closeSecret}
        width={MODAL_WIDTH.sm}
        maskClosable={!savingSecret}
        keyboard={!savingSecret}
        closable={!savingSecret}
        cancelButtonProps={{ disabled: savingSecret }}
        confirmLoading={savingSecret}
        okText="确认更新"
        cancelText="取消"
        destroyOnClose
      >
        <div className="space-y-3 py-2">
          {secretError && <Alert type="error" showIcon message={secretError} />}
          <div className="font-mono text-xs pisa-text-secondary">{secretModalItem?.key}</div>
          {secretModalItem?.description && (
            <p className="text-xs pisa-text-secondary">{secretModalItem.description}</p>
          )}
          <Input.Password
            value={secretInputValue}
            onChange={(e) => patch({ secretInputValue: e.target.value, secretError: undefined })}
            disabled={savingSecret}
            placeholder="请输入新的密钥明文值"
            autoComplete="new-password"
          />
        </div>
      </Modal>
    </div>
  );
}
