import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Skeleton, Space, Switch, message } from "antd";
import { ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import { fetchPermissionPolicies, savePermissionDefaults } from "../../api/permissions";
import { FEATURE_PERMISSION_ITEMS, PAGE_PERMISSION_ITEMS } from "../../constants/permissions";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import type { AccessPolicyDefaults, PermissionModuleKey } from "../../types/permissions";

function SwitchRow({
  label,
  hint,
  checked,
  disabled,
  onChange,
}: {
  label: string;
  hint?: string;
  checked: boolean;
  disabled?: boolean;
  onChange: (checked: boolean) => void;
}) {
  return (
    <div className="flex items-center justify-between gap-4 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3.5 py-2.5">
      <div className="min-w-0">
        <div className="text-sm font-medium pisa-text-primary">{label}</div>
        {hint ? <div className="mt-0.5 text-xs pisa-text-tertiary">{hint}</div> : null}
      </div>
      <Switch
        checked={checked}
        disabled={disabled}
        checkedChildren="开"
        unCheckedChildren="关"
        onChange={onChange}
      />
    </div>
  );
}

export default function DefaultPermissionsTab() {
  const { registerPageActions } = useAdminLayout();
  const [saved, setSaved] = useState<AccessPolicyDefaults | null>(null);
  const [draft, setDraft] = useState<AccessPolicyDefaults | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchPermissionPolicies();
      setSaved(res.defaults);
      setDraft(res.defaults);
    } catch (err) {
      setError(err instanceof Error ? err.message : "加载基础默认权限失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    registerPageActions({ refresh: load });
    return () => registerPageActions(null);
  }, [load, registerPageActions]);

  const dirty = Boolean(
    saved &&
      draft &&
      (JSON.stringify(saved.core) !== JSON.stringify(draft.core) ||
        JSON.stringify(saved.modules) !== JSON.stringify(draft.modules)),
  );

  const handleSave = async () => {
    if (!draft) return;
    setSaving(true);
    try {
      const res = await savePermissionDefaults({ core: draft.core, modules: draft.modules });
      setSaved(res.defaults);
      setDraft(res.defaults);
      void message.success("基础默认权限已保存");
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  const setCore = (key: keyof AccessPolicyDefaults["core"], value: boolean) => {
    setDraft((prev) => (prev ? { ...prev, core: { ...prev.core, [key]: value } } : prev));
  };

  const setModule = (key: PermissionModuleKey, value: boolean) => {
    setDraft((prev) => (prev ? { ...prev, modules: { ...prev.modules, [key]: value } } : prev));
  };

  if (loading && !draft) {
    return (
      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <Skeleton active paragraph={{ rows: 8 }} />
        </div>
      </section>
    );
  }

  if (error && !draft) {
    return (
      <Alert
        type="error"
        showIcon
        message={error}
        action={<Button size="small" onClick={() => void load()}>重试</Button>}
      />
    );
  }

  if (!draft) return null;

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-end gap-2">
        <Button icon={<ReloadOutlined />} loading={loading} disabled={saving} onClick={() => void load()}>
          刷新
        </Button>
        <Button
          type="primary"
          icon={<SaveOutlined />}
          loading={saving}
          disabled={!dirty}
          onClick={() => void handleSave()}
        >
          保存
        </Button>
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">播放与下载</h2>
        </div>
        <div className="pisa-panel-body grid grid-cols-1 gap-3 md:grid-cols-3">
          <SwitchRow
            label="允许播放"
            checked={draft.core.play}
            disabled={saving}
            onChange={(v) => setCore("play", v)}
          />
          <SwitchRow
            label="允许下载"
            checked={draft.core.download}
            disabled={saving}
            onChange={(v) => setCore("download", v)}
          />
          <SwitchRow
            label="非 VIP 允许自由选择播放音质"
            hint="关闭后路由至最低音质"
            checked={draft.core.nonVipFreePlaybackQuality}
            disabled={saving}
            onChange={(v) => setCore("nonVipFreePlaybackQuality", v)}
          />
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <Space size={8}>
            <h2 className="pisa-panel-title">原生页面</h2>
            <span className="text-xs pisa-text-tertiary">关闭后隐藏入口</span>
          </Space>
        </div>
        <div className="pisa-panel-body grid grid-cols-1 gap-3 md:grid-cols-2">
          {PAGE_PERMISSION_ITEMS.map((item) => (
            <SwitchRow
              key={item.key}
              label={item.label}
              hint={item.hint}
              checked={draft.modules[item.key]}
              disabled={saving}
              onChange={(v) => setModule(item.key, v)}
            />
          ))}
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <Space size={8}>
            <h2 className="pisa-panel-title">原生功能</h2>
            <span className="text-xs pisa-text-tertiary">关闭后保留入口，触发提示暂未开放</span>
          </Space>
        </div>
        <div className="pisa-panel-body grid grid-cols-1 gap-3 md:grid-cols-2">
          {FEATURE_PERMISSION_ITEMS.map((item) => (
            <SwitchRow
              key={item.key}
              label={item.label}
              hint={item.hint}
              checked={draft.modules[item.key]}
              disabled={saving}
              onChange={(v) => setModule(item.key, v)}
            />
          ))}
        </div>
      </section>
    </div>
  );
}
