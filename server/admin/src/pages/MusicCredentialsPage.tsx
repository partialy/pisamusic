import { useEffect, useState } from "react";
import { Alert, Button, Card, Form, Input, InputNumber, Modal, Radio, Select, Space, Switch, Table, Tag, Tooltip, Upload, message } from "antd";
import { EditOutlined, KeyOutlined, PlusOutlined, ReloadOutlined, UploadOutlined } from "@ant-design/icons";
import { adminCardClasses, MODAL_WIDTH } from "../constants/theme";
import { ModalTitle } from "../components/ui/ModalTitle";
import { createCredential, getCredentials, getCredentialSettings, replaceCredentialCookie, saveCredentialSettings, updateCredential, refreshCredential,
  type CredentialRow, type CredentialSettings, type CredentialSource } from "../api/musicCredentials";

type Editor = { kind: "create" } | { kind: "edit" | "cookie"; row: CredentialRow };
type Fields = { name?: string; enabled?: boolean; priority?: number; cookie?: string };
const statusLabels: Record<string, string> = { pending: "待验证", healthy: "正常", cooldown: "冷却中", invalid: "已失效" };
const statusColors: Record<string, string> = { pending: "default", healthy: "green", cooldown: "orange", invalid: "red" };
const modes = [{ label: "轮询", value: "round-robin" }, { label: "优先级", value: "priority" }];
function date(value: number | null) { return value ? new Date(value).toLocaleString("zh-CN", { hour12: false }) : "—"; }

export default function MusicCredentialsPage() {
  const [source, setSource] = useState<CredentialSource>("kg");
  const [page, setPage] = useState(1), [pageSize, setPageSize] = useState(20), [total, setTotal] = useState(0);
  const [rows, setRows] = useState<CredentialRow[]>([]), [settings, setSettings] = useState<CredentialSettings>();
  const [loading, setLoading] = useState(false), [saving, setSaving] = useState(false);
  const [reload, setReload] = useState(0), [error, setError] = useState("");
  const [editor, setEditor] = useState<Editor>();
  const [legacy, setLegacy] = useState<unknown>();
  const [legacyName, setLegacyName] = useState("");
  const [form] = Form.useForm<Fields>();
  const [msg, context] = message.useMessage();

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true); setError("");
    getCredentials(source, (page - 1) * pageSize, pageSize, controller.signal)
      .then(data => { if (!controller.signal.aborted) { setRows(data.list); setTotal(data.total); } })
      .catch(err => { if (!controller.signal.aborted) setError(err instanceof Error ? err.message : "加载音源凭据失败"); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [source, page, pageSize, reload]);
  useEffect(() => {
    const controller = new AbortController();
    getCredentialSettings(controller.signal).then(data => { if (!controller.signal.aborted) setSettings(data); })
      .catch(err => { if (!controller.signal.aborted) setError(err instanceof Error ? err.message : "加载平台配置失败"); });
    return () => controller.abort();
  }, []);
  function open(next: Editor) {
    setLegacy(undefined); setLegacyName(""); form.resetFields();
    form.setFieldsValue(next.kind === "create" ? { name: "", priority: 0 } :
      { name: next.row.name, priority: next.row.priority, enabled: Boolean(next.row.enabled), cookie: "" });
    setEditor(next);
  }
  function close() { form.resetFields(); setLegacy(undefined); setLegacyName(""); setEditor(undefined); }
  async function submit() {
    if (!editor || saving) return;
    let values: Fields;
    try { values = await form.validateFields(); } catch { return; }
    setSaving(true);
    try {
      if (editor.kind === "create") await createCredential({ source, name: values.name, priority: values.priority,
        ...(legacy === undefined ? { cookie: values.cookie } : { legacy }) });
      else if (editor.kind === "edit") await updateCredential(editor.row.id, { revision: editor.row.revision, name: values.name, enabled: values.enabled, priority: values.priority });
      else await replaceCredentialCookie(editor.row.id, { revision: editor.row.revision, cookie: values.cookie });
      msg.success("保存成功"); close(); setReload(v => v + 1);
    } catch (err) { msg.error(err instanceof Error ? err.message : "保存失败"); }
    finally { setSaving(false); }
  }
  async function saveSettings() {
    if (!settings || saving) return;
    setSaving(true);
    try { setSettings(await saveCredentialSettings(settings)); msg.success("平台配置已保存"); }
    catch (err) { msg.error(err instanceof Error ? err.message : "保存平台配置失败"); }
    finally { setSaving(false); }
  }
  return <div className="space-y-4">{context}
    {error && <Alert type="error" showIcon message={error} />}
    <Card bordered={false} className={adminCardClasses} title="平台配置" extra={<Button type="primary" disabled={!settings} loading={saving} onClick={() => void saveSettings()}>保存配置</Button>}>
      {settings && <Form layout="vertical">
        <div className="grid grid-cols-1 gap-x-3 gap-y-3 md:grid-cols-3 [&_.ant-form-item]:mb-0">
          <Form.Item label="酷狗账号调度"><Select options={modes} value={settings.kgMode} onChange={v => setSettings({ ...settings, kgMode: v })} /></Form.Item>
          <Form.Item label="网易云账号调度"><Select options={modes} value={settings.wyMode} onChange={v => setSettings({ ...settings, wyMode: v })} /></Form.Item>
          <Form.Item label="QQ 音乐账号调度"><Select options={modes} value={settings.qqMode} onChange={v => setSettings({ ...settings, qqMode: v })} /></Form.Item>
          <Form.Item label="网易云系统类型"><Input value={settings.wyOs} onChange={e => setSettings({ ...settings, wyOs: e.target.value })} /></Form.Item>
          <Form.Item label="网易云客户端版本" className="md:col-span-2"><Input value={settings.wyAppver} onChange={e => setSettings({ ...settings, wyAppver: e.target.value })} /></Form.Item>
        </div>
      </Form>}
    </Card>
    <Card bordered={false} className={adminCardClasses} title="托管账号" extra={<Space>
      <Button icon={<ReloadOutlined />} onClick={() => setReload(v => v + 1)}>重新加载</Button>
      <Button type="primary" icon={<PlusOutlined />} onClick={() => open({ kind: "create" })}>添加账号</Button>
    </Space>}>
      <Radio.Group className="mb-4" value={source} onChange={e => { setSource(e.target.value); setPage(1); setRows([]); }}>
        <Radio.Button value="kg">酷狗音乐</Radio.Button><Radio.Button value="wy">网易云音乐</Radio.Button><Radio.Button value="qq">QQ 音乐</Radio.Button>
      </Radio.Group>
      <Alert className="mb-4" type="info" showIcon message="凭据仅用于服务端托管取链。Cookie 不会显示或返回，修改时需重新输入完整值。" />
      <Table<CredentialRow> rowKey="id" size="middle" bordered loading={loading} dataSource={rows} scroll={{ x: 850 }}
        pagination={{ current: page, pageSize, total, showSizeChanger: true, onChange: (p, s) => { setPage(p); setPageSize(s); } }}
        columns={[
          { title: "账号名称", dataIndex: "name" },
          { title: "状态", render: (_, r) => <Tag color={r.enabled ? statusColors[r.status] : "default"}>{r.enabled ? statusLabels[r.status] || "未知" : "已禁用"}</Tag> },
          { title: "优先级", dataIndex: "priority" }, { title: "请求次数", dataIndex: "request_count" },
          { title: "最近刷新", render: (_, r) => date(r.last_refresh_at) }, { title: "最近使用", render: (_, r) => date(r.last_used_at) },
          { title: "操作", render: (_, r) => <Space>
            <Tooltip title="编辑账号"><Button type="link" size="small" icon={<EditOutlined />} onClick={() => open({ kind: "edit", row: r })} /></Tooltip>
            <Tooltip title="立即刷新"><Button type="link" size="small" icon={<ReloadOutlined />} disabled={!r.enabled || saving} onClick={() => { setSaving(true); void refreshCredential(r.id).then(result => { result.success ? msg.success(result.reason) : msg.warning(result.reason); setReload(v => v + 1); }).catch(() => msg.error("刷新失败")).finally(() => setSaving(false)); }} /></Tooltip>
            <Tooltip title="更换 Cookie"><Button type="link" size="small" icon={<KeyOutlined />} onClick={() => open({ kind: "cookie", row: r })} /></Tooltip>
          </Space> }
        ]} />
    </Card>
    <Modal open={!!editor} width={MODAL_WIDTH.md} destroyOnClose title={<ModalTitle icon={<KeyOutlined />} title={editor?.kind === "create" ? "添加账号" : editor?.kind === "edit" ? "编辑账号" : "更换 Cookie"} />}
      okText="保存" cancelText="取消" confirmLoading={saving} onCancel={close} onOk={() => void submit()}>
      <Form form={form} layout="vertical" preserve={false}>
        {editor?.kind !== "cookie" && <>
          <Form.Item name="name" label="账号名称" rules={[{ required: true, message: "请输入账号名称" }]}><Input maxLength={128} /></Form.Item>
          <Form.Item name="priority" label="优先级" rules={[{ required: true, message: "请输入优先级" }]}><InputNumber min={0} max={100000} precision={0} className="w-full" /></Form.Item>
        </>}
        {editor?.kind === "edit" && <Form.Item name="enabled" label="启用账号" valuePropName="checked"><Switch /></Form.Item>}
        {editor?.kind !== "edit" && <>
          {editor?.kind === "create" && <Space className="mb-3"><Upload accept=".json,application/json" showUploadList={false} beforeUpload={file => {
            void file.text().then(raw => { const parsed = JSON.parse(raw); if (!Array.isArray(parsed?.cookies)) throw new Error(); setLegacy(parsed); setLegacyName(file.name); form.setFieldValue("cookie", ""); })
              .catch(() => msg.error("旧版 Cookie 文件格式无效")); return false;
          }}><Button icon={<UploadOutlined />}>导入旧版文件</Button></Upload>{legacyName && <><span>{legacyName}</span><Button type="link" onClick={() => { setLegacy(undefined); setLegacyName(""); }}>取消导入</Button></>}</Space>}
          {legacy === undefined && <Form.Item name="cookie" label="完整 Cookie" rules={[{ required: true, message: "请输入完整 Cookie" }]}><Input.TextArea rows={6} autoComplete="off" placeholder={source === "qq" ? "粘贴完整 QQ 登录 Cookie（包含 uin 和音乐密钥）" : "粘贴完整 Cookie 请求头"} /></Form.Item>}
        </>}
      </Form>
    </Modal>
  </div>;
}
