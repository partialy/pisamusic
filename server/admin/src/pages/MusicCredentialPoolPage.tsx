import { useCallback, useEffect, useMemo, useState } from "react";
import { Alert, Button, Form, Input, InputNumber, Modal, Select, Space, Switch, Table, Tabs, Tag, Typography, message } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import {
  getPoolPolicy,
  getPoolRecords,
  recheckPoolCredential,
  retryPoolReward,
  reviewPoolSubmission,
  savePoolPolicy,
  type PoolPolicy,
  type PoolRecord,
  type PoolView,
} from "../api/musicCredentials";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import ValidationDetailDrawer from "../components/musicCredentials/ValidationDetailDrawer";
import SubmissionDiagnosticModal from "../components/musicCredentials/SubmissionDiagnosticModal";
import PoolRewardActions from "../components/musicCredentials/PoolRewardActions";
import PoolTasksPanel from "../components/musicCredentials/PoolTasksPanel";
import FireflyActivitySettingsPanel from "../components/musicCredentials/FireflyActivitySettingsPanel";
import ContributionLoginModePanel from "../components/musicCredentials/ContributionLoginModePanel";
import PoolGrowthSettingsPanel from "../components/musicCredentials/PoolGrowthSettingsPanel";

const labels: Record<string, string> = {
  approved: "已通过",
  pending: "待审核",
  rejected: "已拒绝",
  withdrawn: "已撤回",
  passed: "校验通过",
  no_vip: "未开通会员",
  expired: "已过期",
  error_20028: "20028 异常",
  unknown: "待确认",
  started: "开始校验",
  granted: "已发放",
  zero: "无需发放",
  failed: "发放失败",
  skipped: "已跳过",
  submit: "投稿",
  precheck: "预查",
  scheduled: "定时复检",
  manual_review: "人工审核",
  manual_recheck: "人工复检",
  admin_20028: "人工 20028 禁用",
  admin_20028_restore: "人工 20028 解除禁用",
  runtime_20028: "取链 20028 触发",
  runtime_invalid: "取链失效禁用",
  appeal_20028: "投稿者申诉",
};
const tabStatusOptions: Record<string, Array<{ value: string; label: string }>> = {
  submissions: [
    { value: "pending", label: "待审核" },
    { value: "approved", label: "已通过" },
    { value: "rejected", label: "已拒绝" },
    { value: "withdrawn", label: "已撤回" },
    { value: "no_vip", label: "未开通会员" },
    { value: "expired", label: "已过期" },
  ],
  "validation-logs": [
    { value: "passed", label: "校验通过" },
    { value: "no_vip", label: "未开通会员" },
    { value: "expired", label: "已过期" },
    { value: "error_20028", label: "20028 异常" },
    { value: "unknown", label: "待确认" },
    { value: "approved", label: "审核通过" },
    { value: "rejected", label: "审核拒绝" },
    { value: "started", label: "开始校验" },
  ],
  "reward-logs": [
    { value: "granted", label: "已发放" },
    { value: "zero", label: "无需发放" },
    { value: "failed", label: "发放失败" },
    { value: "skipped", label: "已跳过" },
  ],
};
const triggerOptions = [
  { value: "submit", label: "投稿" },
  { value: "precheck", label: "预查" },
  { value: "scheduled", label: "定时复检" },
  { value: "manual_review", label: "人工审核" },
  { value: "manual_recheck", label: "人工复检" },
  { value: "admin_20028", label: "人工 20028 禁用" },
  { value: "admin_20028_restore", label: "人工 20028 解除禁用" },
  { value: "runtime_20028", label: "取链 20028 触发" },
  { value: "runtime_invalid", label: "取链失效禁用" },
  { value: "appeal_20028", label: "投稿者申诉" },
];
const sources = [
  { value: "kg-lite", label: "KL" },
  { value: "kg", label: "酷狗音乐" },
  { value: "wy", label: "网易云音乐" },
  { value: "qq", label: "QQ 音乐" },
];
const time = (v?: number) => v ? new Date(v).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false }) : "—";
const viewTabs = [
  { key: "submissions", label: "投稿审核" },
  { key: "validation-logs", label: "校验日志" },
  { key: "reward-logs", label: "发放记录" },
  { key: "contributors", label: "贡献者" },
  { key: "growth", label: "成长值配置" },
  { key: "tasks", label: "任务记录" },
];

export default function MusicCredentialPoolPage() {
  const { registerPageActions } = useAdminLayout();
  const [form] = Form.useForm<PoolPolicy>();
  const [reviewForm] = Form.useForm<{ reason: string }>();
  const [policy, setPolicy] = useState<PoolPolicy>();
  const [tab, setTab] = useState("activity");
  const [rows, setRows] = useState<PoolRecord[]>([]);
  const [page, setPage] = useState(1);
  const [peopleSort,setPeopleSort]=useState("growth:desc");
  const [total, setTotal] = useState(0);
  const [user, setUser] = useState("");
  const [source, setSource] = useState<string>();
  const [status, setStatus] = useState<string>();
  const [trigger, setTrigger] = useState<string>();
  const [day, setDay] = useState("");
  const [loading, setLoading] = useState(false);
  const [review, setReview] = useState<{ row: PoolRecord; decision: "approved" | "rejected" }>();
  const [checkingSubmission, setCheckingSubmission] = useState<string>();
  const [detailLogId, setDetailLogId] = useState<string>();
  const [version, setVersion] = useState(0);
  const reload = useCallback(() => setVersion((v) => v + 1), []);

  useEffect(() => {
    registerPageActions({ refresh: reload });
    return () => registerPageActions(null);
  }, [registerPageActions, reload]);

  useEffect(() => {
    getPoolPolicy().then((p) => { setPolicy(p); form.setFieldsValue(p); }).catch((e) => message.error(e.message));
  }, [form]);

  useEffect(() => {
    if (tab === "activity" || tab === "policy" || tab === "tasks" || tab === "growth") return;
    let active = true;
    setLoading(true);
    const q = new URLSearchParams({ offset: String((page - 1) * 20), limit: "20" });
    if (user.trim()) q.set("userId", user.trim());
    if(tab==="contributors"){const [sort,order]=peopleSort.split(":");q.set("sort",sort);q.set("order",order);}
    if (source && tab !== "contributors") q.set("source", source);
    if (status && tab !== "contributors") q.set("status", status);
    if (trigger && tab === "validation-logs") q.set("trigger", trigger);
    if (day.trim() && tab === "reward-logs") q.set("day", day.trim());
    getPoolRecords(tab as PoolView, q)
      .then((r) => { if (active) { setRows(r.list); setTotal(r.total); } })
      .catch((e) => { if (active) message.error(e.message); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [tab, page, user, source, status, trigger, day, version, peopleSort]);

  const action = async (fn: () => Promise<unknown>) => {
    try {
      await fn();
      message.success("操作完成");
      reload();
    } catch (e) {
      message.error(e instanceof Error ? e.message : "操作失败");
    }
  };

  const columns = useMemo(() => [
    {
      title: "用户",
      width: 240,
      render: (_: unknown, r: PoolRecord) => (
        <Space direction="vertical" size={0}>
          <span className="font-medium">{r.display_name || r.username || "未知用户"}</span>
          <Typography.Text copyable={{ text: r.user_id }} className="pisa-mono text-xs pisa-text-tertiary">
            {r.user_id}
          </Typography.Text>
        </Space>
      ),
    },
    ...(tab === "contributors" ? [
      { title: "成为投稿人", dataIndex: "became_at", render: time },
      { title: "投稿账号数", dataIndex: "account_count" },
      { title: "有效账号数（最近同步）", dataIndex: "active_account_count" },
      { title: "萤火等级", dataIndex: "level", render: (v:number|null)=>v==null?"—":"Lv."+v },
      { title: "有效请求（已结算）", dataIndex: "total_request_count" },
      { title: "成长值", dataIndex: "growthValue" },
      { title: "累计奖励次数", dataIndex: "total_downloads_earned" },
    ] : [
      { title: "音源", dataIndex: "source", render: (v: string) => sources.find((s) => s.value === v)?.label ?? v },
      { title: "凭据编号", dataIndex: "credential_id", render: (v: string) => <span className="pisa-mono text-xs">{v || "—"}</span> },
      ...(tab === "reward-logs" ? [
        { title: "结算日期", dataIndex: "day_key" },
        { title: "有效调用", dataIndex: "eligible_count" },
        { title: "奖励比例", dataIndex: "ratio_bps", render: (v: number) => `${v / 100}%` },
        { title: "奖励次数", dataIndex: "amount" },
        { title: "失败原因", dataIndex: "error_code", render: (v?: string) => v || "—" },
      ] : tab === "validation-logs" ? [
        { title: "触发方式", dataIndex: "trigger_type", render: (v: string) => labels[v] ?? v },
        { title: "操作人", dataIndex: "actor", render: (v?: string) => v || "系统" },
      ] : []),
      { title: "状态", render: (_: unknown, r: PoolRecord) => <Tag>{labels[r.decision ?? r.result ?? r.status ?? ""] ?? "未知"}</Tag> },
      ...(tab !== "reward-logs" ? [{ title: "说明", dataIndex: "reason", render: (v?: string) => v || "—" }] : []),
      { title: "更新时间", render: (_: unknown, r: PoolRecord) => time(r.updated_at ?? r.created_at) },
      {
        title: "操作",
        render: (_: unknown, r: PoolRecord) => (
          <Space>
            {tab === "submissions" && r.decision === "pending" && (
              <>
                {r.id && r.source && ["kg", "kg-lite", "wy", "qq"].includes(r.source) && (
                  <Button type="link" onClick={() => setCheckingSubmission(r.id)}>手动检查</Button>
                )}
                <Button type="link" onClick={() => { reviewForm.resetFields(); setReview({ row: r, decision: "approved" }); }}>通过</Button>
                <Button danger type="link" onClick={() => { reviewForm.resetFields(); setReview({ row: r, decision: "rejected" }); }}>拒绝</Button>
              </>
            )}
            {tab === "reward-logs" && r.status === "failed" && (
              <Button type="link" onClick={() => void action(() => retryPoolReward(r.credential_id!, r.day_key!))}>重试</Button>
            )}
            {tab === "validation-logs" && r.id && (
              <Button type="link" onClick={() => setDetailLogId(r.id)}>详情</Button>
            )}
            {tab === "validation-logs" && r.credential_id && (
              <Button type="link" onClick={() => void action(() => recheckPoolCredential(r.credential_id!))}>重新校验</Button>
            )}
          </Space>
        ),
      },
    ]),
  ], [tab, reviewForm]);

  const numberField = (name: keyof PoolPolicy, label: string, min: number, max: number) => (
    <Form.Item name={name} label={label} rules={[{ required: true }]}>
      <InputNumber min={min} max={max} precision={0} />
    </Form.Item>
  );

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">萤火计划</h1>
            <Tag style={{ marginInlineEnd: 0 }}>资源与文件</Tag>
          </div>
          <p className="pisa-page-desc">入库后平时不主动校验，仅在每日配置时间点依次巡检启用账号：有效发放次数，无效通知并禁用，无法确认时等待复试；所有时间均为北京时间</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} onClick={reload}>刷新</Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <Alert type="info" showIcon message="投稿人身份独立于付费 VIP；奖励为额外下载次数。时间均为北京时间。" style={{ marginBottom: 16 }} />
          <Tabs
            activeKey={tab}
            onChange={(v) => { setTab(v); setPage(1); setStatus(undefined); setTrigger(undefined); setDay(""); setRows([]); }}
            items={[{key:"activity",label:"活动配置"},{ key: "policy", label: "运行策略" }, ...viewTabs]}
          />
          {tab === "activity" ? (
            <>
              <ContributionLoginModePanel version={version} />
              <FireflyActivitySettingsPanel version={version} />
            </>
          ) : tab === "policy" ? (
            <Form
              form={form}
              layout="vertical"
              disabled={!policy}
              onFinish={async (p) => {
                const dailyMin = p.dailyMin ?? null;
                const dailyCap = p.dailyCap ?? null;
                if (dailyMin !== null && dailyCap !== null && dailyMin > dailyCap) {
                  message.error("每账号日保底不能大于日上限");
                  return;
                }
                await action(async () => {
                  const saved = await savePoolPolicy({ ...p, dailyMin, dailyCap });
                  setPolicy(saved);
                  form.setFieldsValue(saved);
                });
              }}
            >
              <Space wrap>
                <Form.Item name="autoApprove" label="自动审核" valuePropName="checked"><Switch /></Form.Item>
                <Form.Item name="recheckEnabled" label="每日定时巡检" valuePropName="checked"><Switch /></Form.Item>
                <Form.Item name="rewardsEnabled" label="贡献奖励" valuePropName="checked"><Switch /></Form.Item>
              </Space>
              <Form.Item name="autoSources" label="自动校验音源"><Select mode="multiple" options={sources} style={{ maxWidth: 500 }} /></Form.Item>
              <Space wrap>
                <Form.Item
                  name="recheckHour"
                  label="每日巡检与发奖基准时间（小时）"
                  extra="北京时间前后 30 分钟内随机执行。设为 4 时，窗口为 03:30–04:30。0 点从当天 00:00 起算。"
                  rules={[{ required: true, message: "请输入巡检基准时间" }]}
                >
                  <InputNumber min={0} max={23} precision={0} />
                </Form.Item>
                {numberField("retryMinutes", "异常复试等待（分钟）", 1, 60)}
                {numberField("ratioBps", "奖励比例（基点，1000 = 10%）", 0, 10000)}
                <Form.Item name="dailyMin" label="每账号日保底（留空不设）"><InputNumber min={0} max={1000000000} precision={0} /></Form.Item>
                <Form.Item name="dailyCap" label="每账号日上限（留空不限）"><InputNumber min={0} max={1000000000} precision={0} /></Form.Item>
                {numberField("precheckCooldownSec", "预查/投稿冷却（秒）", 5, 600)}
                {numberField("precheckDailyLimit", "每日校验次数上限", 1, 200)}
              </Space>
              <Form.Item><Button type="primary" htmlType="submit">保存策略</Button></Form.Item>
            </Form>
          ) : tab === "growth" ? (
            <PoolGrowthSettingsPanel version={version} />
          ) : tab === "tasks" ? (
            <PoolTasksPanel />
          ) : (
            <>
              <Space wrap style={{ marginBottom: 16 }}>
                <Input.Search placeholder="用户编号" allowClear onSearch={(v) => { setUser(v); setPage(1); }} />
                {tab === "contributors" && <Select value={peopleSort} onChange={v=>{setPeopleSort(v);setPage(1);}} style={{width:180}} options={["growth","level","requests","rewards"].flatMap((v,i)=>["desc","asc"].map(order=>({value:v+":"+order,label:["成长值","等级","有效请求","累计奖励"][i]+(order==="desc"?" 降序":" 升序")})))}/>}
                {tab !== "contributors" && (
                  <>
                    <Select allowClear placeholder="音源" options={sources} value={source} onChange={(v) => { setSource(v); setPage(1); }} style={{ width: 140 }} />
                    <Select allowClear placeholder="状态" value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={tabStatusOptions[tab] ?? []} style={{ width: 150 }} />
                  </>
                )}
                {tab === "validation-logs" && (
                  <Select allowClear placeholder="触发方式" value={trigger} onChange={(v) => { setTrigger(v); setPage(1); }} options={triggerOptions} style={{ width: 140 }} />
                )}
                {tab === "reward-logs" && (
                  <Input.Search placeholder="结算日期 YYYY-MM-DD" allowClear onSearch={(v) => { setDay(v); setPage(1); }} style={{ width: 190 }} />
                )}
                <Button onClick={reload}>刷新</Button>
                {tab === "reward-logs" && <PoolRewardActions onGranted={reload} />}
              </Space>
              <Table
                size="middle"
                bordered
                rowKey={(r) => r.id ?? (r.credential_id ? `${r.credential_id}-${r.day_key}` : r.user_id)}
                loading={loading}
                columns={columns}
                dataSource={rows}
                scroll={{ x: 1120 }}
                pagination={{ current: page, total, pageSize: 20, showSizeChanger: false, onChange: setPage }}
              />
            </>
          )}
        </div>
      </section>

      <Modal open={!!review} title={review?.decision === "approved" ? "通过投稿" : "拒绝投稿"} onCancel={() => setReview(undefined)} onOk={() => reviewForm.submit()}>
        <Form form={reviewForm} onFinish={async ({ reason }) => {
          if (!review?.row.id) return;
          try {
            await reviewPoolSubmission(review.row.id, review.decision, reason);
            setReview(undefined);
            message.success("审核完成");
            reload();
          } catch (e) {
            message.error(e instanceof Error ? e.message : "审核失败");
          }
        }}>
          <Form.Item name="reason" label="审核理由" rules={[{ required: true, whitespace: true }]}><Input.TextArea maxLength={255} /></Form.Item>
        </Form>
      </Modal>
      <ValidationDetailDrawer id={detailLogId} onClose={() => setDetailLogId(undefined)} />
      {checkingSubmission && <SubmissionDiagnosticModal key={checkingSubmission} id={checkingSubmission}
        onClose={() => {setCheckingSubmission(undefined);reload();}} />}
    </div>
  );
}
