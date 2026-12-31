import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Skeleton, Space, Tag, message } from "antd";
import { ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import { fetchPermissionPolicies, savePermissionVip } from "../../api/permissions";
import { VIP_PRIVILEGE_ITEMS } from "../../constants/permissions";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import type { VipAccessPolicy } from "../../types/permissions";
import { PermissionSwitchRow } from "./PermissionShared";

export default function VipPrivilegesTab() {
  const { registerPageActions } = useAdminLayout();
  const [saved, setSaved] = useState<VipAccessPolicy | null>(null);
  const [draft, setDraft] = useState<VipAccessPolicy | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchPermissionPolicies();
      setSaved(res.vip);
      setDraft(res.vip);
    } catch (err) {
      setError(err instanceof Error ? err.message : "加载 VIP 特权失败");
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
      VIP_PRIVILEGE_ITEMS.some((item) => saved[item.key] !== draft[item.key]),
  );

  const handleSave = async () => {
    if (!draft) return;
    setSaving(true);
    try {
      const { schemaVersion: _s, revision: _r, ...payload } = draft;
      const res = await savePermissionVip(payload);
      setSaved(res.vip);
      setDraft(res.vip);
      void message.success("VIP 特权已保存");
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  if (loading && !draft) {
    return (
      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <Skeleton active paragraph={{ rows: 6 }} />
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
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <Space size={8} wrap>
          <h2 className="pisa-panel-title">VIP 特权</h2>
          <span className="text-xs pisa-text-tertiary">仅对有效 VIP 实时生效，过期自动失效</span>
          {dirty ? <Tag color="warning" style={{ marginInlineEnd: 0 }}>有未保存修改</Tag> : null}
        </Space>
        <Space size={8}>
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
        </Space>
      </div>
      <div className="pisa-panel-body grid grid-cols-1 gap-3 md:grid-cols-2">
        {VIP_PRIVILEGE_ITEMS.map((item) => (
          <PermissionSwitchRow
            key={item.key}
            label={item.label}
            hint={item.hint}
            checked={draft[item.key]}
            disabled={saving}
            onChange={(checked) => setDraft((prev) => (prev ? { ...prev, [item.key]: checked } : prev))}
          />
        ))}
      </div>
    </section>
  );
}
