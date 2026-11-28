import { useCallback, useEffect, useState } from "react";
import {
  Alert,
  Button,
  Card,
  Input,
  Modal,
  Popconfirm,
  Radio,
  Select,
  Space,
  Statistic,
  Table,
  Tag,
  Tooltip,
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
import { MODAL_WIDTH, adminCardClasses } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type {
  AdminUserPermissionItem,
  DownloadPermissionMode,
  UserPermissionGlobalSummary,
} from "../../types/userPermissions";

const DEFAULT_GLOBAL: UserPermissionGlobalSummary = {
  downloadDefaultEnabled: true,
  stats: { totalUsers: 0, overrideCount: 0, allowCount: 0, denyCount: 0 },
};

const MODE_META: Record<DownloadPermissionMode, { label: string; color: string }> = {
  inherit: { label: "跟随全局", color: "default" },
  allow: { label: "单独允许", color: "green" },
  deny: { label: "单独禁止", color: "red" },
};

export default function UserDownloadPermissionsTab() {
  const [globalSummary, setGlobalSummary] = useState<UserPermissionGlobalSummary>(DEFAULT_GLOBAL);
  const [savingGlobal, setSavingGlobal] = useState(false);

  const [keyword, setKeyword] = useState("");
  const [modeFilter, setModeFilter] = useState("all");
  const [effectiveFilter, setEffectiveFilter] = useState("all");
  const [page, setPage] = useState(1);
  const [rows, setRows] = useState<AdminUserPermissionItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);

  const [selectedUserIds, setSelectedUserIds] = useState<string[]>([]);
  const [modalTarget, setModalTarget] = useState<AdminUserPermissionItem | null>(null);
  const [batchModalMode, setBatchModalMode] = useState<DownloadPermissionMode | null>(null);
  const [draftMode, setDraftMode] = useState<DownloadPermissionMode>("inherit");
  const [draftRemark, setDraftRemark] = useState("");
  const [savingItem, setSavingItem] = useState(false);

  const loadGlobal = useCallback(async () => {
    try {
      setGlobalSummary(await fetchUserPermissionsGlobal());
    } catch (err) {
      message.error(err instanceof Error ? err.message : "读取全局权限状态失败");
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
      message.error(err instanceof Error ? err.message : "加载账号权限列表失败");
    } finally {
      setLoading(false);
    }
  }, [keyword, modeFilter, effectiveFilter, page]);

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
      message.success(enabled ? "已一键开启全员下载" : "已一键关闭全员下载");
      void loadUsers();
    } catch (err) {
      message.error(err instanceof Error ? err.message : "保存全局下载权限失败");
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
      message.success("已恢复跟随全局");
      void loadUsers();
    } catch (err) {
      message.error(err instanceof Error ? err.message : "恢复跟随全局失败");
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
        message.success("账号下载权限已保存");
        setModalTarget(null);
      } else if (batchModalMode) {
        const res = await saveBatchUserDownloadPermissions({
          userIds: selectedUserIds,
          downloadMode: draftMode,
          remark: draftMode === "inherit" ? "" : draftRemark,
        });
        setGlobalSummary(res.global);
        message.success(`已批量更新 ${res.updatedCount} 个账号的下载权限`);
        setBatchModalMode(null);
        setSelectedUserIds([]);
      }
      void loadUsers();
    } catch (err) {
      message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSavingItem(false);
    }
  };

  const columns: ColumnsType<AdminUserPermissionItem> = [
    {
      title: "账号信息",
      render: (_v, r) => (
        <div>
          <Space size={6} wrap>
            <span className="font-medium text-slate-800">{r.username}</span>
            {r.vipActive && <Tag color="gold">VIP Lv{r.vipLevel}</Tag>}
          </Space>
          <div className="text-xs text-slate-500 mt-0.5">
            {r.email || r.phone || "未绑定联系方式"}
          </div>
          <div className="font-mono text-xs text-slate-400">{r.userId}</div>
        </div>
      ),
    },
    {
      title: "单独配置",
      width: 120,
      render: (_v, r) => {
        const meta = MODE_META[r.downloadMode];
        return <Tag color={meta.color}>{meta.label}</Tag>;
      },
    },
    {
      title: "实际生效状态",
      width: 130,
      render: (_v, r) =>
        r.effectiveDownloadEnabled ? (
          <Tag color="success">允许下载</Tag>
        ) : (
          <Tag color="error">禁止下载</Tag>
        ),
    },
    {
      title: "备注",
      ellipsis: true,
      render: (_v, r) => (r.remark ? <span className="text-xs text-slate-600">{r.remark}</span> : "—"),
    },
    {
      title: "更新时间",
      width: 165,
      render: (_v, r) =>
        r.updatedAt ? (
          <span className="text-xs text-slate-500">{dayjs(r.updatedAt).format("YYYY-MM-DD HH:mm:ss")}</span>
        ) : (
          "—"
        ),
    },
    {
      title: "操作",
      width: 96,
      fixed: "right",
      align: "center",
      render: (_v, r) => (
        <Space size={4}>
          <Tooltip title="配置下载权限">
            <Button type="link" size="small" icon={<EditOutlined />} onClick={() => openSingleModal(r)} />
          </Tooltip>
          {r.downloadMode !== "inherit" && (
            <Tooltip title="恢复跟随全局">
              <Button
                type="link"
                size="small"
                icon={<RollbackOutlined />}
                loading={savingItem}
                onClick={() => void handleResetInherit(r.userId)}
              />
            </Tooltip>
          )}
        </Space>
      ),
    },
  ];

  const { downloadDefaultEnabled, stats } = globalSummary;

  return (
    <div className="space-y-4">
      <Card
        bordered={false}
        className={adminCardClasses}
        title="全局下载权限总控"
        extra={
          <Space>
            <Popconfirm
              title="确认一键开启全员下载？"
              description="开启后未单独配置的注册账号与游客均允许下载（已单独配置“禁止”的账号会保留限制）。"
              onConfirm={() => void handleToggleGlobal(true)}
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
          </Space>
        }
      >
        <div className="space-y-4">
          <Alert
            showIcon
            type={downloadDefaultEnabled ? "success" : "warning"}
            message={
              <Space>
                <span>当前全局默认状态：</span>
                <Tag color={downloadDefaultEnabled ? "success" : "error"}>
                  {downloadDefaultEnabled ? "默认允许下载" : "默认禁止下载"}
                </Tag>
              </Space>
            }
            description="优先级：账号单独配置（允许/禁止） > 全局默认开关。游客默认直接跟随全局开关。禁止下载会覆盖所有音源（含网盘），即使「音源配置」开启下载也会被禁止；一键开/关不会清空已有单独配置。"
          />
          <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
            <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3">
              <Statistic title="注册账号总数" value={stats.totalUsers} />
            </div>
            <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3">
              <Statistic title="已单独配置账号" value={stats.overrideCount} />
            </div>
            <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3">
              <Statistic title="单独允许" value={stats.allowCount} />
            </div>
            <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3">
              <Statistic title="单独禁止" value={stats.denyCount} />
            </div>
          </div>
        </div>
      </Card>

      <Card bordered={false} className={adminCardClasses} title="账号下载权限单独配置">
        <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            <Input
              allowClear
              placeholder="搜索用户名 / 邮箱 / 手机 / ID"
              prefix={<SearchOutlined />}
              value={keyword}
              onChange={(e) => {
                setPage(1);
                setKeyword(e.target.value);
              }}
              className="w-64"
            />
            <Select
              value={modeFilter}
              onChange={(v) => {
                setPage(1);
                setModeFilter(v);
              }}
              className="w-36"
              options={[
                { value: "all", label: "全部配置模式" },
                { value: "override", label: "仅单独配置" },
                { value: "allow", label: "单独允许" },
                { value: "deny", label: "单独禁止" },
                { value: "inherit", label: "跟随全局" },
              ]}
            />
            <Select
              value={effectiveFilter}
              onChange={(v) => {
                setPage(1);
                setEffectiveFilter(v);
              }}
              className="w-32"
              options={[
                { value: "all", label: "全部生效态" },
                { value: "enabled", label: "允许下载" },
                { value: "disabled", label: "禁止下载" },
              ]}
            />
            <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void loadUsers()}>
              刷新
            </Button>
          </div>

          {selectedUserIds.length > 0 && (
            <Space wrap>
              <Button size="small" onClick={() => setSelectedUserIds([])}>
                取消勾选 ({selectedUserIds.length})
              </Button>
              <Button size="small" type="primary" onClick={() => openBatchModal("allow")}>
                批量允许下载
              </Button>
              <Button size="small" danger onClick={() => openBatchModal("deny")}>
                批量禁止下载
              </Button>
              <Button size="small" onClick={() => openBatchModal("inherit")}>
                批量跟随全局
              </Button>
            </Space>
          )}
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
      </Card>

      <Modal
        open={Boolean(modalTarget) || Boolean(batchModalMode)}
        width={MODAL_WIDTH.sm}
        title={
          <ModalTitle
            icon={<UserOutlined />}
            title={modalTarget ? `配置账号下载权限：${modalTarget.username}` : `批量配置 ${selectedUserIds.length} 个账号`}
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
            <div className="text-sm font-medium text-slate-700 mb-2">下载权限策略</div>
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

          {draftMode !== "inherit" && (
            <div>
              <div className="text-sm font-medium text-slate-700 mb-1">备注（可选，最多 120 字）</div>
              <Input
                maxLength={120}
                value={draftRemark}
                onChange={(e) => setDraftRemark(e.target.value)}
                placeholder="例如：内部测试放行 / 异常下载封禁"
              />
            </div>
          )}
        </div>
      </Modal>
    </div>
  );
}
