import { useEffect, useState } from "react";
import { Alert, Button, Form, Input, InputNumber, Modal, Select, Switch } from "antd";
import { getCredentials, type CredentialRow, type CredentialSource } from "../../api/musicCredentials";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";

const sources = ["kg","wy","kw","qq","soda","migu","qianqian","fivesing","bilibili","apple","jamendo","joox","cloud"];
const accountSources: CredentialSource[] = ["kg", "wy", "qq"];
export type TaskDraft = {
  name?: string;
  type: "COOKIE_REFRESH" | "LINK_HEALTH_CHECK";
  scheduleType: "fixed" | "random";
  interval?: number;
  minInterval?: number;
  maxInterval?: number;
  enabled: boolean;
  mode: "url" | "song";
  source: string;
  variant: string;
  credentialId?: string;
  url?: string;
  songId?: string;
  quality?: string;
};
export const DEFAULT_TASK_DRAFT: TaskDraft = {
  type: "COOKIE_REFRESH", scheduleType: "fixed", interval: 24, minInterval: 12, maxInterval: 24,
  enabled: true, mode: "url", source: "kg", variant: "quality",
};

export function taskPayload(draft: TaskDraft) {
  const base = { name: draft.name?.trim(), type: draft.type, enabled: draft.enabled };
  if (draft.type === "COOKIE_REFRESH") {
    return { ...base, credentialId: draft.credentialId, scheduleType: draft.scheduleType,
      ...(draft.scheduleType === "random"
        ? { minIntervalMs: Number(draft.minInterval) * 3600000, maxIntervalMs: Number(draft.maxInterval) * 3600000 }
        : { intervalMs: Number(draft.interval) * 3600000 }) };
  }
  return { ...base, source: draft.source, intervalMs: Number(draft.interval) * 1000,
    ...(draft.mode === "url" ? { url: draft.url } : { songId: draft.songId, variant: draft.variant, quality: draft.quality, credentialId: draft.credentialId }) };
}

async function fetchAccounts(source: CredentialSource, signal: AbortSignal) {
  const all: CredentialRow[] = [];
  let offset = 0;
  while (true) {
    const data = await getCredentials(source, offset, 100, signal);
    all.push(...data.list);
    if (!data.hasMore || !data.list.length) return all;
    offset += data.list.length;
  }
}

type Props = { draft: TaskDraft; saving: boolean; error?: string; onChange: (draft: TaskDraft) => void; onClose: () => void; onSubmit: (draft: TaskDraft) => Promise<void> };

export default function ScheduledTaskCreateModal({ draft, saving, error, onChange, onClose, onSubmit }: Props) {
  const [form] = Form.useForm<TaskDraft>();
  const [accounts, setAccounts] = useState<CredentialRow[]>([]);
  const [accountLoading, setAccountLoading] = useState(false);
  const [accountError, setAccountError] = useState<string>();
  const [revision, setRevision] = useState(0);
  const needsAccounts = draft.type === "COOKIE_REFRESH" || (draft.mode === "song" && accountSources.includes(draft.source as CredentialSource));

  useEffect(() => {
    if (!needsAccounts) return;
    const controller = new AbortController();
    setAccountLoading(true);
    setAccountError(undefined);
    void Promise.all(accountSources.map(source => fetchAccounts(source, controller.signal))).then(data => {
      if (!controller.signal.aborted) setAccounts(data.flat());
    }).catch(() => {
      if (!controller.signal.aborted) setAccountError("无法读取音源账号，请重试。");
    }).finally(() => { if (!controller.signal.aborted) setAccountLoading(false); });
    return () => controller.abort();
  }, [needsAccounts, revision]);

  function change(changed: Partial<TaskDraft>, values: TaskDraft) {
    const next = { ...draft, ...values, ...changed };
    if (changed.type) {
      next.interval = changed.type === "COOKIE_REFRESH" ? 24 : 60;
      next.credentialId = undefined;
    }
    if (next.type === "COOKIE_REFRESH" && changed.credentialId && changed.credentialId !== draft.credentialId) {
      const source = accounts.find(account => account.id === changed.credentialId)?.source;
      const previousSource = accounts.find(account => account.id === draft.credentialId)?.source;
      if (source && source !== previousSource) {
        next.scheduleType = source === "qq" ? "random" : "fixed";
        next.interval = 24;
        next.minInterval = source === "qq" ? 48 : 12;
        next.maxInterval = source === "qq" ? 70 : 24;
      }
    }
    if (changed.source) {
      next.credentialId = undefined;
      next.variant = changed.source === "wy" ? "level" : "quality";
      if (changed.source === "cloud") next.mode = "url";
    }
    form.setFieldsValue(next);
    onChange(next);
  }

  async function submit() {
    try {
      const values = await form.validateFields();
      await onSubmit({ ...draft, ...values });
    } catch { /* 表单校验错误由 Ant Design 展示。 */ }
  }

  const required = [{ required: true, message: "请填写此项" }];
  const accountOptions = accounts.map(a => ({ value: a.id, label: a.source.toUpperCase() + " · " + a.name }));
  return <Modal open centered width={MODAL_WIDTH.md} title="创建定时任务" onCancel={onClose} onOk={() => void submit()} okText="创建任务" cancelText="取消" confirmLoading={saving}
    maskClosable={!saving} closable={!saving} keyboard={!saving} cancelButtonProps={{ disabled: saving }}>
    <div className={MODAL_BODY_SCROLL_CLASS}>
      {error && <Alert type="error" showIcon message={error} />}
      {needsAccounts && accountError && <Alert type="error" showIcon message={accountError} action={<Button size="small" onClick={() => setRevision(v => v + 1)}>重试</Button>} />}
      <Form form={form} layout="vertical" initialValues={draft} onValuesChange={change} disabled={saving} component={false}>
        <Form.Item name="name" label="任务名称" rules={[{ required: true, whitespace: true, message: "请输入任务名称" }]}><Input maxLength={128} /></Form.Item>
        <Form.Item name="type" label="任务类型"><Select options={[{ value: "COOKIE_REFRESH", label: "Cookie 刷新" }, { value: "LINK_HEALTH_CHECK", label: "链接健康检测" }]} /></Form.Item>
        {draft.type === "COOKIE_REFRESH" ? <>
          <Form.Item name="credentialId" label="账号" rules={required}><Select loading={accountLoading} showSearch optionFilterProp="label" options={accountOptions} /></Form.Item>
          <Form.Item name="scheduleType" label="周期类型"><Select options={[{ value: "fixed", label: "固定周期" }, { value: "random", label: "随机周期" }]} /></Form.Item>
          {draft.scheduleType === "random" ? <div className="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
            <Form.Item name="minInterval" label="最小间隔（小时）" rules={required}><InputNumber min={1} max={720} precision={0} className="w-full" /></Form.Item>
            <Form.Item name="maxInterval" label="最大间隔（小时）" dependencies={["minInterval"]} rules={[...required, ({ getFieldValue }) => ({ validator: (_, value) => value == null || value >= getFieldValue("minInterval") ? Promise.resolve() : Promise.reject(new Error("最大间隔不能小于最小间隔")) })]}><InputNumber min={1} max={720} precision={0} className="w-full" /></Form.Item>
          </div> : <Form.Item name="interval" label="执行间隔（小时）" rules={required}><InputNumber min={1} max={720} precision={0} className="w-full" /></Form.Item>}
        </> : <>
          <Form.Item name="source" label="音源"><Select options={sources.map(v => ({ value: v, label: v.toUpperCase() }))} /></Form.Item>
          <Form.Item name="mode" label="链接来源"><Select options={[{ value: "url", label: "手动输入媒体 URL" }, { value: "song", label: "歌曲回源取链（仅一次）", disabled: draft.source === "cloud" }]} /></Form.Item>
          {draft.mode === "url" ? <Form.Item name="url" label="媒体链接" rules={[{ required: true, whitespace: true, message: "请输入媒体链接" }]}><Input.TextArea rows={3} maxLength={8192} /></Form.Item> : <>
            <Form.Item name="songId" label="歌曲 ID / Hash" rules={required}><Input /></Form.Item>
            <Form.Item name="variant" label="音质参数"><Select options={(draft.source === "wy" ? ["level", "br"] : ["quality"]).map(v => ({ value: v, label: v }))} /></Form.Item>
            <Form.Item name="quality" label="音质值"><Input placeholder="例如 flac、lossless 或 320000" /></Form.Item>
            {accountSources.includes(draft.source as CredentialSource) && <Form.Item name="credentialId" label="指定账号（可选）"><Select loading={accountLoading} allowClear options={accounts.filter(a => a.source === draft.source && a.enabled).map(a => ({ value: a.id, label: a.name }))} /></Form.Item>}
          </>}
          <Form.Item name="interval" label="检测间隔（秒）" rules={required}><InputNumber min={5} max={86400} precision={0} className="w-full" /></Form.Item>
        </>}
        <Form.Item name="enabled" label="启用" valuePropName="checked"><Switch /></Form.Item>
      </Form>
    </div>
  </Modal>;
}
