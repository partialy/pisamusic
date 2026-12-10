import { useEffect, useState } from "react";
import { Alert, Button, Modal, Skeleton } from "antd";
import { getCredentialRefreshTask, saveCredentialRefreshTask, type CredentialRefreshTask } from "../../api/musicCredentials";
import type { TaskRow } from "../../api/scheduledTasks";
import ScheduledTaskDetailDrawer from "../scheduledTasks/ScheduledTaskDetailDrawer";
import ScheduledTaskEditModal, { scheduleDraft, schedulePayload, type ScheduleDraft } from "../scheduledTasks/ScheduledTaskEditModal";
import { RefreshHourCopyButtons, formatRefreshInterval } from "../scheduledTasks/CredentialRefreshScheduleFields";

const failure = (error: unknown) => error instanceof Error ? error.message : "操作任务失败";

export default function CredentialRefreshTaskDialog({ credentialId, onClose }: { credentialId: string; onClose: () => void }) {
  const [lookup, setLookup] = useState<CredentialRefreshTask>();
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const [reload, setReload] = useState(0);
  const [saving, setSaving] = useState(false);
  const [edit, setEdit] = useState<{ row: TaskRow; draft: ScheduleDraft }>();

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    void getCredentialRefreshTask(credentialId, controller.signal).then(data => {
      if (!controller.signal.aborted) setLookup(data);
    }).catch((reason: unknown) => {
      if (!controller.signal.aborted) setError(failure(reason));
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [credentialId, reload]);

  async function save(payload: unknown, creating = false) {
    if (saving) return;
    setSaving(true);
    setError("");
    try {
      const task = await saveCredentialRefreshTask(credentialId, payload);
      setLookup(value => value && { ...value, task });
      setEdit(undefined);
    } catch (reason) {
      const current = creating ? await getCredentialRefreshTask(credentialId).catch(() => undefined) : undefined;
      if (current?.task) setLookup(current);
      else setError(failure(reason));
    } finally { setSaving(false); }
  }

  if (!lookup?.task) {
    const defaults = lookup?.defaults;
    return <Modal open centered title="凭证任务" onCancel={onClose} okText={lookup ? "创建" : "重试"} cancelText="取消"
      confirmLoading={saving} maskClosable={!saving} closable={!saving} keyboard={!saving}
      okButtonProps={{ disabled: loading }} onOk={() => lookup ? void save({ revision: null }, true) : setReload(value => value + 1)}>
      {error && <Alert type="error" showIcon message={error} className="!mb-3" />}
      {loading ? <Skeleton active paragraph={{ rows: 2 }} title={false} /> : lookup && <>
        <p>该凭证没有关联任务，是否立即创建？</p>
        <p>{defaults?.schedule_type === "random"
          ? "默认随机间隔 " + formatRefreshInterval(defaults.min_interval_ms) + "～" + formatRefreshInterval(defaults.max_interval_ms) + "。"
          : "默认固定间隔 " + formatRefreshInterval(defaults?.interval_ms) + "。"}
          {!lookup.credentialEnabled && "账号当前已停用，任务将以暂停状态创建。"}</p>
        <RefreshHourCopyButtons />
      </>}
    </Modal>;
  }

  const task = lookup.task;
  return <>
    <ScheduledTaskDetailDrawer key={task.id + ":" + task.revision} id={task.id} onClose={onClose}
      taskActions={row => <>
        <Button disabled={saving || row.status === "running"} onClick={() => { setError(""); setEdit({ row, draft: scheduleDraft(row) }); }}>编辑</Button>
        <Button loading={saving && !edit} disabled={row.status === "running" || !row.enabled && !lookup.credentialEnabled}
          onClick={() => void save({ taskId: row.id, revision: row.revision, enabled: !row.enabled })}>{row.enabled ? "暂停" : "恢复"}</Button>
      </>} actionError={edit ? undefined : error} />
    {edit && <ScheduledTaskEditModal row={edit.row} draft={edit.draft} saving={saving} error={error}
      onChange={draft => setEdit({ ...edit, draft })} onClose={() => { setEdit(undefined); setError(""); }}
      onSubmit={draft => void save({ ...schedulePayload(edit.row, draft), taskId: edit.row.id })} />}
  </>;
}
