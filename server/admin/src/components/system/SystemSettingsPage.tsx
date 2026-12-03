import type { ReactNode } from "react";
import { Alert, Button, ConfigProvider, Skeleton, Tag } from "antd";
import { ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import type { SystemSettingsEditor } from "../../hooks/useSystemSettingsEditor";
import { useAdminConfigSection } from "../../hooks/useAdminConfigSection";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";

export function SystemConfigPanel({ section, title, children }: { section: string; title: string; children: ReactNode }) {
  return (
    <section className="pisa-panel" id={`admin-config-${section}`}>
      <div className="pisa-panel-head"><h2 className="pisa-panel-title">{title}</h2></div>
      <div className="pisa-panel-body space-y-4">{children}</div>
    </section>
  );
}

type Props<T> = {
  title: string;
  description: string;
  editor: SystemSettingsEditor<T>;
  embedded?: boolean;
  saveLabel?: string;
  onSave?: () => void;
  children: (draft: T) => ReactNode;
};

export default function SystemSettingsPage<T>({ title, description, editor, embedded = false, saveLabel = "保存配置", onSave, children }: Props<T>) {
  const { refreshCurrentPage } = useAdminLayout();
  const { draft, dirty, saving, loading, error, save } = editor;
  const ready = draft !== undefined;
  useAdminConfigSection(ready);
  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            {embedded ? <h2 className="pisa-panel-title">{title}</h2> : <h1 className="pisa-page-title">{title}</h1>}
            {dirty && <Tag color="warning">有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">{description}</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} disabled={saving} onClick={refreshCurrentPage}>
            {error && !ready ? "重试" : "刷新"}
          </Button>
          <Button type="primary" icon={<SaveOutlined />} loading={saving}
            disabled={!ready || !dirty || loading} onClick={onSave ?? (() => void save())}>
            {saveLabel}
          </Button>
        </div>
      </header>
      {error && <Alert type="error" showIcon message={error} />}
      {draft !== undefined ? (
        <ConfigProvider componentDisabled={loading || saving}>{children(draft)}</ConfigProvider>
      ) : !error && (
        <section className="pisa-panel"><div className="pisa-panel-body"><Skeleton active /></div></section>
      )}
    </div>
  );
}
