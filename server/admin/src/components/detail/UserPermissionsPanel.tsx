import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Alert, Button, Input, Segmented, Space, Spin, Tag, message } from "antd";
import { ReloadOutlined, RollbackOutlined, SaveOutlined } from "@ant-design/icons";
import { updateAdminUserRestriction } from "../../api/client";
import { fetchPermissionUserDetail, savePermissionUserBundle } from "../../api/permissions";
import { FEATURE_PERMISSION_ITEMS, PAGE_PERMISSION_ITEMS } from "../../constants/permissions";
import type { AdminUserDetail, AdminUserListItem, AdminUserRestriction } from "../../types/config";
import type {
  AdminUserPermissionDetail,
  PermissionEffectiveState,
  PermissionMode,
  PermissionModuleKey,
} from "../../types/permissions";
import { formatTimestamp } from "../../utils/date";
import UserRestrictionModal from "../modals/UserRestrictionModal";

type DraftState = {
  playMode: PermissionMode;
  downloadMode: PermissionMode;
  moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>>;
  remark: string;
};

function draftFromDetail(detail: AdminUserPermissionDetail): DraftState {
  return {
    playMode: detail.playMode,
    downloadMode: detail.downloadMode,
    moduleModes: { ...detail.moduleModes },
    remark: detail.remark,
  };
}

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

function PermissionRow({
  label,
  hint,
  mode,
  effective,
  disabled,
  onChange,
}: {
  label: string;
  hint?: string;
  mode: PermissionMode;
  effective: PermissionEffectiveState;
  disabled?: boolean;
  onChange: (next: PermissionMode) => void;
}) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--pisa-page-line)] px-4 py-2.5 last:border-b-0">
      <div className="min-w-0 flex-1">
        <div className="text-sm font-medium pisa-text-primary">{label}</div>
        {hint ? <div className="text-xs pisa-text-tertiary">{hint}</div> : null}
      </div>
      <Space size={12} wrap>
        <Segmented<PermissionMode>
          size="small"
          disabled={disabled}
          value={mode}
          onChange={onChange}
          options={[
            { label: "关", value: "deny" },
            { label: "全局", value: "inherit" },
            { label: "开", value: "allow" },
          ]}
        />
        <div className="w-[84px] text-right">{renderEffectiveTag(effective)}</div>
      </Space>
    </div>
  );
}

export default function UserPermissionsPanel({
  user,
  onUserUpdated,
}: {
  user: AdminUserDetail;
  onUserUpdated?: () => void;
}) {
  const navigate = useNavigate();
  const [detail, setDetail] = useState<AdminUserPermissionDetail | null>(null);
  const [draft, setDraft] = useState<DraftState | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [restrictionOpen, setRestrictionOpen] = useState(false);
  const [savingRestriction, setSavingRestriction] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetchPermissionUserDetail(user.id);
      setDetail(res);
      setDraft(draftFromDetail(res));
    } catch (err) {
      setError(err instanceof Error ? err.message : "加载用户权限失败");
    } finally {
      setLoading(false);
    }
  }, [user.id]);

  useEffect(() => {
    void load();
  }, [load]);

  const dirty = Boolean(
    detail &&
      draft &&
      (draft.playMode !== detail.playMode ||
        draft.downloadMode !== detail.downloadMode ||
        draft.remark !== detail.remark ||
        JSON.stringify(draft.moduleModes) !== JSON.stringify(detail.moduleModes)),
  );

  const handleSave = async () => {
    if (!draft) return;
    setSaving(true);
    try {
      const next = await savePermissionUserBundle(user.id, {
        playMode: draft.playMode,
        downloadMode: draft.downloadMode,
        moduleModes: draft.moduleModes,
        remark: draft.remark,
      });
      setDetail(next);
      setDraft(draftFromDetail(next));
      void message.success("用户权限已保存");
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  const handleSaveRestriction = async (restriction: AdminUserRestriction) => {
    setSavingRestriction(true);
    try {
      await updateAdminUserRestriction(user.id, restriction);
      setRestrictionOpen(false);
      void message.success(restriction.accountStatus === "banned" ? "已更新封禁状态" : "已恢复正常登录");
      onUserUpdated?.();
      await load();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "更新账号状态失败");
    } finally {
      setSavingRestriction(false);
    }
  };

  const setModuleMode = (key: PermissionModuleKey, mode: PermissionMode) => {
    setDraft((prev) => {
      if (!prev) return prev;
      const nextModules = { ...prev.moduleModes };
      if (mode === "inherit") delete nextModules[key];
      else nextModules[key] = mode;
      return { ...prev, moduleModes: nextModules };
    });
  };

  const resetAllInherit = () => {
    setDraft({
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: {},
      remark: "",
    });
  };

  if (loading && !detail) {
    return (
      <div className="flex h-48 items-center justify-center">
        <Spin />
      </div>
    );
  }

  if (error && !detail) {
    return (
      <Alert
        type="error"
        showIcon
        message={error}
        action={<Button size="small" onClick={() => void load()}>重试</Button>}
      />
    );
  }

  if (!detail || !draft) return null;

  const modalUser: AdminUserListItem = {
    ...user,
    vip: detail.vipActive,
    vipLevel: detail.vipLevel,
    vipExpiresAt: detail.vipExpiresAt,
    accountStatus: detail.accountStatus,
    banExpiresAt: detail.banExpiresAt,
  };

  return (
    <div className="space-y-4 pb-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Space size={8} wrap>
          <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => void load()}>
            刷新
          </Button>
          <Button size="small" icon={<RollbackOutlined />} disabled={saving} onClick={resetAllInherit}>
            全部重置为全局
          </Button>
        </Space>
        <Button
          type="primary"
          size="small"
          icon={<SaveOutlined />}
          loading={saving}
          disabled={!dirty}
          onClick={() => void handleSave()}
        >
          保存权限
        </Button>
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <Space size={8} wrap>
              <span className="text-sm font-medium pisa-text-primary">登录状态</span>
              {detail.accountStatus === "banned" ? (
                <Tag color="error" style={{ marginInlineEnd: 0 }}>
                  已封禁{detail.banExpiresAt ? `至 ${formatTimestamp(detail.banExpiresAt)}` : "（永久）"}
                </Tag>
              ) : (
                <Tag color="success" style={{ marginInlineEnd: 0 }}>允许登录</Tag>
              )}
            </Space>
            <Button size="small" danger={detail.accountStatus !== "banned"} onClick={() => setRestrictionOpen(true)}>
              {detail.accountStatus === "banned" ? "管理封禁 / 解封" : "封禁账号"}
            </Button>
          </div>

          <div className="flex flex-wrap items-center gap-2 border-t border-[var(--pisa-page-line)] pt-2.5 text-xs">
            <Tag color={detail.vipActive ? "gold" : "default"} style={{ marginInlineEnd: 0 }}>
              {detail.vipActive ? `VIP Lv${detail.vipLevel}` : "非 VIP"}
            </Tag>
            <Tag color={detail.imMuted ? "error" : "default"} style={{ marginInlineEnd: 0 }}>
              IM：{detail.imMuted ? "禁言中" : "正常"}
            </Tag>
            <Button type="link" size="small" className="!px-1" onClick={() => navigate("/im-inbox?tab=mutes")}>
              IM 禁言
            </Button>
            <Tag color={detail.quotaOverrideEnabled ? "blue" : "default"} style={{ marginInlineEnd: 0 }}>
              下载配额：{detail.quotaOverrideEnabled ? "独立覆盖" : "默认档位"}
            </Tag>
            <Button type="link" size="small" className="!px-1" onClick={() => navigate("/download-quota?tab=quota")}>
              配额明细
            </Button>
          </div>
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h3 className="pisa-panel-title">播放与下载</h3>
        </div>
        <div>
          <PermissionRow
            label="允许播放"
            mode={draft.playMode}
            effective={detail.effectivePlay}
            disabled={saving}
            onChange={(playMode) => setDraft((prev) => (prev ? { ...prev, playMode } : prev))}
          />
          <PermissionRow
            label="允许下载"
            mode={draft.downloadMode}
            effective={detail.effectiveDownload}
            disabled={saving}
            onChange={(downloadMode) => setDraft((prev) => (prev ? { ...prev, downloadMode } : prev))}
          />
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h3 className="pisa-panel-title">原生页面</h3>
          <span className="text-xs pisa-text-tertiary">关闭后隐藏入口</span>
        </div>
        <div>
          {PAGE_PERMISSION_ITEMS.map((item) => (
            <PermissionRow
              key={item.key}
              label={item.label}
              hint={item.hint}
              mode={draft.moduleModes[item.key] ?? "inherit"}
              effective={detail.effectiveModules[item.key]}
              disabled={saving}
              onChange={(mode) => setModuleMode(item.key, mode)}
            />
          ))}
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h3 className="pisa-panel-title">原生功能</h3>
          <span className="text-xs pisa-text-tertiary">关闭后保留入口，触发提示暂未开放</span>
        </div>
        <div>
          {FEATURE_PERMISSION_ITEMS.map((item) => (
            <PermissionRow
              key={item.key}
              label={item.label}
              hint={item.hint}
              mode={draft.moduleModes[item.key] ?? "inherit"}
              effective={detail.effectiveModules[item.key]}
              disabled={saving}
              onChange={(mode) => setModuleMode(item.key, mode)}
            />
          ))}
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="mb-1.5 text-sm font-medium pisa-text-primary">备注</div>
          <Input
            maxLength={120}
            value={draft.remark}
            disabled={saving}
            onChange={(e) => setDraft((prev) => (prev ? { ...prev, remark: e.target.value } : prev))}
            placeholder="可选，最多 120 字"
          />
        </div>
      </section>

      {restrictionOpen ? (
        <UserRestrictionModal
          user={modalUser}
          saving={savingRestriction}
          onClose={() => setRestrictionOpen(false)}
          onSave={(r) => void handleSaveRestriction(r)}
        />
      ) : null}
    </div>
  );
}
