import { useEffect, useState } from "react";
import { Alert, Button, Card, Form, Input, InputNumber, Modal, Popconfirm, Radio, Select, Space, Switch, Table, Tag, Tooltip, Upload, message } from "antd";
import { DeleteOutlined, EditOutlined, EyeOutlined, HistoryOutlined, KeyOutlined, PlusOutlined, ReloadOutlined, UploadOutlined } from "@ant-design/icons";
import { adminCardClasses, MODAL_WIDTH } from "../constants/theme";
import { ModalTitle } from "../components/ui/ModalTitle";
import { createCredential, deleteCredential, getCredentials, getCredentialSettings, replaceCredentialCookie, saveCredentialSettings, updateCredential, refreshCredential,
  getCredentialCookie, getRefreshHistory, getRefreshResponse, getRefreshStatus, type RefreshTicket, type RefreshRun, type RefreshRawResponse,
  type CredentialRow, type CredentialSettings, type CredentialSource } from "../api/musicCredentials";

type Editor = { kind: "create" } | { kind: "edit" | "cookie"; row: CredentialRow };
type Fields = { name?: string; priority?: number; cookie?: string };
const statusLabels: Record<string, string> = { pending: "待验证", healthy: "正常", cooldown: "冷却中", invalid: "已失效" };
const statusColors: Record<string, string> = { pending: "default", healthy: "green", cooldown: "orange", invalid: "red" };
const refreshLabels: Record<string, string> = { waiting: "等待执行", running: "刷新中", success: "成功", failure: "失败", interrupted: "已中断", unconfirmed: "结果待确认" };
const modes = [{ label: "轮询", value: "round-robin" }, { label: "优先级", value: "priority" }];
const refreshableSources = new Set<CredentialSource>(["kg", "wy", "qq"]);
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
  const [pending, setPending] = useState<{ row: CredentialRow; ticket: RefreshTicket }>();
  const [submittingRefresh, setSubmittingRefresh] = useState<string>();
  const [refreshStates, setRefreshStates] = useState<Record<string, string>>({});
  const [history, setHistory] = useState<CredentialRow>();
  const [historyPage, setHistoryPage] = useState(1), [historyReload, setHistoryReload] = useState(0);
  const [historyRows, setHistoryRows] = useState<RefreshRun[]>([]), [historyTotal, setHistoryTotal] = useState(0), [historyLoading, setHistoryLoading] = useState(false);
  const [view, setView] = useState<{ row: CredentialRow; runId?: string }>();
  const [viewText, setViewText] = useState(""), [viewLoading, setViewLoading] = useState(false), [viewError, setViewError] = useState("");
  const [togglingId, setTogglingId] = useState<string>();
  const [deletingId, setDeletingId] = useState<string>();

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
  useEffect(() => {
    if (!pending) return;
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout>;
    const started = Date.now(), id = pending.row.id;
    const poll = async () => {
      try {
        const result = await getRefreshStatus(id, pending.ticket, controller.signal);
        if (controller.signal.aborted) return;
        setRefreshStates(old => ({ ...old, [id]: result.status }));
        if (["success", "failure", "interrupted"].includes(result.status)) {
          const reason = result.run?.reason || refreshLabels[result.status] || "刷新已结束";
          if (result.status === "success") msg.success(reason);
          else if (result.status === "failure") msg.error(reason);
          else msg.warning(reason);
          setPending(undefined); setReload(v => v + 1); setHistoryReload(v => v + 1);
          return;
        }
      } catch {
        if (controller.signal.aborted) return;
      }
      if (Date.now() - started >= 60000) {
        setRefreshStates(old => ({ ...old, [id]: "unconfirmed" }));
        msg.info("刷新尚未确认结果，请在刷新历史中继续查看");
        setPending(undefined); setHistoryReload(v => v + 1); return;
      }
      timer = setTimeout(() => void poll(), 1000);
    };
    void poll();
    return () => { controller.abort(); clearTimeout(timer); };
  }, [pending, msg]);
  useEffect(() => {
    if (!history) return;
    const controller = new AbortController();
    setHistoryLoading(true);
    getRefreshHistory(history.id, (historyPage - 1) * 20, 20, controller.signal)
      .then(data => { if (!controller.signal.aborted) { setHistoryRows(data.list); setHistoryTotal(data.total); } })
      .catch(err => { if (!controller.signal.aborted) msg.error(err instanceof Error ? err.message : "刷新历史加载失败"); })
      .finally(() => { if (!controller.signal.aborted) setHistoryLoading(false); });
    return () => controller.abort();
  }, [history, historyPage, historyReload, msg]);
  useEffect(() => {
    if (!view) { setViewText(""); setViewError(""); return; }
    const controller = new AbortController();
    setViewText(""); setViewError(""); setViewLoading(true);
    const load = view.runId
      ? getRefreshResponse(view.row.id, view.runId, controller.signal).then((r: RefreshRawResponse) => ["HTTP " + r.status, ...Object.entries(r.headers).filter(([key]) => key.toLowerCase() !== "set-cookie").map(([key,value]) => key + ": " + value), ...r.setCookies.map(value => "Set-Cookie: " + value), "", r.body, ...(r.truncated ? ["", "[响应未完整保存：超过大小限制或读取中断]"] : [])].join("\n"))
      : getCredentialCookie(view.row.id, controller.signal).then(r => r.cookie);
    load.then(value => { if (!controller.signal.aborted) setViewText(value); })
      .catch(err => { if (!controller.signal.aborted) setViewError(err instanceof Error ? err.message : "加载失败"); })
      .finally(() => { if (!controller.signal.aborted) setViewLoading(false); });
    return () => controller.abort();
  }, [view]);
  async function startRefresh(row: CredentialRow) {
    if (pending || submittingRefresh) return;
    setSubmittingRefresh(row.id);
    try {
      const ticket = await refreshCredential(row.id);
      if (!ticket.success || !ticket.taskId || !ticket.taskRevision) { msg.warning(ticket.reason); return; }
      setRefreshStates(old => ({ ...old, [row.id]: "waiting" }));
      setPending({ row, ticket }); msg.loading({ content: "刷新任务已提交，正在等待结果", duration: 2 });
      setHistoryReload(v => v + 1);
    } catch (err) { msg.error(err instanceof Error ? err.message : "提交刷新任务失败"); }
    finally { setSubmittingRefresh(undefined); }
  }
  useEffect(() => {
    if (!editor) return;
    form.resetFields();
    if (editor.kind === "create") {
      form.setFieldsValue({ name: "", priority: 0, cookie: "" });
    } else if (editor.kind === "edit") {
      form.setFieldsValue({ name: editor.row.name, priority: editor.row.priority });
    } else {
      form.setFieldsValue({ cookie: "" });
    }
  }, [editor, form]);
  function openHistory(row: CredentialRow) { setHistoryRows([]); setHistoryTotal(0); setHistoryPage(1); setHistory(row); }
  function open(next: Editor) {
    setLegacy(undefined); setLegacyName("");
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
      else if (editor.kind === "edit") await updateCredential(editor.row.id, { revision: editor.row.revision, name: values.name, enabled: Boolean(editor.row.enabled), priority: values.priority });
      else await replaceCredentialCookie(editor.row.id, { revision: editor.row.revision, cookie: values.cookie });
      msg.success("保存成功"); close(); setReload(v => v + 1);
    } catch (err) { msg.error(err instanceof Error ? err.message : "保存失败"); }
    finally { setSaving(false); }
  }
  async function toggleEnabled(row: CredentialRow, checked: boolean) {
    if (togglingId) return;
    setTogglingId(row.id);
    try {
      const updated = await updateCredential(row.id, { revision: row.revision, name: row.name, enabled: checked, priority: row.priority });
      setRows(prev => prev.map(item => item.id === row.id ? updated : item));
      msg.success(checked ? "账号已启用" : "账号已禁用");
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "切换状态失败");
      setReload(v => v + 1);
    } finally {
      setTogglingId(undefined);
    }
  }
  async function handleDelete(row: CredentialRow) {
    if (deletingId) return;
    setDeletingId(row.id);
    try {
      await deleteCredential(row.id);
      msg.success("账号已删除");
      if (rows.length === 1 && page > 1) setPage(p => p - 1);
      else setReload(v => v + 1);
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "删除失败");
    } finally {
      setDeletingId(undefined);
    }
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
          <Form.Item label="咪咕音乐账号调度"><Select options={modes} value={settings.miguMode} onChange={v => setSettings({ ...settings, miguMode: v })} /></Form.Item>
          <Form.Item label="5sing 账号调度"><Select options={modes} value={settings.fivesingMode} onChange={v => setSettings({ ...settings, fivesingMode: v })} /></Form.Item>
          <Form.Item label="千千音乐账号调度"><Select options={modes} value={settings.qianqianMode} onChange={v => setSettings({ ...settings, qianqianMode: v })} /></Form.Item>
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
        <Radio.Button value="migu">咪咕音乐</Radio.Button><Radio.Button value="fivesing">5sing</Radio.Button><Radio.Button value="qianqian">千千音乐</Radio.Button>
      </Radio.Group>
      <Alert className="mb-4" type="info" showIcon message="凭据仅用于服务端托管取链。Cookie 默认隐藏，可由管理员主动查看；用户投稿默认不启用，需手动开启。" />
      <Table<CredentialRow> rowKey="id" size="middle" bordered loading={loading} dataSource={rows} scroll={{ x: 960 }}
        pagination={{ current: page, pageSize, total, showSizeChanger: true, onChange: (p, s) => { setPage(p); setPageSize(s); } }}
        columns={[
          { title: "账号名称", dataIndex: "name" },
          { title: "启用", width: 76, align: "center", render: (_, r) => <Switch size="small" checked={Boolean(r.enabled)} loading={togglingId === r.id} disabled={!!togglingId && togglingId !== r.id} onChange={checked => void toggleEnabled(r, checked)} /> },
          { title: "状态", render: (_, r) => <Tag color={r.enabled ? statusColors[r.status] : "default"}>{r.enabled ? statusLabels[r.status] || "未知" : "已禁用"}</Tag> },
          { title: "优先级", dataIndex: "priority" }, { title: "请求次数", dataIndex: "request_count" },
          { title: "最近刷新", render: (_, r) => <Space direction="vertical" size={0}>{date(r.last_refresh_at)}{refreshStates[r.id] && <Tag color={refreshStates[r.id] === "success" ? "green" : refreshStates[r.id] === "failure" ? "red" : "default"}>{refreshLabels[refreshStates[r.id]] ?? "待确认"}</Tag>}</Space> }, { title: "最近使用", render: (_, r) => date(r.last_used_at) },
          { title: "操作", render: (_, r) => <Space size={0}>
            <Tooltip title="编辑账号"><Button type="link" size="small" icon={<EditOutlined />} onClick={() => open({ kind: "edit", row: r })} /></Tooltip>
            <Tooltip title={refreshableSources.has(r.source) ? "立即刷新" : "该音源暂不支持刷新"}><Button type="link" size="small" icon={<ReloadOutlined />} loading={pending?.row.id === r.id || submittingRefresh === r.id} disabled={!refreshableSources.has(r.source) || !r.enabled || !!pending || !!submittingRefresh} onClick={() => void startRefresh(r)} /></Tooltip>
            <Tooltip title="刷新历史"><Button type="link" size="small" icon={<HistoryOutlined />} onClick={() => openHistory(r)} /></Tooltip>
            <Tooltip title="查看 Cookie"><Button type="link" size="small" icon={<EyeOutlined />} onClick={() => setView({row: r})} /></Tooltip>
            <Tooltip title="更换 Cookie"><Button type="link" size="small" icon={<KeyOutlined />} onClick={() => open({ kind: "cookie", row: r })} /></Tooltip>
            <Popconfirm title="确定删除该账号？" description="删除后将无法恢复，关联的刷新任务也会一并清理。" okText="删除" cancelText="取消" okButtonProps={{ danger: true }} onConfirm={() => void handleDelete(r)}>
              <Tooltip title="删除账号"><Button type="link" size="small" danger icon={<DeleteOutlined />} loading={deletingId === r.id} /></Tooltip>
            </Popconfirm>
          </Space> }
        ]} />
    </Card>
    <Modal open={!!history} width={900} destroyOnClose title={history ? history.name + " · 刷新历史" : "刷新历史"} onCancel={() => setHistory(undefined)}
      footer={<Space><Button onClick={() => setHistoryReload(v => v + 1)}>重新加载</Button><Button onClick={() => setHistory(undefined)}>关闭</Button></Space>}>
      <Table<RefreshRun> size="small" rowKey="id" loading={historyLoading} dataSource={historyRows}
        pagination={{current:historyPage,pageSize:20,total:historyTotal,onChange:setHistoryPage}} columns={[
          {title:"开始时间",render:(_,r)=>date(r.started_at)},
          {title:"结束时间",render:(_,r)=>date(r.finished_at)},
          {title:"结果",render:(_,r)=><Tag color={r.outcome==="success"?"green":r.outcome==="failure"?"red":"default"}>{refreshLabels[r.outcome]??"未知"}</Tag>},
          {title:"说明",dataIndex:"reason",render:(v:string|null)=>v||"—"},
          {title:"操作",render:(_,r)=><Button type="link" size="small" disabled={!r.hasResponse} onClick={()=>history&&setView({row:history,runId:r.id})}>{r.hasResponse?"查看原始响应":"无原始响应"}</Button>},
        ]}/>
    </Modal>
    <Modal open={!!view} width={900} destroyOnClose title={view?.runId ? "刷新原始响应" : "查看 Cookie"} onCancel={() => { setView(undefined); setViewText(""); }}
      footer={<Space><Button disabled={!viewText||viewLoading} onClick={()=>void navigator.clipboard.writeText(viewText).then(()=>msg.success("已复制")).catch(()=>msg.error("复制失败，请手动复制"))}>复制</Button><Button onClick={()=>{setView(undefined);setViewText("");}}>关闭</Button></Space>}>
      {viewError ? <Alert type="error" message={viewError} showIcon/> : <Input.TextArea readOnly value={viewLoading?"加载中…":viewText} autoSize={{minRows:6,maxRows:22}} style={{fontFamily:"monospace"}}/>}
    </Modal>
    <Modal open={!!editor} width={MODAL_WIDTH.md} destroyOnClose title={<ModalTitle icon={<KeyOutlined />} title={editor?.kind === "create" ? "添加账号" : editor?.kind === "edit" ? "编辑账号" : "更换 Cookie"} />}
      okText="保存" cancelText="取消" confirmLoading={saving} onCancel={close} onOk={() => void submit()}>
      <Form form={form} layout="vertical" preserve={false}>
        {editor?.kind !== "cookie" && <>
          <Form.Item name="name" label="账号名称" rules={[{ required: true, message: "请输入账号名称" }]}><Input maxLength={128} /></Form.Item>
          <Form.Item name="priority" label="优先级" rules={[{ required: true, message: "请输入优先级" }]}><InputNumber min={0} max={100000} precision={0} className="w-full" /></Form.Item>
        </>}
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
