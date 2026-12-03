import { useCallback, useEffect, useState } from "react";
import {
  Alert,
  Button,
  Input,
  Modal,
  Popconfirm,
  Radio,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CheckCircleOutlined,
  EditOutlined,
  ReloadOutlined,
  RollbackOutlined,
  SearchOutlined,
  StopOutlined,
  UserOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import {
  fetchAdminUserPermissions,
  fetchUserPermissionsGlobal,
  saveBatchUserDownloadPermissions,
  saveUserDownloadPermission,
  saveUserPermissionsGlobal,
} from "../../api/userPermissions";
import { MODAL_WIDTH } from "../../constants/theme";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { ModalTitle } from "../ui/ModalTitle";
import type {
  AdminUserPermissionItem,
  DownloadPermissionMode,
  UserPermissionGlobalSummary,
} from "../../types/userPermissions";

const { Text } = Typography;

type DownloadPermissionsTabState = {
  keyword: string;
  modeFilter: string;
  effectiveFilter: string;
  page: number;
};

const DEFAULT_GLOBAL: UserPermissionGlobalSummary = {
  downloadDefaultEnabled: true,
  stats: { totalUsers: 0, overrideCount: 0, allowCount: 0, denyCount: 0 },
};

const MODE_META: Record<DownloadPermissionMode, { label: string; color: string }> = {
  inherit: { label: "跟随全局", color: "default" },
  allow: { label: "单独允许", color: "success" },
  deny: { label: "单独禁止", color: "error" },
};

export default function UserDownloadPermissionsTab() {
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<DownloadPermissionsTabState>("downloadPermissions");

  const [globalSummary, setGlobalSummary] = useState<UserPermissionGlobalSummary>(DEFAULT_GLOBAL);
  const [savingGlobal, setSavingGlobal] = useState(false);

  const [keyword, setKeyword] = useState<string>(() => savedState?.keyword ?? "");
  const [modeFilter, setModeFilter] = useState<string>(() => savedState?.modeFilter ?? "all");
  const [effectiveFilter, setEffectiveFilter] = useState<string>(
    () => savedState?.effectiveFilter ?? "all",
  );
  const [page, setPage] = useState<number>(() => savedState?.page ?? 1);
  const [rows, setRows] = useState<AdminUserPermissionItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);

  const [selectedUserIds, setSelectedUserIds] = useState<string[]>([]);
  const [modalTarget, setModalTarget] = useState<AdminUserPermissionItem | null>(null);
  const [batchModalMode, setBatchModalMode] = useState<DownloadPermissionMode | null>(null);
  const [draftMode, setDraftMode] = useState<DownloadPermissionMode>("inherit");
  const [draftRemark, setDraftRemark] = useState("");
  const [savingItem, setSavingItem] = useState(false);

  useEffect(() => {
    setTabState<DownloadPermissionsTabState>("downloadPermissions", {
      keyword,
      modeFilter,
      effectiveFilter,
      page,
    });
  }, [effectiveFilter, keyword, modeFilter, page, setTabState]);

  const loadGlobal = useCallback(async () => {
    try {
      setGlobalSummary(await fetchUserPermissionsGlobal());
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "读取全局权限状态失败");
    }
  }, []);

  const loadUsers = useCallback(async () => {
    setLoading(true);
    try {
      const res = await fetchAdminUserPermissions({
        keyword: keyword.trim() || undefined,
        mode: modeFilter,
        effective: effectiveFilter,
        offset: (page - 1) * 20,
        limit: 20,
      });
      setRows(res.list);
      setTotal(res.total);
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "加载账号权限列表失败");
    } finally {
      setLoading(false);
    }
  }, [keyword, modeFilter, effectiveFilter, page]);

  const handleRefreshAll = useCallback(async () => {
    await Promise.all([loadGlobal(), loadUsers()]);
  }, [loadGlobal, loadUsers]);

  useEffect(() => {
    registerPageActions({ refresh: handleRefreshAll });
    return () => registerPageActions(null);
  }, [handleRefreshAll, registerPageActions]);

  useEffect(() => {
    void loadGlobal();
  }, [loadGlobal]);

  useEffect(() => {
    void loadUsers();
  }, [loadUsers]);

  const handleToggleGlobal = async (enabled: boolean) => {
    setSavingGlobal(true);
    try {
      const next = await saveUserPermissionsGlobal(enabled);
      setGlobalSummary(next);
      void message.success(enabled ? "已一键开启全员下载" : "已一键关闭全员下载");
      void loadUsers();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "保存全局下载权限失败");
    } finally {
      setSavingGlobal(false);
    }
  };

  const openSingleModal = (item: AdminUserPermissionItem) => {
    setBatchModalMode(null);
    setModalTarget(item);
    setDraftMode(item.downloadMode);
    setDraftRemark(item.remark);
  };

  const openBatchModal = (mode: DownloadPermissionMode) => {
    setModalTarget(null);
    setBatchModalMode(mode);
    setDraftMode(mode);
    setDraftRemark("");
  };

  const handleResetInherit = async (userId: string) => {
    setSavingItem(true);
    try {
      const next = await saveUserDownloadPermission(userId, { downloadMode: "inherit", remark: "" });
      setGlobalSummary(next);
      void message.success("已恢复跟随全局");
      void loadUsers();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "恢复跟随全局失败");
    } finally {
      setSavingItem(false);
    }
  };

  const handleSaveModal = async () => {
    setSavingItem(true);
    try {
      if (modalTarget) {
        const next = await saveUserDownloadPermission(modalTarget.userId, {
          downloadMode: draftMode,
          remark: draftMode === "inherit" ? "" : draftRemark,
        });
        setGlobalSummary(next);
        void message.success("账号下载权限已保存");
        setModalTarget(null);
      } else if (batchModalMode) {
        const res = await saveBatchUserDownloadPermissions({
          userIds: selectedUserIds,
          downloadMode: draftMode,
          remark: draftMode === "inherit" ? "" : draftRemark,
        });
        setGlobalSummary(res.global);
        void message.success(`已批量更新 ${res.updatedCount} 个账号的下载权限`);
        setBatchModalMode(null);
        setSelectedUserIds([]);
      }
      void loadUsers();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSavingItem(false);
    }
  };

  const handleResetFilters = () => {
    setKeyword("");
    setModeFilter("all");
    setEffectiveFilter("all");
    setPage(1);
  };

  const hasCustomFilter = Boolean(keyword.trim()) || modeFilter !== "all" || effectiveFilter !== "all";

  const columns: ColumnsType<AdminUserPermissionItem> = [
    {
      title: "账号信息",
      key: "account",
      width: 260,
      render: (_v, r) => (
        <div className="min-w-0">
          <Space size={6} wrap>
            <Text strong>{r.username}</Text>
            {r.vipActive ? (
              <Tag color="gold" style={{ marginInlineEnd: 0 }}>
                VIP Lv{r.vipLevel}
              </Tag>
            ) : null}
          </Space>
          <div className="text-xs pisa-text-secondary mt-0.5 truncate">
            {r.email || r.phone || "未绑定联系方式"}
          </div>
          <div className="pisa-mono pisa-text-tertiary truncate">{r.userId}</div>
        </div>
      ),
    },
    {
      title: "单独配置",
      width: 116,
      align: "center",
      render: (_v, r) => {
        const meta = MODE_META[r.downloadMode];
        return (
          <Tag color={meta.color} style={{ marginInlineEnd: 0 }}>
            {meta.label}
          </Tag>
        );
      },
    },
    {
      title: "实际生效状态",
      width: 120,
      align: "center",
      render: (_v, r) =>
        r.effectiveDownloadEnabled ? (
          <Tag color="success" style={{ marginInlineEnd: 0 }}>允许下载</Tag>
        ) : (
          <Tag color="error" style={{ marginInlineEnd: 0 }}>禁止下载</Tag>
        ),
    },
    {
      title: "备注",
      ellipsis: true,
      render: (_v, r) =>
        r.remark ? (
          <span className="text-xs pisa-text-secondary">{r.remark}</span>
        ) : (
          <span className="pisa-text-tertiary">—</span>
        ),
    },
    {
      title: "更新时间",
      width: 168,
      render: (_v, r) =>
        r.updatedAt ? (
          <span className="pisa-mono pisa-text-tertiary">
            {dayjs(r.updatedAt).format("YYYY-MM-DD HH:mm:ss")}
          </span>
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
        <Space size={4}>
          <Tooltip title="配置下载权限">
            <Button
              type="link"
              size="small"
              aria-label="配置下载权限"
              icon={<EditOutlined />}
              onClick={() => openSingleModal(r)}
            />
          </Tooltip>
          {r.downloadMode !== "inherit" ? (
            <Tooltip title="恢复跟随全局">
              <Button
                type="link"
                size="small"
                aria-label="恢复跟随全局"
                icon={<RollbackOutlined />}
                loading={savingItem}
                onClick={() => void handleResetInherit(r.userId)}
              />
            </Tooltip>
          ) : null}
        </Space>
      ),
    },
  ];

  const { downloadDefaultEnabled, stats } = globalSummary;

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h2 className="pisa-panel-title">下载权限</h2>
            <Tag color={downloadDefaultEnabled ? "success" : "error"} style={{ marginInlineEnd: 0 }}>
              {downloadDefaultEnabled ? "全局允许" : "全局禁止"}
            </Tag>
          </div>
          <p className="pisa-page-desc">
            优先级：账号单独配置 &gt; 全局默认开关；禁止下载覆盖全部音源（含网盘），一键开关不清空已有单独配置
          </p>
        </div>

        <div className="pisa-page-actions">
          <Popconfirm
            title="确认一键开启全员下载？"
            description="开启后未单独配置的注册账号与游客均允许下载（已单独配置“禁止”的账号会保留限制）。"
            onConfirm={() => void handleToggleGlobal(true)}
            disabled={downloadDefaultEnabled}
          >
            <Button
              type="primary"
              icon={<CheckCircleOutlined />}
              loading={savingGlobal}
              disabled={downloadDefaultEnabled}
            >
              一键开启
            </Button>
          </Popconfirm>
          <Popconfirm
            title="确认一键关闭全员下载？"
            description="关闭后对全部音源（含网盘）生效并覆盖音源下载开关，游客及未单独配置账号均禁止下载；已单独配置“允许”的账号保留放行。"
            onConfirm={() => void handleToggleGlobal(false)}
            disabled={!downloadDefaultEnabled}
          >
            <Button
              danger
              icon={<StopOutlined />}
              loading={savingGlobal}
              disabled={!downloadDefaultEnabled}
            >
              一键关闭
            </Button>
          </Popconfirm>
          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void handleRefreshAll()}>
            刷新
          </Button>
        </div>
      </header>

      <div className="pisa-kpi-row">
        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${modeFilter === "all" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setModeFilter("all");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">注册账号总数</span>
            <Tag style={{ marginInlineEnd: 0 }}>全量</Tag>
          </div>
          <div className="pisa-kpi-value">{stats.totalUsers}</div>
          <p className="pisa-kpi-sub">
            全局默认：{downloadDefaultEnabled ? "允许下载" : "禁止下载"}
          </p>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${modeFilter === "override" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setModeFilter("override");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">已单独配置</span>
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>覆盖</Tag>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--accent">{stats.overrideCount}</div>
          <p className="pisa-kpi-sub">不受一键全局开关清空影响</p>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${modeFilter === "allow" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setModeFilter("allow");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">单独允许</span>
            <Tag color="success" style={{ marginInlineEnd: 0 }}>放行</Tag>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--success">{stats.allowCount}</div>
          <p className="pisa-kpi-sub">覆盖全局关闭，强制允许下载</p>
        </button>

        <button
          type="button"
          className={`pisa-kpi-card pisa-kpi-card--clickable ${
            stats.denyCount > 0 ? "pisa-kpi-card--danger" : ""
          } ${modeFilter === "deny" ? "pisa-kpi-card--active" : ""}`}
          onClick={() => {
            setModeFilter("deny");
            setPage(1);
          }}
        >
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">单独禁止</span>
            <Tag color={stats.denyCount > 0 ? "error" : "default"} style={{ marginInlineEnd: 0 }}>
              限制
            </Tag>
          </div>
          <div className={`pisa-kpi-value ${stats.denyCount > 0 ? "pisa-kpi-value--danger" : ""}`}>
            {stats.denyCount}
          </div>
          <p className="pisa-kpi-sub">覆盖全局开启与所有音源</p>
        </button>
      </div>

      {!downloadDefaultEnabled ? (
        <Alert
          showIcon
          type="warning"
          message="当前全局默认禁止下载：游客及未单独配置账号均无法下载（含网盘），仅“单独允许”的账号可继续下载。"
        />
      ) : null}

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Input
                allowClear
                placeholder="搜索用户名 / 邮箱 / 手机 / ID"
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={keyword}
                onChange={(e) => {
                  setPage(1);
                  setKeyword(e.target.value);
                }}
                style={{ width: 248 }}
              />
              <Select
                aria-label="配置模式筛选"
                value={modeFilter}
                onChange={(v) => {
                  setPage(1);
                  setModeFilter(v);
                }}
                style={{ width: 136 }}
                options={[
                  { value: "all", label: "全部配置模式" },
                  { value: "override", label: "仅单独配置" },
                  { value: "allow", label: "单独允许" },
                  { value: "deny", label: "单独禁止" },
                  { value: "inherit", label: "跟随全局" },
                ]}
              />
              <Select
                aria-label="生效状态筛选"
                value={effectiveFilter}
                onChange={(v) => {
                  setPage(1);
                  setEffectiveFilter(v);
                }}
                style={{ width: 124 }}
                options={[
                  { value: "all", label: "全部生效态" },
                  { value: "enabled", label: "允许下载" },
                  { value: "disabled", label: "禁止下载" },
                ]}
              />
              {hasCustomFilter ? <Button onClick={handleResetFilters}>重置</Button> : null}
            </div>

            <div className="pisa-toolbar-extra">
              {selectedUserIds.length > 0 ? (
                <Space wrap size={6}>
                  <Button size="small" onClick={() => setSelectedUserIds([])}>
                    取消勾选 ({selectedUserIds.length})
                  </Button>
                  <Button size="small" type="primary" onClick={() => openBatchModal("allow")}>
                    批量允许
                  </Button>
                  <Button size="small" danger onClick={() => openBatchModal("deny")}>
                    批量禁止
                  </Button>
                  <Button size="small" onClick={() => openBatchModal("inherit")}>
                    批量跟随全局
                  </Button>
                </Space>
              ) : (
                <span className="text-xs pisa-text-tertiary">共 {total} 个账号</span>
              )}
            </div>
          </div>

          <Table<AdminUserPermissionItem>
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
        open={Boolean(modalTarget) || Boolean(batchModalMode)}
        width={MODAL_WIDTH.sm}
        title={
          <ModalTitle
            icon={<UserOutlined />}
            title={
              modalTarget
                ? `配置账号下载权限：${modalTarget.username}`
                : `批量配置 ${selectedUserIds.length} 个账号`
            }
            idText={modalTarget?.userId}
          />
        }
        onCancel={() => {
          setModalTarget(null);
          setBatchModalMode(null);
        }}
        onOk={() => void handleSaveModal()}
        confirmLoading={savingItem}
        okText="保存配置"
      >
        <div className="space-y-4 pt-2">
          <div>
            <div className="text-sm font-medium pisa-text-primary mb-2">下载权限策略</div>
            <Radio.Group
              value={draftMode}
              onChange={(e) => setDraftMode(e.target.value as DownloadPermissionMode)}
            >
              <Space direction="vertical">
                <Radio value="inherit">
                  跟随全局（当前全局：{downloadDefaultEnabled ? "允许下载" : "禁止下载"}）
                </Radio>
                <Radio value="allow">单独允许（覆盖全局关闭，强制放行该账号下载）</Radio>
                <Radio value="deny">单独禁止（覆盖全局开启，禁止该账号从任何音源及网盘下载）</Radio>
              </Space>
            </Radio.Group>
          </div>

          {draftMode !== "inherit" ? (
            <div>
              <div className="text-sm font-medium pisa-text-primary mb-1">
                备注（可选，最多 120 字）
              </div>
              <Input
                maxLength={120}
                value={draftRemark}
                onChange={(e) => setDraftRemark(e.target.value)}
                placeholder="例如：内部测试放行 / 异常下载封禁"
              />
            </div>
          ) : null}
        </div>
      </Modal>
    </div>
  );
}
