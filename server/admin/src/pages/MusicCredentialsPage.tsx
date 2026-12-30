import { useCallback, useEffect, useState } from "react";
import CredentialRefreshTaskDialog from "../components/musicCredentials/CredentialRefreshTaskDialog";
import CredentialTransferDialog from "../components/musicCredentials/CredentialTransferDialog";
import {
  Alert,
  Button,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Segmented,
  Select,
  Skeleton,
  Space,
  Switch,
  Tag,
  Tooltip,
  Upload,
  message,
} from "antd";
import {
  BugOutlined,
  CodeOutlined,
  CopyOutlined,
  DeleteOutlined,
  DownloadOutlined,
  EditOutlined,
  ExperimentOutlined,
  EyeOutlined,
  HistoryOutlined,
  KeyOutlined,
  PlusOutlined,
  ReloadOutlined,
  SafetyCertificateOutlined,
  SaveOutlined,
  ScheduleOutlined,
  UploadOutlined,
} from "@ant-design/icons";
import { MODAL_WIDTH } from "../constants/theme";
import RawRecordTable from "../components/table/RawRecordTable";
import { ModalTitle } from "../components/ui/ModalTitle";
import { CredentialDiagnosticModal } from "../components/modals/CredentialDiagnosticModal";
import { Credential20028Modal } from "../components/modals/Credential20028Modal";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import {
  backfillCredentialRefreshTasks,
  CREDENTIAL_TRANSFER_LIMIT,
  createCredential,
  deleteCredential,
  getCredentialCookie,
  getCredentialSettings,
  getCredentials,
  getRefreshHistory,
  getRefreshResponse,
  getRefreshStatus,
  recheckPoolCredential,
  refreshCredential,
  replaceCredentialCookie,
  saveCredentialSettings,
  updateCredential,
  type CredentialRow,
  type CredentialFilters,
  type CredentialSettings,
  type CredentialSource,
  type RefreshRawResponse,
  type RefreshRun,
  type RefreshTicket,
} from "../api/musicCredentials";
import { buildCredentialContributionColumns } from "../components/musicCredentials/credentialContributionColumns";
import DiagnosticSnapshotPanel from "../components/musicCredentials/DiagnosticSnapshotPanel";

import CredentialLoginPanel from "../components/musicCredentials/CredentialLoginPanel";

type Editor = { kind: "create" } | { kind: "edit" | "cookie"; row: CredentialRow };
type Fields = { name?: string; priority?: number; cookie?: string };

type MusicCredentialsTabState = {
  source: CredentialSource;
  filters: CredentialFilters;
  page: number;
  pageSize: number;
};

const SOURCE_OPTIONS: Array<{ label: string; value: CredentialSource }> = [
  { label: "酷狗音乐", value: "kg" },
  { label: "酷狗概念版", value: "kg-lite" },
  { label: "网易云音乐", value: "wy" },
  { label: "QQ 音乐", value: "qq" },
  { label: "咪咕音乐", value: "migu" },
  { label: "5sing", value: "fivesing" },
  { label: "千千音乐", value: "qianqian" },
];

const statusLabels: Record<string, string> = {
  pending: "待验证",
  healthy: "正常",
  cooldown: "冷却中",
  invalid: "已失效",
};
const statusColors: Record<string, string> = {
  pending: "default",
  healthy: "success",
  cooldown: "warning",
  invalid: "error",
};
const refreshLabels: Record<string, string> = {
  waiting: "等待执行",
  running: "刷新中",
  success: "成功",
  failure: "失败",
  interrupted: "已中断",
  unconfirmed: "结果待确认",
};
const modes = [
  { label: "轮询", value: "round-robin" },
  { label: "优先级", value: "priority" },
];
const refreshableSources = new Set<CredentialSource>(["kg", "kg-lite", "wy", "qq"]);
const kg20028Sources = new Set<CredentialSource>(["kg", "kg-lite"]);
const DEFAULT_KG_20028_HASH = "93C00897311A513D098463BBE68AA8AC";

function parseConfigured20028Hashes(raw?: string): string[] {
  const parts = (raw ?? "")
    .split(/[\s,，]+/)
    .map((s) => s.trim().toUpperCase())
    .filter((s) => /^[A-F0-9]{32}$/.test(s));
  return parts.length ? [...new Set(parts)] : [DEFAULT_KG_20028_HASH];
}

function canExportCredential(row: CredentialRow) {
  return !row.submitted_by_user_id || (row.contribution?.reviewStatus === "approved" && row.contribution.withdrawnAt == null);
}

function formatDateTime(value: number | null) {
  return value ? new Date(value).toLocaleString("zh-CN", { hour12: false }) : "—";
}

export default function MusicCredentialsPage() {
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<MusicCredentialsTabState>("musicCredentials");

  const [source, setSource] = useState<CredentialSource>(() => savedState?.source ?? "kg");
  const [filters, setFilters] = useState<CredentialFilters>(() => savedState?.filters ?? {});
  const [keywordInput, setKeywordInput] = useState(() => savedState?.filters?.keyword ?? "");
  const [authorizationSummary,setAuthorizationSummary]=useState<Array<{loginMode:string;total:number;confirmedInvalid:number;verified:number;refreshSuccess:number;refreshFailure:number}>>([]);
  const [recheckingId, setRecheckingId] = useState<string>();
  const [page, setPage] = useState(() => savedState?.page ?? 1);
  const [pageSize, setPageSize] = useState(() => savedState?.pageSize ?? 20);
  const [total, setTotal] = useState(0);
  const [rows, setRows] = useState<CredentialRow[]>([]);
  const [selectedCredentialIds, setSelectedCredentialIds] = useState<string[]>([]);
  const [transfer, setTransfer] = useState<{ mode: "import" } | {
    mode: "export"; rows: Array<Pick<CredentialRow, "id" | "name">>;
  }>();
  const selectedCredentials = rows.filter(row => canExportCredential(row) && selectedCredentialIds.includes(row.id));
  const [settings, setSettings] = useState<CredentialSettings>();
  const [settingsLoading, setSettingsLoading] = useState(true);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [reload, setReload] = useState(0);
  const [error, setError] = useState("");
  const [editor, setEditor] = useState<Editor>();
  const [legacy, setLegacy] = useState<unknown>();
  const [legacyName, setLegacyName] = useState("");
  const [form] = Form.useForm<Fields>();
  const [msg, context] = message.useMessage();
  const [pending, setPending] = useState<{ row: CredentialRow; ticket: RefreshTicket }>();
  const [submittingRefresh, setSubmittingRefresh] = useState<string>();
  const [refreshStates, setRefreshStates] = useState<Record<string, string>>({});
  const [history, setHistory] = useState<CredentialRow>();
  const [historyPage, setHistoryPage] = useState(1);
  const [historyReload, setHistoryReload] = useState(0);
  const [historyRows, setHistoryRows] = useState<RefreshRun[]>([]);
  const [historyTotal, setHistoryTotal] = useState(0);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [view, setView] = useState<{ row: CredentialRow; runId?: string }>();
  const [viewText, setViewText] = useState("");
  const [viewLoading, setViewLoading] = useState(false);
  const [viewError, setViewError] = useState("");
  const [togglingId, setTogglingId] = useState<string>();
  const [deletingId, setDeletingId] = useState<string>();
  const [diagnostic, setDiagnostic] = useState<CredentialRow>();
  const [snapshotTarget, setSnapshotTarget] = useState<CredentialRow>();
  const [check20028Target, setCheck20028Target] = useState<CredentialRow>();
  const [refreshTaskId, setRefreshTaskId] = useState<string>();
  const [creatingTasks, setCreatingTasks] = useState(false);

  useEffect(() => {
    setTabState<MusicCredentialsTabState>("musicCredentials", {
      source,
      filters,
      page,
      pageSize,
    });
  }, [filters, page, pageSize, setTabState, source]);

  const updateFilters = (changes: Partial<CredentialFilters>) => {
    setFilters(current => ({ ...current, ...changes }));
    setPage(1);
    setRows([]);
  };

  const triggerReload = useCallback(() => {
    setReload((v) => v + 1);
  }, []);

  async function createMissingTasks() {
    if (creatingTasks) return;
    setCreatingTasks(true);
    let cursor: string | undefined;
    const totals = { created: 0, invalid: 0, unavailable: 0, unsupported: 0, skipped: 0 };
    try {
      do {
        const batch = await backfillCredentialRefreshTasks(cursor);
        totals.created += batch.created;
        totals.invalid += batch.invalid;
        totals.unavailable += batch.unavailable;
        totals.unsupported += batch.unsupported;
        totals.skipped += batch.skipped;
        cursor = batch.nextCursor ?? undefined;
      } while (cursor !== undefined);
      if (totals.created + totals.invalid + totals.unavailable + totals.unsupported + totals.skipped === 0) {
        msg.info("没有缺少刷新任务的待检测凭据");
      } else {
        const result = [
          `已创建 ${totals.created} 项`,
          totals.invalid ? `登录失效 ${totals.invalid} 项` : "",
          totals.unavailable ? `暂无法确认 ${totals.unavailable} 项` : "",
          totals.unsupported ? `暂不支持刷新 ${totals.unsupported} 项` : "",
          totals.skipped ? `检测期间账号或任务状态已变化 ${totals.skipped} 项` : "",
        ].filter(Boolean).join("，");
        if (totals.unavailable || totals.invalid || totals.unsupported) msg.warning(result);
        else msg.success(result);
      }
    } catch (err) {
      msg.error(`批量创建未完成，已确认创建 ${totals.created} 项。${err instanceof Error ? err.message : "请重试"}`);
    } finally {
      triggerReload();
      setCreatingTasks(false);
    }
  }

  useEffect(() => {
    registerPageActions({ refresh: triggerReload });
    return () => registerPageActions(null);
  }, [registerPageActions, triggerReload]);

  useEffect(() => {
    setSelectedCredentialIds([]);
  }, [source, filters, page, pageSize]);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    getCredentials(source, (page - 1) * pageSize, pageSize, controller.signal, filters)
      .then((data) => {
        if (!controller.signal.aborted) {
          setRows(data.list);
          setTotal(data.total);
          setAuthorizationSummary(data.authorizationSummary??[]);
        }
      })
      .catch((err) => {
        if (!controller.signal.aborted)
          setError(err instanceof Error ? err.message : "加载音源凭据失败");
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [source, filters, page, pageSize, reload]);

  useEffect(() => {
    const controller = new AbortController();
    setSettingsLoading(true);
    getCredentialSettings(controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) setSettings(data);
      })
      .catch((err) => {
        if (!controller.signal.aborted)
          setError(err instanceof Error ? err.message : "加载平台配置失败");
      })
      .finally(() => {
        if (!controller.signal.aborted) setSettingsLoading(false);
      });
    return () => controller.abort();
  }, [reload]);

  useEffect(() => {
    if (!pending) return;
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout>;
    const started = Date.now();
    const id = pending.row.id;
    const poll = async () => {
      try {
        const result = await getRefreshStatus(id, pending.ticket, controller.signal);
        if (controller.signal.aborted) return;
        setRefreshStates((old) => ({ ...old, [id]: result.status }));
        if (["success", "failure", "interrupted"].includes(result.status)) {
          const reason =
            result.run?.reason || refreshLabels[result.status] || "刷新已结束";
          if (result.status === "success") msg.success(reason);
          else if (result.status === "failure") msg.error(reason);
          else msg.warning(reason);
          setPending(undefined);
          setReload((v) => v + 1);
          setHistoryReload((v) => v + 1);
          return;
        }
      } catch {
        if (controller.signal.aborted) return;
      }
      if (Date.now() - started >= 60000) {
        setRefreshStates((old) => ({ ...old, [id]: "unconfirmed" }));
        msg.info("刷新尚未确认结果，请在刷新历史中继续查看");
        setPending(undefined);
        setHistoryReload((v) => v + 1);
        return;
      }
      timer = setTimeout(() => void poll(), 1000);
    };
    void poll();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [pending, msg]);

  useEffect(() => {
    if (!history) return;
    const controller = new AbortController();
    setHistoryLoading(true);
    getRefreshHistory(history.id, (historyPage - 1) * 20, 20, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setHistoryRows(data.list);
          setHistoryTotal(data.total);
        }
      })
      .catch((err) => {
        if (!controller.signal.aborted)
          msg.error(err instanceof Error ? err.message : "刷新历史加载失败");
      })
      .finally(() => {
        if (!controller.signal.aborted) setHistoryLoading(false);
      });
    return () => controller.abort();
  }, [history, historyPage, historyReload, msg]);

  useEffect(() => {
    if (!view) {
      setViewText("");
      setViewError("");
      return;
    }
    const controller = new AbortController();
    setViewText("");
    setViewError("");
    setViewLoading(true);
    const load = view.runId
      ? getRefreshResponse(view.row.id, view.runId, controller.signal).then(
          (r: RefreshRawResponse) =>
            [
              "HTTP " + r.status,
              ...Object.entries(r.headers)
                .filter(([key]) => key.toLowerCase() !== "set-cookie")
                .map(([key, value]) => key + ": " + value),
              ...r.setCookies.map((value) => "Set-Cookie: " + value),
              "",
              r.body,
              ...(r.truncated
                ? ["", "[响应未完整保存：超过大小限制或读取中断]"]
                : []),
            ].join("\n"),
        )
      : getCredentialCookie(view.row.id, controller.signal).then((r) => r.cookie);
    load
      .then((value) => {
        if (!controller.signal.aborted) setViewText(value);
      })
      .catch((err) => {
        if (!controller.signal.aborted)
          setViewError(err instanceof Error ? err.message : "加载失败");
      })
      .finally(() => {
        if (!controller.signal.aborted) setViewLoading(false);
      });
    return () => controller.abort();
  }, [view]);

  async function startRefresh(row: CredentialRow) {
    if (pending || submittingRefresh) return;
    setSubmittingRefresh(row.id);
    try {
      const ticket = await refreshCredential(row.id);
      if (!ticket.success || !ticket.taskId || !ticket.taskRevision) {
        msg.warning(ticket.reason);
        return;
      }
      setRefreshStates((old) => ({ ...old, [row.id]: "waiting" }));
      setPending({ row, ticket });
      msg.loading({ content: "刷新任务已提交，正在等待结果", duration: 2 });
      setHistoryReload((v) => v + 1);
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "提交刷新任务失败");
    } finally {
      setSubmittingRefresh(undefined);
    }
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

  function openHistory(row: CredentialRow) {
    setHistoryRows([]);
    setHistoryTotal(0);
    setHistoryPage(1);
    setHistory(row);
  }

  function open(next: Editor) {
    setLegacy(undefined);
    setLegacyName("");
    setEditor(next);
  }

  function close() {
    form.resetFields();
    setLegacy(undefined);
    setLegacyName("");
    setEditor(undefined);
  }

  async function submit() {
    if (!editor || saving) return;
    let values: Fields;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    setSaving(true);
    try {
      if (editor.kind === "create") {
        await createCredential({
          source,
          name: values.name,
          priority: values.priority,
          ...(legacy === undefined ? { cookie: values.cookie } : { legacy }),
        });
      } else if (editor.kind === "edit") {
        await updateCredential(editor.row.id, {
          revision: editor.row.revision,
          name: values.name,
          enabled: Boolean(editor.row.enabled),
          priority: values.priority,
        });
      } else {
        await replaceCredentialCookie(editor.row.id, {
          revision: editor.row.revision,
          cookie: values.cookie,
        });
      }
      msg.success("保存成功");
      close();
      setReload((v) => v + 1);
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  }

  async function toggleEnabled(row: CredentialRow, checked: boolean) {
    if (togglingId) return;
    setTogglingId(row.id);
    try {
      const updated = await updateCredential(row.id, {
        revision: row.revision,
        name: row.name,
        enabled: checked,
        priority: row.priority,
      });
      setRows((prev) =>
        prev.map((item) => (item.id === row.id ? updated : item)),
      );
      msg.success(checked ? "账号已启用" : "账号已禁用");
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "切换状态失败");
      setReload((v) => v + 1);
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
      if (rows.length === 1 && page > 1) setPage((p) => p - 1);
      else setReload((v) => v + 1);
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "删除失败");
    } finally {
      setDeletingId(undefined);
    }
  }

  async function handleRecheckContribution(row: CredentialRow) {
    if (recheckingId) return;
    setRecheckingId(row.id);
    try {
      const res = await recheckPoolCredential(row.id, true);
      msg.success(`校验完成：${res.status}${res.reason ? `（${res.reason}）` : ""}`);
      setReload((v) => v + 1);
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "重新校验失败");
    } finally {
      setRecheckingId(undefined);
    }
  }

  async function saveSettings() {
    if (!settings || saving) return;
    setSaving(true);
    try {
      setSettings(await saveCredentialSettings(settings));
      msg.success("平台配置已保存");
    } catch (err) {
      msg.error(err instanceof Error ? err.message : "保存平台配置失败");
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="pisa-page">
      {context}
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">音源凭据</h1>
            <Tag style={{ marginInlineEnd: 0 }}>资源与文件</Tag>
          </div>
          <p className="pisa-page-desc">
            管理托管账号凭据、迁移、平台调度和刷新记录
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => open({ kind: "create" })}
          >
            添加账号
          </Button>
          <Button icon={<UploadOutlined />} onClick={() => setTransfer({ mode: "import" })}>
            导入迁移包
          </Button>
          <Tooltip title="为登录有效的凭据补建任务。默认随机周期：酷狗 20～26 天、网易云 30～170 天、QQ 40～70 小时。">
            <Button loading={creatingTasks} onClick={() => void createMissingTasks()}>一键创建任务</Button>
          </Tooltip>
          <Button
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={triggerReload}
          >
            刷新
          </Button>
        </div>
      </header>

      {error ? <Alert type="error" showIcon message={error} /> : null}

      <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-2">
        <section className="pisa-panel min-w-0">
          <div className="pisa-panel-head">
            <h2 className="pisa-panel-title">平台调度与客户端参数</h2>
            <Button
              type="primary"
              icon={<SaveOutlined />}
              disabled={!settings}
              loading={saving}
              onClick={() => void saveSettings()}
            >
              保存平台配置
            </Button>
          </div>
          <div className="pisa-panel-body">
            {settingsLoading && !settings ? (
              <Skeleton active paragraph={{ rows: 3 }} />
            ) : settings ? (
              <Form layout="vertical">
                <div className="grid grid-cols-1 gap-x-4 gap-y-3 sm:grid-cols-2 [&_.ant-form-item]:mb-0">
                  <Form.Item label="酷狗账号调度">
                    <Select
                      options={modes}
                      value={settings.kgMode}
                      onChange={(v) => setSettings({ ...settings, kgMode: v })}
                    />
                  </Form.Item>
                  <Form.Item label="KL 账号调度">
                    <Select options={modes} value={settings.kgLiteMode ?? settings.kgMode}
                      onChange={(v) => setSettings({ ...settings, kgLiteMode: v })} />
                  </Form.Item>
                  <Form.Item label="网易云账号调度">
                    <Select
                      options={modes}
                      value={settings.wyMode}
                      onChange={(v) => setSettings({ ...settings, wyMode: v })}
                    />
                  </Form.Item>
                  <Form.Item label="QQ 音乐账号调度">
                    <Select
                      options={modes}
                      value={settings.qqMode}
                      onChange={(v) => setSettings({ ...settings, qqMode: v })}
                    />
                  </Form.Item>
                  <Form.Item label="咪咕音乐账号调度">
                    <Select
                      options={modes}
                      value={settings.miguMode}
                      onChange={(v) => setSettings({ ...settings, miguMode: v })}
                    />
                  </Form.Item>
                  <Form.Item label="5sing 账号调度">
                    <Select
                      options={modes}
                      value={settings.fivesingMode}
                      onChange={(v) => setSettings({ ...settings, fivesingMode: v })}
                    />
                  </Form.Item>
                  <Form.Item label="千千音乐账号调度">
                    <Select
                      options={modes}
                      value={settings.qianqianMode}
                      onChange={(v) => setSettings({ ...settings, qianqianMode: v })}
                    />
                  </Form.Item>
                  <Form.Item label="网易云系统类型">
                    <Input
                      value={settings.wyOs}
                      className="pisa-mono"
                      onChange={(e) =>
                        setSettings({ ...settings, wyOs: e.target.value })
                      }
                    />
                  </Form.Item>
                  <Form.Item label="网易云客户端版本">
                    <Input
                      value={settings.wyAppver}
                      className="pisa-mono"
                      onChange={(e) =>
                        setSettings({ ...settings, wyAppver: e.target.value })
                      }
                    />
                  </Form.Item>
                  <Form.Item
                    label="KG / KL 20028 检测内置 Hash"
                    extra="多个 32 位 Hash 用逗号分隔，默认 93C00897311A513D098463BBE68AA8AC；用于凭据页手动排查与每日巡检。"
                    className="sm:col-span-2"
                  >
                    <Input
                      value={settings.kg20028TestHashes ?? DEFAULT_KG_20028_HASH}
                      placeholder={DEFAULT_KG_20028_HASH}
                      className="pisa-mono"
                      onChange={(e) =>
                        setSettings({ ...settings, kg20028TestHashes: e.target.value })
                      }
                    />
                  </Form.Item>
                </div>
              </Form>
            ) : null}
          </div>
        </section>
        <CredentialLoginPanel onSaved={(savedSource) => {
          setSource(savedSource);
          setFilters({});
          setKeywordInput("");
          setPage(1);
          setRows([]);
          setReload(v => v + 1);
          msg.success(savedSource === "kg-lite" ? "概念版凭据已保存" : "凭据已保存，请验证后启用");
        }} />
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">托管账号</h2>
          <span className="text-xs pisa-text-tertiary">共 {total} 个账号</span>
        </div>

        <div className="pisa-panel-body space-y-4">
          <div className="pisa-toolbar" style={{ marginBottom: 0 }}>
            <div className="pisa-toolbar-filters">
              <Segmented<CredentialSource>
                aria-label="选择音源平台"
                options={SOURCE_OPTIONS}
                value={source}
                onChange={(nextSource) => {
                  setSource(nextSource);
                  setPage(1);
                  setRows([]);
                }}
              />
              <Segmented<"all" | "contributed" | "admin">
                aria-label="筛选凭据来源"
                options={[
                  { label: "全部", value: "all" },
                  { label: "用户投稿", value: "contributed" },
                  { label: "管理员", value: "admin" },
                ]}
                value={filters.origin ?? "all"}
                onChange={(nextOrigin) => {
                  updateFilters({ origin: nextOrigin === "all" ? undefined : nextOrigin });
                }}
              />
              <Segmented<NonNullable<CredentialFilters["loginMode"]> | "all">
                aria-label="登录方式筛选"
                value={filters.loginMode ?? "all"}
                options={[{ label: "全部登录", value: "all" }, { label: "Server 登录", value: "server_login" }, { label: "客户端登录", value: "client_login" }, { label: "历史未知", value: "unknown" }]}
                onChange={value => updateFilters({ loginMode: value === "all" ? undefined : value })}
              />
              <Input.Search
                allowClear
                aria-label="搜索托管账号"
                placeholder="账号名称、编号或投稿人"
                maxLength={128}
                style={{ width: 230 }}
                value={keywordInput}
                onChange={event => setKeywordInput(event.target.value)}
                onSearch={value => updateFilters({ keyword: value.trim() || undefined })}
              />
              <Select
                allowClear
                aria-label="健康状态筛选"
                placeholder="全部健康状态"
                style={{ width: 140 }}
                value={filters.status}
                options={Object.entries(statusLabels).map(([value, label]) => ({ value, label }))}
                onChange={value => updateFilters({ status: value })}
              />
              <Select
                allowClear
                aria-label="启用状态筛选"
                placeholder="全部启用状态"
                style={{ width: 140 }}
                value={filters.enabled}
                options={[{ value: "1", label: "已启用" }, { value: "0", label: "已停用" }]}
                onChange={value => updateFilters({ enabled: value })}
              />
            </div>
            <Tooltip title={`每个迁移包最多导出 ${CREDENTIAL_TRANSFER_LIMIT} 条凭据`}>
              <Button
                icon={<DownloadOutlined />}
                disabled={loading || !selectedCredentials.length || selectedCredentials.length > CREDENTIAL_TRANSFER_LIMIT}
                onClick={() => setTransfer({ mode: "export", rows: selectedCredentials })}
              >
                导出所选{selectedCredentials.length ? `（${selectedCredentials.length}）` : ""}
              </Button>
            </Tooltip>
          </div>
          {authorizationSummary.length>0&&<Space wrap>{authorizationSummary.map(s=><Tag key={s.loginMode}>{s.loginMode==="server_login"?"Server 登录":s.loginMode==="client_login"?"客户端登录":"历史未知"}：{s.total} 个 · 已验证 {s.verified} · 确认失效 {s.confirmedInvalid} · 刷新 {s.refreshSuccess} 成功/{s.refreshFailure} 失败</Tag>)}</Space>}

          <Alert
            type="info"
            showIcon
            message={source === "kg-lite"
              ? "支持登录保存或手动录入多个概念版账号。Cookie 默认隐藏，可由管理员主动查看。"
              : "凭据仅用于服务端托管取链。Cookie 默认隐藏，可由管理员主动查看。用户投稿凭据按号池策略自动或人工审核生效。"}
          />

          <RawRecordTable<CredentialRow>
            rawEntity="music-credential"
            rawActions={r=>[
              {key:"edit",label:"编辑账号",run:()=>open({kind:"edit",row:r})},
              ...(canExportCredential(r) ? [{ key: "export", label: "导出凭据", run: () => setTransfer({ mode: "export", rows: [r] }) }] : []),
              ...(refreshableSources.has(r.source)?[
                {key:"diagnostic",label:"检测",run:()=>setDiagnostic(r)},
                ...(kg20028Sources.has(r.source)?[{key:"check20028",label:"检查20028",run:()=>setCheck20028Target(r)}]:[]),
                {key:"refresh",label:"立即刷新",disabled:!r.enabled||!!pending||!!submittingRefresh,run:()=>void startRefresh(r)},
                {key:"task",label:"刷新任务",run:()=>setRefreshTaskId(r.id)},
              ]:[]),
              ...(r.submitted_by_user_id?[{key:"recheck",label:"投稿会员重检",disabled:recheckingId===r.id,run:()=>void handleRecheckContribution(r)}]:[]),
              {key:"history",label:"刷新历史",run:()=>openHistory(r)},
            ]}
            rowKey="id"
            size="middle"
            bordered
            loading={loading}
            dataSource={rows}
            rowSelection={{
              selectedRowKeys: selectedCredentials.map(row => row.id),
              onChange: keys => setSelectedCredentialIds(keys.map(String)),
              getCheckboxProps: row => ({ disabled: !canExportCredential(row) }),
            }}
            scroll={{ x: 1940 }}
            pagination={{
              current: page,
              pageSize,
              total,
              showSizeChanger: true,
              showTotal: (t) => `共 ${t} 个账号`,
              onChange: (p, s) => {
                setPage(p);
                setPageSize(s);
              },
            }}
            columns={[
              {
                title: "账号名称",
                dataIndex: "name",
                width: 160,
                render: (name: string) => (
                  <span className="font-medium pisa-text-primary">{name}</span>
                ),
              },
              ...buildCredentialContributionColumns(),
              {title:"授权方式",width:124,render:(_,r)=>r.authorization?<Tag>{r.authorization.loginMode==="server_login"?"Server 登录":r.authorization.loginMode==="client_login"?"客户端登录":"历史未知"}</Tag>:"—"},
              {
                title: "启用",
                width: 76,
                align: "center",
                render: (_, r) => (
                  <Switch
                    size="small"
                    checked={Boolean(r.enabled)}
                    loading={togglingId === r.id}
                    disabled={!!togglingId && togglingId !== r.id}
                    onChange={(checked) => void toggleEnabled(r, checked)}
                  />
                ),
              },
              {
                title: "状态",
                width: 100,
                align: "center",
                render: (_, r) => (
                  <Tag
                    color={r.enabled ? statusColors[r.status] : "default"}
                    style={{ marginInlineEnd: 0 }}
                  >
                    {r.enabled ? statusLabels[r.status] || "未知" : "已禁用"}
                  </Tag>
                ),
              },
              {
                title: "优先级",
                dataIndex: "priority",
                width: 92,
                align: "right",
                render: (val: number) => <span className="pisa-mono">{val}</span>,
              },
              {
                title: "成功调用次数",
                dataIndex: "request_count",
                width: 104,
                align: "right",
                render: (val: number) => <span className="pisa-mono">{val}</span>,
              },
              {
                title: "最近刷新",
                width: 184,
                render: (_, r) => (
                  <Space direction="vertical" size={2}>
                    <span className="pisa-mono pisa-text-secondary">
                      {formatDateTime(r.last_refresh_at)}
                    </span>
                    {refreshStates[r.id] ? (
                      <Tag
                        color={
                          refreshStates[r.id] === "success"
                            ? "success"
                            : refreshStates[r.id] === "failure"
                              ? "error"
                              : "default"
                        }
                        style={{ marginInlineEnd: 0 }}
                      >
                        {refreshLabels[refreshStates[r.id]] ?? "待确认"}
                      </Tag>
                    ) : null}
                  </Space>
                ),
              },
              {
                title: "最近使用",
                width: 168,
                render: (_, r) => (
                  <span className="pisa-mono pisa-text-tertiary">
                    {formatDateTime(r.last_used_at)}
                  </span>
                ),
              },
              {
                title: "添加时间",
                dataIndex: "created_at",
                width: 168,
                render: (value: number) => (
                  <span className="pisa-mono pisa-text-tertiary">
                    {formatDateTime(value)}
                  </span>
                ),
              },
              {
                title: "操作",
                width: 348,
                fixed: "right",
                align: "right",
                render: (_, r) => (
                  <div className="flex flex-col items-end gap-0.5">
                    <Space size={2}>
                    <Tooltip title="编辑账号">
                      <Button
                        type="link"
                        size="small"
                        aria-label="编辑账号"
                        icon={<EditOutlined />}
                        onClick={() => open({ kind: "edit", row: r })}
                      />
                    </Tooltip>
                    {refreshableSources.has(r.source) && (
                      <Tooltip title="检测">
                        <Button type="link" size="small" aria-label="检测" icon={<ExperimentOutlined />} onClick={() => setDiagnostic(r)} />
                      </Tooltip>
                    )}
                    {kg20028Sources.has(r.source) && (
                      <Tooltip title="检查 20028 错误">
                        <Button
                          type="link"
                          size="small"
                          aria-label="检查20028"
                          icon={<BugOutlined />}
                          onClick={() => setCheck20028Target(r)}
                        />
                      </Tooltip>
                    )}
                    {r.submitted_by_user_id ? (
                      <Tooltip title="投稿会员重检">
                        <Button
                          type="link"
                          size="small"
                          aria-label="投稿会员重检"
                          icon={<SafetyCertificateOutlined />}
                          loading={recheckingId === r.id}
                          onClick={() => void handleRecheckContribution(r)}
                        />
                      </Tooltip>
                    ) : null}
                    <Tooltip
                      title={
                        refreshableSources.has(r.source)
                          ? "立即刷新"
                          : "该音源暂不支持刷新"
                      }
                    >
                      <Button
                        type="link"
                        size="small"
                        aria-label="立即刷新"
                        icon={<ReloadOutlined />}
                        loading={
                          pending?.row.id === r.id || submittingRefresh === r.id
                        }
                        disabled={
                          !refreshableSources.has(r.source) ||
                          !r.enabled ||
                          !!pending ||
                          !!submittingRefresh
                        }
                        onClick={() => void startRefresh(r)}
                      />
                    </Tooltip>
                    </Space>
                    <Space size={2}>
                    {refreshableSources.has(r.source) && (
                      <Tooltip title="刷新任务">
                        <Button
                          type="link"
                          size="small"
                          aria-label="刷新任务"
                          icon={<ScheduleOutlined />}
                          onClick={() => setRefreshTaskId(r.id)}
                        />
                      </Tooltip>
                    )}
                    <Tooltip title="刷新历史">
                      <Button
                        type="link"
                        size="small"
                        aria-label="刷新历史"
                        icon={<HistoryOutlined />}
                        onClick={() => openHistory(r)}
                      />
                    </Tooltip>
                    <Tooltip title="查看识别快照">
                      <Button
                        type="link"
                        size="small"
                        aria-label="查看识别快照"
                        icon={<CodeOutlined />}
                        onClick={() => setSnapshotTarget(r)}
                      />
                    </Tooltip>
                    <Tooltip title="查看 Cookie">
                      <Button
                        type="link"
                        size="small"
                        aria-label="查看 Cookie"
                        icon={<EyeOutlined />}
                        onClick={() => setView({ row: r })}
                      />
                    </Tooltip>
                    <Tooltip title="更换 Cookie">
                      <Button
                        type="link"
                        size="small"
                        aria-label="更换 Cookie"
                        icon={<KeyOutlined />}
                        onClick={() => open({ kind: "cookie", row: r })}
                      />
                    </Tooltip>
                    {canExportCredential(r) && (
                      <Tooltip title="导出凭据">
                        <Button
                          type="link"
                          size="small"
                          aria-label="导出凭据"
                          icon={<DownloadOutlined />}
                          onClick={() => setTransfer({ mode: "export", rows: [r] })}
                        />
                      </Tooltip>
                    )}
                    <Popconfirm
                      title="确定删除该账号？"
                      description="删除后将无法恢复，关联的刷新任务也会一并清理。"
                      okText="删除"
                      cancelText="取消"
                      okButtonProps={{ danger: true }}
                      onConfirm={() => void handleDelete(r)}
                    >
                      <Tooltip title="删除账号">
                        <Button
                          type="link"
                          size="small"
                          danger
                          aria-label="删除账号"
                          icon={<DeleteOutlined />}
                          loading={deletingId === r.id}
                        />
                      </Tooltip>
                    </Popconfirm>
                    </Space>
                  </div>
                ),
              },
            ]}
          />
        </div>
      </section>

      {refreshTaskId && <CredentialRefreshTaskDialog key={refreshTaskId} credentialId={refreshTaskId} onClose={() => setRefreshTaskId(undefined)} />}
      {diagnostic && <CredentialDiagnosticModal key={diagnostic.id} row={diagnostic} onClose={() => setDiagnostic(undefined)} />}
      {check20028Target && (
        <Credential20028Modal
          key={check20028Target.id}
          row={check20028Target}
          configuredHashes={parseConfigured20028Hashes(settings?.kg20028TestHashes)}
          onClose={() => setCheck20028Target(undefined)}
          onDisabled={triggerReload}
        />
      )}

      <Modal
        open={!!history}
        width={MODAL_WIDTH.lg}
        destroyOnClose
        title={history ? `${history.name} · 刷新历史` : "刷新历史"}
        onCancel={() => setHistory(undefined)}
        footer={
          <Space>
            <Button
              icon={<ReloadOutlined />}
              onClick={() => setHistoryReload((v) => v + 1)}
            >
              重新加载
            </Button>
            <Button type="primary" onClick={() => setHistory(undefined)}>
              关闭
            </Button>
          </Space>
        }
      >
        <RawRecordTable<RefreshRun>
          rawEntity="scheduled-task-run"
          rawActions={r=>[{key:"response",label:"查看原始响应",disabled:!history||!r.hasResponse,run:()=>{if(history)setView({row:history,runId:r.id});}}]}
          size="small"
          bordered
          rowKey="id"
          loading={historyLoading}
          dataSource={historyRows}
          pagination={{
            current: historyPage,
            pageSize: 20,
            total: historyTotal,
            showTotal: (t) => `共 ${t} 条记录`,
            onChange: setHistoryPage,
          }}
          columns={[
            {
              title: "开始时间",
              width: 168,
              render: (_, r) => (
                <span className="pisa-mono">{formatDateTime(r.started_at)}</span>
              ),
            },
            {
              title: "结束时间",
              width: 168,
              render: (_, r) => (
                <span className="pisa-mono">{formatDateTime(r.finished_at)}</span>
              ),
            },
            {
              title: "结果",
              width: 100,
              align: "center",
              render: (_, r) => (
                <Tag
                  color={
                    r.outcome === "success"
                      ? "success"
                      : r.outcome === "failure"
                        ? "error"
                        : "default"
                  }
                  style={{ marginInlineEnd: 0 }}
                >
                  {refreshLabels[r.outcome] ?? "未知"}
                </Tag>
              ),
            },
            {
              title: "说明",
              dataIndex: "reason",
              render: (v: string | null) => v || "—",
            },
            {
              title: "操作",
              width: 120,
              align: "right",
              render: (_, r) => (
                <Button
                  type="link"
                  size="small"
                  disabled={!r.hasResponse}
                  onClick={() => history && setView({ row: history, runId: r.id })}
                >
                  {r.hasResponse ? "查看原始响应" : "无原始响应"}
                </Button>
              ),
            },
          ]}
        />
      </Modal>

      <Modal
        open={!!view}
        width={MODAL_WIDTH.lg}
        destroyOnClose
        title={view?.runId ? "刷新原始响应" : "查看 Cookie"}
        onCancel={() => {
          setView(undefined);
          setViewText("");
        }}
        footer={
          <Space>
            <Button
              icon={<CopyOutlined />}
              disabled={!viewText || viewLoading}
              onClick={() =>
                void navigator.clipboard
                  .writeText(viewText)
                  .then(() => msg.success("已复制"))
                  .catch(() => msg.error("复制失败，请手动复制"))
              }
            >
              复制
            </Button>
            <Button
              type="primary"
              onClick={() => {
                setView(undefined);
                setViewText("");
              }}
            >
              关闭
            </Button>
          </Space>
        }
      >
        {viewError ? (
          <Alert type="error" message={viewError} showIcon />
        ) : (
          <Input.TextArea
            readOnly
            value={viewLoading ? "加载中…" : viewText}
            autoSize={{ minRows: 6, maxRows: 22 }}
            className="pisa-mono"
          />
        )}
      </Modal>

      <Modal
        open={!!editor}
        width={MODAL_WIDTH.md}
        destroyOnClose
        title={
          <ModalTitle
            icon={<KeyOutlined style={{ color: "var(--pisa-shell-accent, #1677ff)" }} />}
            title={
              editor?.kind === "create"
                ? (source === "kg-lite" ? "添加酷狗概念版账号" : "添加账号")
                : editor?.kind === "edit"
                  ? "编辑账号"
                  : "更换 Cookie"
            }
          />
        }
        okText="保存"
        cancelText="取消"
        confirmLoading={saving}
        onCancel={close}
        onOk={() => void submit()}
      >
        <Form form={form} layout="vertical" preserve={false} className="pt-2">
          {editor?.kind !== "cookie" ? (
            <>
              <Form.Item
                name="name"
                label="账号名称"
                rules={[{ required: true, message: "请输入账号名称" }]}
              >
                <Input maxLength={128} />
              </Form.Item>
              <Form.Item
                name="priority"
                label="优先级"
                rules={[{ required: true, message: "请输入优先级" }]}
              >
                <InputNumber
                  min={0}
                  max={100000}
                  precision={0}
                  className="w-full"
                />
              </Form.Item>
            </>
          ) : null}
          {editor?.kind !== "edit" ? (
            <>
              {editor?.kind === "create" ? (
                <Space className="mb-3">
                  <Upload
                    accept=".json,application/json"
                    showUploadList={false}
                    beforeUpload={(file) => {
                      void file
                        .text()
                        .then((raw) => {
                          const parsed = JSON.parse(raw);
                          if (!Array.isArray(parsed?.cookies)) throw new Error();
                          setLegacy(parsed);
                          setLegacyName(file.name);
                          form.setFieldValue("cookie", "");
                        })
                        .catch(() => msg.error("旧版 Cookie 文件格式无效"));
                      return false;
                    }}
                  >
                    <Button icon={<UploadOutlined />}>导入旧版文件</Button>
                  </Upload>
                  {legacyName ? (
                    <>
                      <span className="pisa-mono text-xs">{legacyName}</span>
                      <Button
                        type="link"
                        size="small"
                        onClick={() => {
                          setLegacy(undefined);
                          setLegacyName("");
                        }}
                      >
                        取消导入
                      </Button>
                    </>
                  ) : null}
                </Space>
              ) : null}
              {legacy === undefined ? (
                <Form.Item
                  name="cookie"
                  label="完整 Cookie"
                  rules={[{ required: true, message: "请输入完整 Cookie" }]}
                >
                  <Input.TextArea
                    rows={6}
                    autoComplete="off"
                    className="pisa-mono"
                    placeholder={
                      source === "qq"
                        ? "粘贴完整 QQ 登录 Cookie（包含 uin 和音乐密钥）"
                        : "粘贴完整 Cookie 请求头"
                    }
                  />
                </Form.Item>
              ) : null}
            </>
          ) : null}
        </Form>
      </Modal>
      {transfer && (
        <CredentialTransferDialog
          {...(transfer.mode === "import" ? { ...transfer, onImported: triggerReload } : transfer)}
          sourceLabel={value => SOURCE_OPTIONS.find(option => option.value === value)?.label ?? "未知音源"}
          onClose={() => setTransfer(undefined)}
        />
      )}
      {snapshotTarget && (
        <Modal
          open
          width={MODAL_WIDTH.md}
          title={<ModalTitle icon={<CodeOutlined />} title={`检测识别快照 · ${snapshotTarget.name}`} />}
          onCancel={() => setSnapshotTarget(undefined)}
          footer={[
            <Button key="close" onClick={() => setSnapshotTarget(undefined)}>关闭</Button>,
          ]}
        >
          <DiagnosticSnapshotPanel
            snapshot={{
              current: snapshotTarget.diagnostic_data_json ?? null,
              previous: snapshotTarget.prev_diagnostic_data_json ?? null,
              updatedAt: snapshotTarget.diagnostic_updated_at ?? null,
            }}
          />
        </Modal>
      )}
    </div>
  );
}
