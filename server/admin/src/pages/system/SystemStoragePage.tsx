import { useCallback, useEffect } from "react";
import { Alert, Button, Empty, InputNumber, Select, Skeleton, Tag, message } from "antd";
import { FolderOpenOutlined, ReloadOutlined } from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { fetchRuntimeConfig, updateRuntimeConfig } from "../../api/client";
import { isStorageSetting, STORAGE_SECTIONS, type StorageSection } from "../../constants/storageSettings";
import { useAdminConfigSection } from "../../hooks/useAdminConfigSection";
import { useAdminWorkspaceStore } from "../../hooks/useAdminWorkspaceStore";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import type { RuntimeConfigItem, RuntimeConfigResponse } from "../../types/runtimeConfig";

const PROVIDERS = [{ value: "qiniu", label: "七牛云" }, { value: "r2", label: "Cloudflare R2" }];
type Value = string | number | null;
type Setting = RuntimeConfigItem & { current: Value };
type State = {
  settings?: Record<string, Setting>;
  draft: Record<string, Value>;
  loading: boolean;
  saving?: StorageSection["id"];
  error?: string;
};

function readSettings({ items, snapshot }: RuntimeConfigResponse): Record<string, Setting> {
  return Object.fromEntries(items.filter(({ key, sensitive }) => isStorageSetting(key) && !sensitive).map((item) => {
    const value: unknown = snapshot[item.key] ?? item.value;
    const current = typeof value === "number" || typeof value === "string" ? value : null;
    return [item.key, { ...item, current }];
  }));
}

function validate(setting: Setting, value: Value | undefined): string | undefined {
  if (setting.type === "string") {
    return PROVIDERS.some((provider) => provider.value === value) && (!setting.options || setting.options.includes(String(value)))
      ? undefined : "请选择可用的存储供应商";
  }
  if (typeof value !== "number" || !Number.isInteger(value)) return "请输入整数";
  if (setting.min !== undefined && value < setting.min) return `最小值为 ${setting.min.toLocaleString("zh-CN")}`;
  if (setting.max !== undefined && value > setting.max) return `最大值为 ${setting.max.toLocaleString("zh-CN")}`;
}

export default function SystemStoragePage() {
  const navigate = useNavigate();
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<State>("systemStorage", { draft: {}, loading: false });
  const { settings, draft, loading, saving, error } = snapshot;
  const dirty = Object.keys(draft).length > 0;
  useAdminConfigSection(Boolean(settings));

  const applyDraft = useCallback((patch: Partial<State> & { draft: State["draft"] }) => {
    if (!update(patch)) return false;
    setTabDirty("systemStorage", Object.keys(patch.draft).length > 0);
    return true;
  }, [setTabDirty, update]);

  const refresh = useCallback(async () => {
    const current = read();
    if (current.loading || current.saving) return;
    update({ loading: true, error: undefined });
    try {
      applyDraft({ settings: readSettings(await fetchRuntimeConfig()), draft: {} });
    } catch (reason) {
      update({ error: reason instanceof Error ? reason.message : "读取对象存储配置失败" });
    } finally {
      update({ loading: false });
    }
  }, [applyDraft, read, update]);

  useEffect(() => {
    if (Object.keys(read().draft).length === 0) void refresh();
    registerPageActions({ refresh });
    return () => registerPageActions(null);
  }, [read, refresh, registerPageActions]);

  function change(key: string, value: Value) {
    const current = read();
    const field = current.settings?.[key];
    if (current.loading || current.saving || !field?.adminEditable) return;
    const draft = { ...current.draft };
    if (value === field.current) delete draft[key];
    else draft[key] = value;
    applyDraft({ draft });
  }

  async function save(section: StorageSection) {
    const current = read();
    const serverSettings = current.settings;
    if (!serverSettings || current.loading || current.saving) return;
    const changes = section.fields.flatMap(({ key }) => {
      const value = current.draft[key];
      return value === undefined || !serverSettings[key]?.adminEditable ? [] : [{ key, value }];
    });
    if (!changes.length || changes.some(({ key, value }) => validate(serverSettings[key], value))) return;

    update({ saving: section.id, error: undefined });
    try {
      const settings = readSettings(await updateRuntimeConfig(changes));
      const nextDraft = { ...current.draft };
      for (const { key } of changes) delete nextDraft[key];
      for (const key of Object.keys(nextDraft)) {
        if (nextDraft[key] === settings[key]?.current) delete nextDraft[key];
      }
      if (applyDraft({ settings, draft: nextDraft })) void message.success(`${section.title}已保存`);
    } catch (reason) {
      update({ error: reason instanceof Error ? reason.message : "保存对象存储配置失败" });
    } finally {
      update({ saving: undefined });
    }
  }

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">对象存储</h1>
            {dirty && <Tag color="warning">有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">管理新上传的存储供应商、签名链接有效期和上传大小上限。已有文件按原存储位置访问。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<FolderOpenOutlined />} onClick={() => navigate("/files")}>文件管理</Button>
          <Button icon={<ReloadOutlined />} loading={loading} disabled={Boolean(saving)} onClick={refreshCurrentPage}>刷新</Button>
        </div>
      </header>
      {error && <Alert type="error" showIcon message={error} />}
      {!settings && !error && <section className="pisa-panel"><div className="pisa-panel-body"><Skeleton active /></div></section>}
      {settings && STORAGE_SECTIONS.map((section) => {
        const fields = section.fields.filter(({ key }) => settings[key]);
        const edited = fields.filter(({ key }) => draft[key] !== undefined);
        const invalid = edited.some(({ key }) => validate(settings[key], draft[key]));
        return (
          <section id={`admin-config-${section.id}`} className="pisa-panel" key={section.id}>
            <div className="pisa-panel-head">
              <h2 className="pisa-panel-title">{section.title}</h2>
              <Button type="primary" loading={saving === section.id}
                disabled={loading || Boolean(saving) || !edited.length || invalid} onClick={() => void save(section)}>
                {section.saveLabel}
              </Button>
            </div>
            <div className="pisa-panel-body divide-y">
              {!fields.length && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="当前服务端未提供这组配置" />}
              {fields.map(({ key, label, description }) => {
                const setting = settings[key];
                const editedValue = draft[key];
                const value = editedValue === undefined ? setting.current : editedValue;
                const invalid = editedValue === undefined ? undefined : validate(setting, editedValue);
                const disabled = loading || Boolean(saving) || !setting.adminEditable;
                const inputId = `storage-${key}`;
                return (
                  <div className="flex flex-col gap-2 py-3 first:pt-0 last:pb-0 sm:flex-row sm:items-start sm:justify-between sm:gap-6" key={key}>
                    <div>
                      <label htmlFor={inputId} className="text-sm font-medium pisa-text-primary">{label}</label>
                      <p id={`${inputId}-help`} className="mt-1 text-xs pisa-text-secondary">{description}</p>
                    </div>
                    <div className="w-full sm:w-56 sm:shrink-0">
                      {setting.type === "string" ? (
                        <Select id={inputId} aria-describedby={`${inputId}-help`} value={typeof value === "string" ? value : undefined} disabled={disabled}
                          options={PROVIDERS.filter(({ value }) => !setting.options || setting.options.includes(value))}
                          onChange={(next: string) => change(key, next)} className="w-full" />
                      ) : (
                        <InputNumber id={inputId} aria-describedby={`${inputId}-help`} value={typeof value === "number" ? value : null}
                          precision={0} min={setting.min} max={setting.max} suffix={setting.unit} disabled={disabled}
                          status={invalid ? "error" : undefined} onChange={(next) => change(key, next)} style={{ width: "100%" }} />
                      )}
                      {invalid && <p role="alert" className="mt-1 text-xs" style={{ color: "var(--pisa-page-danger)" }}>{invalid}</p>}
                    </div>
                  </div>
                );
              })}
            </div>
          </section>
        );
      })}
    </div>
  );
}
