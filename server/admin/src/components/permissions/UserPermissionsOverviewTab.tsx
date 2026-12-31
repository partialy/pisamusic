import { useCallback, useEffect, useState } from "react";
import {
  Button,
  Input,
  Modal,
  Segmented,
  Select,
  Space,
  Table,
  Tag,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import { EditOutlined, ReloadOutlined, SearchOutlined, UserOutlined } from "@ant-design/icons";
import {
  fetchPermissionPolicies,
  fetchPermissionUsers,
  saveBatchPermissionTarget,
} from "../../api/permissions";
import { ALL_USER_TARGET_OPTIONS, USER_TARGET_LABEL_MAP } from "../../constants/permissions";
import { MODAL_WIDTH } from "../../constants/theme";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useOpenDetail } from "../detail/detailContext";
import { ModalTitle } from "../ui/ModalTitle";
import type {
  AdminUserPermissionRow,
  PermissionEffectiveState,
  PermissionMode,
  PermissionStats,
  UserPermissionTargetKey,
} from "../../types/permissions";

const { Text } = Typography;

type OverviewState = {
  keyword: string;
  scope: string;
  targetKey: string;
  page: number;
};

const DEFAULT_STATS: PermissionStats = {
  totalUsers: 0,
  overrideCount: 0,
  allowCount: 0,
  denyCount: 0,
  bannedCount: 0,
};

function renderEffectiveTag(eff: PermissionEffectiveState) {
  if (eff.source === "banned") {
    return <Tag color="error" style={{ marginInlineEnd: 0 }}>封禁</Tag>;
  }
  if (eff.source === "vip") {
    return <Tag color="gold" style={{ marginInlineEnd: 0 }}>允许 · VIP</Tag>;
  }
  return eff.allowed ? (
    <Tag color="success" style={{ marginInlineEnd: 0 }}>允许</Tag>
  ) : (
    <Tag color="error" style={{ marginInlineEnd: 0 }}>禁止</Tag>
  );
}

export default function UserPermissionsOverviewTab() {
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const openDetail = useOpenDetail();
  const savedState = getTabState<OverviewState>("permissions");

  const [stats, setStats] = useState<PermissionStats>(DEFAULT_STATS);
  const [keyword, setKeyword] = useState<string>(() => savedState?.keyword ?? "");
  const [scope, setScope] = useState<string>(() => savedState?.scope ?? "all");
  const [targetKey, setTargetKey] = useState<string>(() => savedState?.targetKey ?? "all");
  const [page, setPage] = useState<number>(() => savedState?.page ?? 1);
  const [rows, setRows] = useState<AdminUserPermissionRow[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);

  const [selectedUserIds, setSelectedUserIds] = useState<string[]>([]);
  const [batchOpen, setBatchOpen] = useState(false);
  const [batchTarget, setBatchTarget] = useState<UserPermissionTargetKey>("download");
  const [batchMode, setBatchMode] = useState<PermissionMode>("inherit");
  const [batchRemark, setBatchRemark] = useState("");
  const [savingBatch, setSavingBatch] = useState(false);

  useEffect(() => {
    setTabState<OverviewState>("permissions", { keyword, scope, targetKey, page });
  }, [keyword, page, scope, setTabState, targetKey]);

  const loadStats = useCallback(async () => {
    try {
      const res = await fetchPermissionPolicies();
      setStats(res.stats);
    } catch {
      // 统计刷新失败不阻断列表展示
    }
  }, []);

  const loadUsers = useCallback(async () => {
    setLoading(true);
    try {
      const res = await fetchPermissionUsers({
        keyword: keyword.trim() || undefined,
        scope,
        targetKey,
        offset: (page - 1) * 20,
        limit: 20,
      });
      setRows(res.list);
      setTotal(res.total);
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "加载用户权限失败");
    } finally {
      setLoading(false);
    }
  }, [keyword, page, scope, targetKey]);

  const refreshAll = useCallback(async () => {
    await Promise.all([loadStats(), loadUsers()]);
  }, [loadStats, loadUsers]);

  useEffect(() => {
    registerPageActions({ refresh: refreshAll });
    return () => registerPageActions(null);
  }, [refreshAll, registerPageActions]);

  useEffect(() => {
    void loadStats();
  }, [loadStats]);

  useEffect(() => {
    void loadUsers();
  }, [loadUsers]);

  const handleBatchSubmit = async () => {
    if (!selectedUserIds.length) return;
    setSavingBatch(true);
    try {
      const res = await saveBatchPermissionTarget({
        userIds: selectedUserIds,
        targetKey: batchTarget,
        mode: batchMode,
        remark: batchRemark.trim(),
      });
      setStats(res.stats);
      setBatchOpen(false);
      setSelectedUserIds([]);
      setBatchRemark("");
      void message.success(`已更新 ${res.updatedCount} 个账号`);
      void loadUsers();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "批量保存失败");
    } finally {
      setSavingBatch(false);
    }
  };

  const columns: ColumnsType<AdminUserPermissionRow> = [
    {
      title: "账号",
      key: "account",
      width: 240,
      render: (_v, r) => (
        <div className="min-w-0">
          <Space size={6} wrap>
            <Text strong>{r.nickname || r.username}</Text>
            {r.vipActive ? (
              <Tag color="gold" style={{ marginInlineEnd: 0 }}>
                VIP Lv{r.vipLevel}
              </Tag>
            ) : null}
          </Space>
          <div className="text-xs pisa-text-secondary truncate">{r.email || r.phone || r.username}</div>
        </div>
      ),
    },
    {
      title: "登录",
      width: 90,
      align: "center",
      render: (_v, r) =>
        r.accountStatus === "banned" ? (
          <Tag color="error" style={{ marginInlineEnd: 0 }}>已封禁</Tag>
        ) : (
          <Tag color="success" style={{ marginInlineEnd: 0 }}>正常</Tag>
        ),
    },
    {
      title: "播放",
      width: 100,
      align: "center",
      render: (_v, r) => renderEffectiveTag(r.effectivePlay),
    },
    {
      title: "下载",
      width: 100,
      align: "center",
      render: (_v, r) => renderEffectiveTag(r.effectiveDownload),
    },
    {
      title: "页面 / 功能特例",
      render: (_v, r) => {
        const entries = Object.entries(r.moduleModes);
        if (!entries.length) {
          return <span className="text-xs pisa-text-tertiary">跟随全局</span>;
        }
        return (
          <Space size={[4, 4]} wrap>
            {entries.map(([key, mode]) => (
              <Tag key={key} color={mode === "allow" ? "success" : "error"} style={{ marginInlineEnd: 0 }}>
                {USER_TARGET_LABEL_MAP.get(key) ?? key}：{mode === "allow" ? "开" : "关"}
              </Tag>
            ))}
          </Space>
        );
      },
    },
    {
      title: "备注",
      width: 180,
      ellipsis: true,
      render: (_v, r) =>
        r.remark ? (
          <span className="text-xs pisa-text-secondary">{r.remark}</span>
        ) : (
          <span className="pisa-text-tertiary">—</span>
        ),
    },
    {
      title: "操作",
      width: 88,
      fixed: "right",
      align: "right",
      render: (_v, r) => (
        <Button
          type="link"
          size="small"
          icon={<EditOutlined />}
          onClick={() => openDetail({ type: "user", id: r.userId, tab: "permissions" })}
        >
          配置
        </Button>
      ),
    },
  ];

  const hasFilter = Boolean(keyword.trim()) || scope !== "all" || targetKey !== "all";

  return (
    <div className="space-y-4">
      <div className="pisa-kpi-row">
        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${scope === "all" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setScope("all");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">全部账号</span>
          </div>
          <div className="pisa-kpi-value">{stats.totalUsers}</div>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${scope === "override" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setScope("override");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">有单独配置</span>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--accent">{stats.overrideCount}</div>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${scope === "allow" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setScope("allow");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">单独允许项</span>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--success">{stats.allowCount}</div>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${scope === "deny" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setScope("deny");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">单独禁止项</span>
          </div>
          <div className={`pisa-kpi-value ${stats.denyCount > 0 ? "pisa-kpi-value--danger" : ""}`}>
            {stats.denyCount}
          </div>
        </button>
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Input
                allowClear
                placeholder="搜索用户名 / 昵称 / 邮箱 / 手机 / ID"
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={keyword}
                onChange={(e) => {
                  setPage(1);
                  setKeyword(e.target.value);
                }}
                style={{ width: 250 }}
              />
              <Select
                value={scope}
                onChange={(v) => {
                  setPage(1);
                  setScope(v);
                }}
                style={{ width: 132 }}
                options={[
                  { value: "all", label: "全部账号" },
                  { value: "override", label: "有单独配置" },
                  { value: "allow", label: "含单独允许" },
                  { value: "deny", label: "含单独禁止" },
                  { value: "banned", label: "已封禁" },
                ]}
              />
              <Select
                value={targetKey}
                onChange={(v) => {
                  setPage(1);
                  setTargetKey(v);
                }}
                style={{ width: 148 }}
                options={[{ value: "all", label: "全部权限项" }, ...ALL_USER_TARGET_OPTIONS]}
              />
              {hasFilter ? (
                <Button
                  onClick={() => {
                    setKeyword("");
                    setScope("all");
                    setTargetKey("all");
                    setPage(1);
                  }}
                >
                  重置
                </Button>
              ) : null}
            </div>

            <div className="pisa-toolbar-extra">
              {selectedUserIds.length > 0 ? (
                <Space size={6}>
                  <Button size="small" onClick={() => setSelectedUserIds([])}>
                    取消勾选 ({selectedUserIds.length})
                  </Button>
                  <Button size="small" type="primary" onClick={() => setBatchOpen(true)}>
                    批量配置
                  </Button>
                </Space>
              ) : null}
              <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void refreshAll()}>
                刷新
              </Button>
            </div>
          </div>

          <Table<AdminUserPermissionRow>
            rowKey={(r) => r.userId}
            size="middle"
            bordered
            loading={loading}
            scroll={{ x: 960 }}
            columns={columns}
            dataSource={rows}
            rowSelection={{
              selectedRowKeys: selectedUserIds,
              onChange: (keys) => setSelectedUserIds(keys.map(String)),
            }}
            pagination={{
              current: page,
              pageSize: 20,
              total,
              onChange: setPage,
              showTotal: (t) => `共 ${t} 条`,
            }}
          />
        </div>
      </section>

      <Modal
        open={batchOpen}
        width={MODAL_WIDTH.sm}
        title={<ModalTitle icon={<UserOutlined />} title={`批量配置 ${selectedUserIds.length} 个账号`} />}
        onCancel={() => setBatchOpen(false)}
        onOk={() => void handleBatchSubmit()}
        confirmLoading={savingBatch}
        okText="保存"
      >
        <div className="space-y-4 pt-2">
          <div>
            <div className="mb-1.5 text-sm font-medium pisa-text-primary">权限项</div>
            <Select
              className="w-full"
              value={batchTarget}
              onChange={(v) => setBatchTarget(v)}
              options={[...ALL_USER_TARGET_OPTIONS]}
            />
          </div>
          <div>
            <div className="mb-1.5 text-sm font-medium pisa-text-primary">档位</div>
            <Segmented<PermissionMode>
              block
              value={batchMode}
              onChange={(v) => setBatchMode(v)}
              options={[
                { label: "关", value: "deny" },
                { label: "全局", value: "inherit" },
                { label: "开", value: "allow" },
              ]}
            />
          </div>
          <div>
            <div className="mb-1.5 text-sm font-medium pisa-text-primary">备注</div>
            <Input
              maxLength={120}
              value={batchRemark}
              onChange={(e) => setBatchRemark(e.target.value)}
              placeholder="可选"
            />
          </div>
        </div>
      </Modal>
    </div>
  );
}
