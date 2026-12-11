import RawRecordTable from "../components/table/RawRecordTable";
import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Modal, Select, Space, Tag, Tooltip, message } from "antd";
import { DeleteOutlined, EditOutlined, EyeOutlined, PauseCircleOutlined, PlayCircleOutlined, PlusOutlined, ReloadOutlined, StopOutlined, ThunderboltOutlined } from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import { controlTask, createTask, deleteTask, updateTask, getTaskDetail, getTasks, type TaskRow } from "../api/scheduledTasks";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import ScheduledTaskCreateModal, { DEFAULT_TASK_DRAFT, taskPayload, type TaskDraft } from "../components/scheduledTasks/ScheduledTaskCreateModal";
import ScheduledTaskEditModal, {scheduleDraft,schedulePayload,type ScheduleDraft} from "../components/scheduledTasks/ScheduledTaskEditModal";
import ScheduledTaskDetailDrawer, { taskStatusTag, taskTypeName, formatTaskDate } from "../components/scheduledTasks/ScheduledTaskDetailDrawer";

const PAGE_SIZE = 20;
const ROUTE_KEY = "scheduledTasks";
type Workspace = {
  page: number;
  status?: string;
  type?: string;
  edit?: {row:TaskRow;draft:ScheduleDraft;dirty:boolean;error?:string};
  revision: number;
  editor?: { draft: TaskDraft; dirty: boolean; error?: string };
  saving?: boolean;
  operation?: { id: string; command: string };
};

export default function ScheduledTasksPage() {
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>(ROUTE_KEY, { page: 1, revision: 0 });
  const { page, revision, editor, edit, status, type, saving, operation } = snapshot;
  const [modal, modalHolder] = Modal.useModal();
  const [messageApi, messageHolder] = message.useMessage();
  const [rows, setRows] = useState<TaskRow[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [detailId, setDetailId] = useState<string>();
  const reloadList = useCallback(() => { update({ revision: read().revision + 1 }); }, [read, update]);
  const setEditor = useCallback((editor?: Workspace["editor"]) => {
    if (update({ editor })) setTabDirty(ROUTE_KEY, Boolean(editor?.dirty));
  }, [update, setTabDirty]);

  const setEdit = useCallback((edit?: Workspace["edit"]) => { if(update({edit})) setTabDirty(ROUTE_KEY,Boolean(edit?.dirty)); },[update,setTabDirty]);

  useEffect(() => {
    registerPageActions({ refresh: () => {
      if (read().saving || read().operation) return;
      setEditor();
      setEdit();
      setDetailId(undefined);
      reloadList();
    } });
    return () => registerPageActions(null);
  }, [registerPageActions, read, setEditor, setEdit, reloadList]);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(undefined);
    void getTasks(page, PAGE_SIZE, status, type).then(data => {
      if (!active) return;
      const lastPage = Math.max(1, Math.ceil(data.total / PAGE_SIZE));
      if (page > lastPage) { update({ page: lastPage }); return; }
      setRows(data.list);
      setTotal(data.total);
    }).catch((error: unknown) => {
      if (!active) return;
      setRows([]);
      setTotal(0);
      setError(error instanceof Error ? error.message : "读取定时任务失败");
    }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [page, revision, status, type, update]);

  function closeEditor() {
    if (read().saving) return;
    if (!read().editor?.dirty) { setEditor(); return; }
    modal.confirm({
      title: "放弃创建任务草稿？",
      content: "未保存的任务参数将被清除。",
      okText: "放弃草稿", cancelText: "继续编辑", autoFocusButton: "cancel",
      onOk: () => setEditor(),
    });
  }

  async function submit(draft: TaskDraft) {
    if (read().saving || !read().editor || !update({ saving: true })) return;
    setEditor({ draft, dirty: true });
    try {
      await createTask(taskPayload(draft));
      setEditor();
      reloadList();
      void messageApi.success("任务已创建");
    } catch (error) {
      const current = read().editor;
      if (current) setEditor({ ...current, error: error instanceof Error ? error.message : "创建任务失败" });
    } finally {
      update({ saving: false });
    }
  }

  async function action(row: TaskRow, command: string) {
    if (read().operation || !update({ operation: { id: row.id, command } })) return;
    try {
      if (command === "delete") { await deleteTask(row); if(detailId===row.id)setDetailId(undefined); } else await controlTask(row, command);
      void messageApi.success("操作成功");
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "任务操作失败");
    } finally {
      update({ operation: undefined });
      reloadList();
    }
  }

  function closeEdit() {
    if(read().saving)return;
    if(!read().edit?.dirty){setEdit();return;}
    modal.confirm({title:"放弃编辑？",content:"未保存的修改将被清除。",okText:"放弃修改",cancelText:"继续编辑",autoFocusButton:"cancel",onOk:()=>setEdit()});
  }
  async function submitEdit(draft:ScheduleDraft){
    const current=read().edit;
    if(!current||read().saving||!update({saving:true}))return;
    setEdit({...current,draft,dirty:true,error:undefined});
    try{await updateTask(current.row.id,schedulePayload(current.row,draft));setEdit();if(detailId===current.row.id)setDetailId(undefined);reloadList();void messageApi.success("任务已更新");}
    catch(e){setEdit({...current,draft,dirty:true,error:e instanceof Error?e.message:"更新失败"});}
    finally{update({saving:false});}
  }
  async function openEdit(row:TaskRow){
    if(read().operation || !update({operation:{id:row.id,command:"edit"}}))return;
    try{
      const detail=await getTaskDetail(row.id);
      setEdit({row:detail.task,draft:scheduleDraft(detail.task,detail.probeUrl),dirty:false});
    }catch(e){void messageApi.error(e instanceof Error?e.message:"读取任务失败");}
    finally{update({operation:undefined});}
  }
  const columns: ColumnsType<TaskRow> = [
    { title: "名称", dataIndex: "name", ellipsis: true, render: (name: string) => <Tooltip title={name}><span className="font-medium">{name}</span></Tooltip> },
    { title: "类型", dataIndex: "type", width: 135, render: taskTypeName },
    { title: "状态", dataIndex: "status", width: 100, render: taskStatusTag },
    { title: "下次执行", dataIndex: "next_run_at", width: 175, render: formatTaskDate },
    { title: "上次执行", dataIndex: "last_run_at", width: 175, render: formatTaskDate },
    { title: "操作", key: "actions", width: 205, fixed: "right", render: (_, row) => {
      const terminal = ["completed", "failed", "stopped"].includes(row.status);
      const paused = row.status === "paused";
      const growth = row.type === "CREDENTIAL_GROWTH_SETTLEMENT";
      const system = growth || row.type === "CREDENTIAL_VIP_CHECK" || row.id === "credential-contribution-check";
      const busy = row.status === "running" || row.lease_until != null;
      const editable = !system && ["COOKIE_REFRESH","LINK_HEALTH_CHECK"].includes(row.type) && row.schedule_type !== "once" && (["waiting","paused","running"].includes(row.status) || (row.type==="LINK_HEALTH_CHECK" && terminal));
      const pauseCommand = paused ? "resume" : "pause";
      const pending = (command: string) => operation?.id === row.id && operation.command === command;
      const disabled = Boolean(operation) || loading;
      return <Space size={4}>
        <Tooltip title="查看详情"><Button type="link" size="small" aria-label="查看详情" icon={<EyeOutlined />} onClick={() => setDetailId(row.id)} /></Tooltip>
        {editable && <Tooltip title={busy?"任务执行中，请先暂停并等待本次执行结束":"编辑任务"}><Button type="link" size="small" aria-label="编辑任务" icon={<EditOutlined/>} loading={pending("edit")} disabled={disabled || busy || !!editor || !!edit} onClick={()=>void openEdit(row)}/></Tooltip>}
        {!terminal && <>
          <Tooltip title="立即执行"><Button type="link" size="small" aria-label="立即执行" icon={<ThunderboltOutlined />} disabled={disabled || row.status === "running" || paused} loading={pending("run")} onClick={() => void action(row, "run")} /></Tooltip>
          {!growth && <Tooltip title={paused ? "恢复" : "暂停"}><Button type="link" size="small" aria-label={paused ? "恢复任务" : "暂停任务"} icon={paused ? <PlayCircleOutlined /> : <PauseCircleOutlined />} disabled={disabled || Boolean(row.credentialBound && busy)} loading={pending(pauseCommand)} onClick={() => void action(row, pauseCommand)} /></Tooltip>}
          {!growth && !row.credentialBound && <Tooltip title="停止任务"><Button type="link" danger size="small" aria-label="停止任务" icon={<StopOutlined />} disabled={disabled} loading={pending("stop")} onClick={() => modal.confirm({ title: "停止任务？", content: "停止后无法恢复该任务。", okText: "停止任务", cancelText: "取消", okButtonProps: { danger: true }, autoFocusButton: "cancel", onOk: () => action(row, "stop") })} /></Tooltip>}
        </>}
        {!system && !row.credentialBound && <Tooltip title={busy?"任务执行中，请先停止或暂停并等待结束":"删除任务"}><Button type="link" size="small" danger aria-label="删除任务" icon={<DeleteOutlined/>} disabled={disabled || busy} loading={pending("delete")} onClick={()=>modal.confirm({title:"永久删除定时任务？",content:"将同时删除该任务的执行记录及探测报告（含关联 Cookie 刷新历史），不会删除账号、奖励或配额数据。删除后不可恢复。",okText:"确认删除",cancelText:"取消",okButtonProps:{danger:true},autoFocusButton:"cancel",onOk:()=>action(row,"delete")})}/></Tooltip>}
      </Space>;
    } },
  ];

  return <div className="pisa-page">
    {modalHolder}{messageHolder}
    <header className="pisa-page-header">
      <div><h1 className="pisa-page-title">定时任务</h1><p className="pisa-page-desc">任务由 Server 执行，重启后恢复。健康检测持续探测首次获取的同一链接。</p></div>
      <div className="pisa-page-actions">
        <Button icon={<ReloadOutlined />} loading={loading} disabled={saving || Boolean(operation)} onClick={refreshCurrentPage}>刷新</Button>
        <Button type="primary" disabled={!!edit || !!editor || !!operation} icon={<PlusOutlined />} onClick={() => setEditor({ draft: { ...DEFAULT_TASK_DRAFT }, dirty: false })}>创建任务</Button>
      </div>
    </header>
    <section className="pisa-panel">
      <div className="pisa-panel-body space-y-3">
        <div className="pisa-toolbar-filters"><Space wrap>
          <Select allowClear placeholder="全部状态" value={status} style={{width:150}} onChange={v=>update({status:v,page:1})} options={[{value:"waiting",label:"等待中"},{value:"running",label:"执行中"},{value:"paused",label:"已暂停"},{value:"completed",label:"已结束"},{value:"failed",label:"异常结束"},{value:"stopped",label:"已停止"}]}/>
          <Select allowClear placeholder="全部类型" value={type} style={{width:210}} onChange={v=>update({type:v,page:1})} options={["COOKIE_REFRESH","LINK_HEALTH_CHECK","CREDENTIAL_VIP_CHECK","CREDENTIAL_REWARD_SETTLEMENT","CREDENTIAL_GROWTH_SETTLEMENT"].map(v=>({value:v,label:taskTypeName(v)}))}/>
          <Tag>共 {total} 个任务</Tag>
        </Space></div>
        {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={reloadList}>重试</Button>} />}
        <RawRecordTable<TaskRow> rawEntity="scheduled-task" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setDetailId(r.id)}]} rowKey="id" dataSource={rows} loading={loading} bordered size="middle" columns={columns} scroll={{ x: 900 }}
          pagination={{ current: page, pageSize: PAGE_SIZE, total, showSizeChanger: false, showTotal: n => "共 " + n + " 个任务", onChange: page => update({ page }) }} />
      </div>
    </section>
    {editor && <ScheduledTaskCreateModal draft={editor.draft} saving={Boolean(saving)} error={editor.error}
      onChange={draft => setEditor({ draft, dirty: true })} onClose={closeEditor} onSubmit={submit} />}
    {edit && <ScheduledTaskEditModal row={edit.row} draft={edit.draft} saving={Boolean(saving)} error={edit.error} onChange={draft=>setEdit({...edit,draft,dirty:true})} onClose={closeEdit} onSubmit={draft=>void submitEdit(draft)}/>}
    {detailId && <ScheduledTaskDetailDrawer id={detailId} onClose={() => setDetailId(undefined)} />}
  </div>;
}
