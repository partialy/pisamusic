import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  Alert,
  Avatar,
  Button,
  Checkbox,
  InputNumber,
  Modal,
  Radio,
  Select,
  Space,
  Spin,
  Switch,
  Tag,
  message,
} from "antd";
import {
  ExclamationCircleOutlined,
  ReloadOutlined,
  SaveOutlined,
  UserSwitchOutlined,
} from "@ant-design/icons";
import { fetchAdminImConfig, saveAdminImConfig } from "../../api/im";
import { fetchSidebarMenu } from "../../api/sidebarMenu";
import { MODAL_WIDTH } from "../../constants/theme";
import type { AdminUserListItem } from "../../types/config";
import {
  ImApiError,
  type AdminImConfig,
  type ImAttachmentFilterMode,
  type ImSystemNotificationStyle,
} from "../../types/im";
import { normalizeExtension } from "../../utils/imAttachment";
import ImOfficialProfileEditor from "../../components/im/ImOfficialProfileEditor";
import { ModalTitle } from "../../components/ui/ModalTitle";
import AdminUserPicker from "../../components/users/AdminUserPicker";

const MB = 1024 * 1024;
const COMMON_ATTACHMENT_EXT_OPTIONS = [
  "exe", "bat", "cmd", "sh", "msi", "apk", "dmg",
  "zip", "rar", "7z", "tar", "gz",
  "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "json",
  "jpg", "png", "webp", "gif", "bmp", "svg",
  "mp3", "flac", "wav", "mp4",
].map((ext) => ({ label: `.${ext}`, value: ext }));

function sameStringArray(a: readonly string[], b: readonly string[]): boolean {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) {
    if (a[i] !== b[i]) return false;
  }
  return true;
}

interface ConfigDraft {
  enabled: boolean;
  authorUserId: string | null;
  authorDisplay: {
    id: string;
    username: string;
    nickname: string;
    avatarUrl: string;
    banned: boolean;
  } | null;
  officialNicknameOverride: string | null;
  officialAvatarFileId: string | null;
  officialAvatarOverrideUrl: string | null;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  sendPerMinute: number;
  authorPersistentWsEnabled: boolean;
  systemNotificationEnabled: boolean;
  systemNotificationStyle: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled: boolean;
  systemNotificationHideContent: boolean;
  imageMaxSizeMb: number;
  fileMaxSizeMb: number;
  attachmentFilterMode: ImAttachmentFilterMode;
  attachmentFilterTypes: string[];
  confirmRebind: boolean;
  clearProfileOverridesOnRebind: boolean;
}

function draftFromConfig(cfg: AdminImConfig): ConfigDraft {
  return {
    enabled: cfg.enabled,
    authorUserId: cfg.authorUserId,
    authorDisplay: cfg.authorAccount,
    officialNicknameOverride: cfg.officialNicknameOverride,
    officialAvatarFileId: cfg.officialAvatarFileId,
    officialAvatarOverrideUrl: cfg.officialAvatarOverrideUrl,
    autoReleaseEnabled: cfg.autoReleaseEnabled,
    releaseDelaySeconds: cfg.releaseDelaySeconds,
    maxTextLength: cfg.maxTextLength,
    sendPerMinute: cfg.sendPerMinute,
    authorPersistentWsEnabled: cfg.authorPersistentWsEnabled,
    systemNotificationEnabled: cfg.systemNotificationEnabled,
    systemNotificationStyle: cfg.systemNotificationStyle,
    systemNotificationBadgeEnabled: cfg.systemNotificationBadgeEnabled,
    systemNotificationHideContent: cfg.systemNotificationHideContent,
    imageMaxSizeMb: Math.max(1, Math.round((cfg.imageMaxSizeBytes || 10 * MB) / MB)),
    fileMaxSizeMb: Math.max(1, Math.round((cfg.fileMaxSizeBytes || 1024 * MB) / MB)),
    attachmentFilterMode: cfg.attachmentFilterMode ?? "blacklist",
    attachmentFilterTypes: [...(cfg.attachmentFilterTypes ?? [])],
    confirmRebind: false,
    clearProfileOverridesOnRebind: true,
  };
}

interface SystemImConfigPageProps {
  onSaved?: (config: AdminImConfig) => void;
}

export default function SystemImConfigPage({ onSaved }: SystemImConfigPageProps) {
  const navigate = useNavigate();
  const [serverConfig, setServerConfig] = useState<AdminImConfig | null>(null);
  const [draft, setDraft] = useState<ConfigDraft | null>(null);
  const [sidebarBuiltinEnabled, setSidebarBuiltinEnabled] = useState<boolean>(false);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);

  const [pickerOpen, setPickerOpen] = useState(false);
  const [pickerSelected, setPickerSelected] = useState<AdminUserListItem[]>([]);

  const [rebindModalOpen, setRebindModalOpen] = useState(false);
  const [pendingAuthor, setPendingAuthor] = useState<AdminUserListItem | null>(null);
  const [rebindClearOverrides, setRebindClearOverrides] = useState(true);

  const loadAll = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const [cfg, sidebar] = await Promise.all([
        fetchAdminImConfig(),
        fetchSidebarMenu().catch(() => null),
      ]);
      setServerConfig(cfg);
      setDraft(draftFromConfig(cfg));
      const builtin = sidebar?.builtinItems?.find((item) => item.key === "contact_author");
      setSidebarBuiltinEnabled(Boolean(builtin?.enabled));
    } catch (err) {
      setLoadError(err instanceof Error ? err.message : "加载即时通讯配置失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const isDirty = Boolean(
    serverConfig &&
      draft &&
      (draft.enabled !== serverConfig.enabled ||
        draft.authorUserId !== serverConfig.authorUserId ||
        (draft.officialNicknameOverride ?? "") !== (serverConfig.officialNicknameOverride ?? "") ||
        (draft.officialAvatarFileId ?? "") !== (serverConfig.officialAvatarFileId ?? "") ||
        draft.autoReleaseEnabled !== serverConfig.autoReleaseEnabled ||
        draft.releaseDelaySeconds !== serverConfig.releaseDelaySeconds ||
        draft.maxTextLength !== serverConfig.maxTextLength ||
        draft.sendPerMinute !== serverConfig.sendPerMinute ||
        draft.authorPersistentWsEnabled !== serverConfig.authorPersistentWsEnabled ||
        draft.systemNotificationEnabled !== serverConfig.systemNotificationEnabled ||
        draft.systemNotificationStyle !== serverConfig.systemNotificationStyle ||
        draft.systemNotificationBadgeEnabled !== serverConfig.systemNotificationBadgeEnabled ||
        draft.systemNotificationHideContent !== serverConfig.systemNotificationHideContent ||
        draft.imageMaxSizeMb !== Math.max(1, Math.round((serverConfig.imageMaxSizeBytes || 10 * MB) / MB)) ||
        draft.fileMaxSizeMb !== Math.max(1, Math.round((serverConfig.fileMaxSizeBytes || 1024 * MB) / MB)) ||
        draft.attachmentFilterMode !== serverConfig.attachmentFilterMode ||
        !sameStringArray(draft.attachmentFilterTypes, serverConfig.attachmentFilterTypes ?? [])),
  );

  const handleConfirmPicker = () => {
    const picked = pickerSelected[0];
    if (!picked || !draft || !serverConfig) {
      setPickerOpen(false);
      return;
    }
    if (picked.accountStatus === "banned") {
      message.error("已封禁账号不能绑定为官方作者");
      return;
    }
    if (picked.id === draft.authorUserId) {
      setPickerOpen(false);
      return;
    }

    // 若服务端已绑定过旧作者，触发二次确认弹窗
    if (serverConfig.authorUserId && picked.id !== serverConfig.authorUserId) {
      setPendingAuthor(picked);
      setRebindClearOverrides(true);
      setPickerOpen(false);
      setRebindModalOpen(true);
      return;
    }

    setDraft({
      ...draft,
      authorUserId: picked.id,
      authorDisplay: {
        id: picked.id,
        username: picked.username,
        nickname: picked.nickname?.trim() || picked.username,
        avatarUrl: picked.avatarUrl || "",
        banned: false,
      },
      confirmRebind: false,
    });
    setPickerOpen(false);
  };

  const handleConfirmRebind = () => {
    if (!pendingAuthor || !draft) return;
    setDraft({
      ...draft,
      authorUserId: pendingAuthor.id,
      authorDisplay: {
        id: pendingAuthor.id,
        username: pendingAuthor.username,
        nickname: pendingAuthor.nickname?.trim() || pendingAuthor.username,
        avatarUrl: pendingAuthor.avatarUrl || "",
        banned: pendingAuthor.accountStatus === "banned",
      },
      confirmRebind: true,
      clearProfileOverridesOnRebind: rebindClearOverrides,
      ...(rebindClearOverrides
        ? { officialNicknameOverride: null, officialAvatarFileId: null, officialAvatarOverrideUrl: null }
        : {}),
    });
    setRebindModalOpen(false);
    setPendingAuthor(null);
  };

  const handleSave = async () => {
    if (!serverConfig || !draft) return;
    if (draft.enabled && (!draft.authorUserId || draft.authorDisplay?.banned)) {
      message.warning("开启即时通讯前必须选择有效的未封禁系统账号作为作者");
      return;
    }
    setSaving(true);
    try {
      const updated = await saveAdminImConfig({
        expectedRevision: serverConfig.configRevision,
        enabled: draft.enabled,
        authorUserId: draft.authorUserId,
        confirmRebind: draft.confirmRebind,
        clearProfileOverridesOnRebind: draft.clearProfileOverridesOnRebind,
        officialNicknameOverride: draft.officialNicknameOverride,
        officialAvatarFileId: draft.officialAvatarFileId,
        autoReleaseEnabled: draft.autoReleaseEnabled,
        releaseDelaySeconds: draft.releaseDelaySeconds,
        maxTextLength: draft.maxTextLength,
        sendPerMinute: draft.sendPerMinute,
        authorPersistentWsEnabled: draft.authorPersistentWsEnabled,
        systemNotificationEnabled: draft.systemNotificationEnabled,
        systemNotificationStyle: draft.systemNotificationStyle,
        systemNotificationBadgeEnabled: draft.systemNotificationBadgeEnabled,
        systemNotificationHideContent: draft.systemNotificationHideContent,
        imageMaxSizeBytes: Math.max(1, Math.round(draft.imageMaxSizeMb)) * MB,
        fileMaxSizeBytes: Math.max(1, Math.round(draft.fileMaxSizeMb)) * MB,
        attachmentFilterMode: draft.attachmentFilterMode,
        attachmentFilterTypes: draft.attachmentFilterTypes,
      });
      setServerConfig(updated);
      setDraft(draftFromConfig(updated));
      onSaved?.(updated);
      if (updated.enabled && !sidebarBuiltinEnabled) {
        message.warning("IM 配置已保存；请记得前往「侧栏菜单」开启内置项「联系作者」客户端才会显示入口");
      } else {
        message.success("即时通讯配置已保存并推送热更新");
      }
    } catch (err) {
      if (err instanceof ImApiError && (err.status === 409 || err.errorCode === "IM_CONFIG_CONFLICT")) {
        message.error("配置已被其他管理员修改（版本冲突），请点击刷新后再提交（当前草稿未清空）");
      } else {
        message.error(err instanceof Error ? err.message : "保存即时通讯配置失败");
      }
    } finally {
      setSaving(false);
    }
  };

  if (loading && !draft) {
    return (
      <div className="flex h-60 items-center justify-center">
        <Spin />
      </div>
    );
  }

  if (loadError && !draft) {
    return (
      <Alert
        type="error"
        showIcon
        message="加载即时通讯配置失败"
        description={loadError}
        action={
          <Button size="small" onClick={() => void loadAll()}>
            重试
          </Button>
        }
      />
    );
  }

  if (!draft || !serverConfig) return null;

  const hasValidAuthor = Boolean(draft.authorUserId && !draft.authorDisplay?.banned);
  const effectivelyVisible = draft.enabled && hasValidAuthor && sidebarBuiltinEnabled;
  const inheritedName = draft.authorDisplay?.nickname || serverConfig.inheritedProfile.displayName || "作者";
  const inheritedAvatarUrl = draft.authorDisplay?.avatarUrl || serverConfig.inheritedProfile.avatarUrl || "";

  return (
    <div id="admin-config-im-config" className="space-y-4 pb-6" data-config-section="im-config">
      {/* 顶部版本标识与保存动作 */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <Space wrap size={6}>
          <Tag>configRevision: {serverConfig.configRevision}</Tag>
          <Tag>authorEpoch: {serverConfig.authorEpoch}</Tag>
          <Tag>profileRevision: {serverConfig.profileRevision}</Tag>
          {isDirty && <Tag color="orange">有未保存修改</Tag>}
        </Space>
        <Space wrap>
          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void loadAll()}>
            刷新
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!isDirty}
            onClick={() => void handleSave()}
          >
            保存配置
          </Button>
        </Space>
      </div>

      {/* 综合客户端入口可见性诊断条 */}
      {!draft.enabled ? (
        <Alert
          showIcon
          type="info"
          message="客户端实际可见：未启用"
          description="即时通讯总开关当前关闭，客户端不显示入口与未读气泡；历史消息与归档数据保留不删除。"
        />
      ) : !hasValidAuthor ? (
        <Alert
          showIcon
          type="error"
          message="客户端实际可见：作者账号不可用"
          description="请先绑定有效且未封禁的系统账号作为官方作者。"
        />
      ) : !sidebarBuiltinEnabled ? (
        <Alert
          showIcon
          type="warning"
          message="注意：IM 已启用，但侧栏内置入口「联系作者」尚未开启"
          description="客户端入口有效可见需同时满足：已登录 ∧ IM 启用 ∧ 作者账号正常 ∧ 侧栏内置项 contact_author 开启。"
          action={
            <Button size="small" type="primary" onClick={() => navigate("/sidebar-menus?section=builtin")}>
              去侧栏菜单开启
            </Button>
          }
        />
      ) : (
        <Alert
          showIcon
          type="success"
          message="客户端实际可见：已生效"
          description="登录用户可在侧栏看到「联系作者」入口并接收顶部专用 IM 横幅（满足总开关、有效作者与侧栏内置项三项条件）。"
          action={
            <Button size="small" onClick={() => navigate("/sidebar-menus?section=builtin")}>
              管理侧栏入口
            </Button>
          }
        />
      )}

      {/* 卡片 1：功能开关与作者系统账号 */}
      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">功能开关与官方作者账号</h2>
        </div>
        <div className="pisa-panel-body space-y-4">
          <div className="flex items-start justify-between gap-4">
            <div>
              <div className="font-medium pisa-text-primary">启用即时通讯（联系作者）</div>
              <p className="mt-1 text-xs pisa-text-secondary">
                默认关闭；开启前必须绑定有效且未封禁的系统账号。关闭后在线连接会立即断开，历史记录不会删除。
              </p>
            </div>
            <Switch
              checked={draft.enabled}
              onChange={(enabled) => setDraft({ ...draft, enabled })}
              checkedChildren="开启"
              unCheckedChildren="关闭"
            />
          </div>

          <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3.5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex min-w-0 items-center gap-3">
                <Avatar
                  size={44}
                  src={draft.authorDisplay?.avatarUrl || undefined}
                  className="shrink-0 bg-neutral-900 font-bold text-white dark:bg-neutral-100 dark:text-neutral-900"
                >
                  {(draft.authorDisplay?.nickname || "未").slice(0, 1)}
                </Avatar>
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="font-semibold pisa-text-primary">
                      {draft.authorDisplay?.nickname || "尚未绑定作者账号"}
                    </span>
                    {draft.authorUserId && (
                      <Tag className="!m-0 font-mono text-[11px]">UID: {draft.authorUserId}</Tag>
                    )}
                    {draft.authorDisplay && (
                      <Tag color={draft.authorDisplay.banned ? "red" : "green"} className="!m-0">
                        {draft.authorDisplay.banned ? "已封禁" : "正常"}
                      </Tag>
                    )}
                  </div>
                  <div className="mt-1 text-xs pisa-text-secondary">
                    作者身份始终取真实系统账号 userId；更换作者会递增 authorEpoch，旧会话转为只读归档且不向新作者迁移历史。
                  </div>
                </div>
              </div>
              <Button
                icon={<UserSwitchOutlined />}
                onClick={() => {
                  setPickerSelected([]);
                  setPickerOpen(true);
                }}
              >
                {draft.authorUserId ? "更换作者账号" : "选择作者账号"}
              </Button>
            </div>
          </div>
        </div>
      </section>

      {/* 卡片 2：官方资料覆盖 + 右侧 3 处实时预览 */}
      <ImOfficialProfileEditor
        inheritedName={inheritedName}
        inheritedAvatarUrl={inheritedAvatarUrl}
        nicknameOverride={draft.officialNicknameOverride}
        avatarFileId={draft.officialAvatarFileId}
        avatarOverrideUrl={draft.officialAvatarOverrideUrl}
        onChangeNickname={(next) => setDraft({ ...draft, officialNicknameOverride: next })}
        onChangeAvatar={(fileId, previewUrl) =>
          setDraft({
            ...draft,
            officialAvatarFileId: fileId,
            officialAvatarOverrideUrl: previewUrl,
          })
        }
        onResetAll={() =>
          setDraft({
            ...draft,
            officialNicknameOverride: null,
            officialAvatarFileId: null,
            officialAvatarOverrideUrl: null,
          })
        }
      />

      {/* 卡片 3：连接释放策略与限流风控 */}
      <div className="pisa-panel-grid-2">
        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h2 className="pisa-panel-title">PM 客户端连接与释放策略</h2>
          </div>
          <div className="pisa-panel-body space-y-4">
            <div className="flex items-start justify-between gap-4 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3">
              <div>
                <div className="font-medium pisa-text-primary">作者账号 WebSocket 长时间连接</div>
                <p className="mt-1 text-xs pisa-text-secondary">
                  开启后，通过首页配置下发长连接标记（当前仅作用于已绑定的作者账号，后续可扩展至其他用户）；App 冷启动及首页下拉刷新后自动建立并维持连接，离开消息模块不触发自动释放。
                </p>
              </div>
              <Switch
                checked={draft.authorPersistentWsEnabled}
                onChange={(authorPersistentWsEnabled) => setDraft({ ...draft, authorPersistentWsEnabled })}
                checkedChildren="开启"
                unCheckedChildren="关闭"
              />
            </div>

            <div className="flex items-start justify-between gap-4">
              <div>
                <div className="font-medium pisa-text-primary">离开消息模块后自动释放连接</div>
                <p className="mt-1 text-xs pisa-text-secondary">
                  对未启用长时间连接的账号生效：关闭时首次进入模块建连后保持至进程退出（冷启动不主动建连）；Admin 收件箱独立在离开页面时断开。
                </p>
              </div>
              <Switch
                checked={draft.autoReleaseEnabled}
                onChange={(autoReleaseEnabled) => setDraft({ ...draft, autoReleaseEnabled })}
              />
            </div>

            <div className="space-y-1.5">
              <label className="text-sm font-medium pisa-text-primary">释放等待时长（秒）</label>
              <InputNumber
                className="w-full"
                min={0}
                max={86400}
                precision={0}
                disabled={!draft.autoReleaseEnabled}
                value={draft.releaseDelaySeconds}
                onChange={(val) =>
                  setDraft({ ...draft, releaseDelaySeconds: typeof val === "number" ? val : 120 })
                }
                addonAfter="秒"
              />
              <p className="text-xs pisa-text-tertiary">
                {draft.autoReleaseEnabled
                  ? `离开消息列表/聊天详情 ${draft.releaseDelaySeconds} 秒后自动断开（0 表示离开立即断开）；期间收到消息不续期。`
                  : "当前已关闭自动释放，保留时长配置但暂不生效。"}
              </p>
            </div>
          </div>
        </section>

        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h2 className="pisa-panel-title">消息长度、限流与在线态契约</h2>
          </div>
          <div className="pisa-panel-body space-y-4">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div className="space-y-1.5">
                <label className="text-sm font-medium pisa-text-primary">单条消息最大字符数</label>
                <InputNumber
                  className="w-full"
                  min={1}
                  max={10000}
                  precision={0}
                  value={draft.maxTextLength}
                  onChange={(val) =>
                    setDraft({ ...draft, maxTextLength: typeof val === "number" ? val : 2000 })
                  }
                  addonAfter="字"
                />
                <p className="text-xs pisa-text-tertiary">范围 1–10000，默认 2000。</p>
              </div>

              <div className="space-y-1.5">
                <label className="text-sm font-medium pisa-text-primary">单账号发送频率上限</label>
                <InputNumber
                  className="w-full"
                  min={1}
                  max={1000}
                  precision={0}
                  value={draft.sendPerMinute}
                  onChange={(val) =>
                    setDraft({ ...draft, sendPerMinute: typeof val === "number" ? val : 20 })
                  }
                  addonAfter="条/分"
                />
                <p className="text-xs pisa-text-tertiary">范围 1–1000，默认 20；幂等重发不扣额度。</p>
              </div>
            </div>

            <Alert
              type="info"
              showIcon
              message="单向在线态已定稿"
              description={`仅作者端与 Admin 收件箱可见普通用户的真实在线/离线状态；普通用户查看当前官方作者恒显在线。当前实际可见态：${effectivelyVisible ? "已对登录用户可见" : "暂未对用户开放"}。`}
            />
          </div>
        </section>
      </div>

      {/* 卡片 4：消息系统通知策略（后台触发，作者与普通用户统一生效） */}
      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">后台消息系统通知策略</h2>
          <Tag>{draft.systemNotificationEnabled ? "已开启" : "已关闭"}</Tag>
        </div>
        <div className="pisa-panel-body space-y-4">
          <div className="flex items-start justify-between gap-4">
            <div>
              <div className="font-medium pisa-text-primary">收到新消息时发送系统通知（仅后台生效）</div>
              <p className="mt-1 text-xs pisa-text-secondary">
                对作者端与普通用户端统一生效：当 App 不在前台时发送系统通知，点击直达对应聊天页；App 在前台时保持既有顶部磨砂横幅不变。
              </p>
            </div>
            <Switch
              checked={draft.systemNotificationEnabled}
              onChange={(systemNotificationEnabled) => setDraft({ ...draft, systemNotificationEnabled })}
              checkedChildren="开启"
              unCheckedChildren="关闭"
            />
          </div>

          <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
            <div className="space-y-2 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3.5">
              <div className="text-sm font-medium pisa-text-primary">通知展示方式</div>
              <Radio.Group
                disabled={!draft.systemNotificationEnabled}
                value={draft.systemNotificationStyle}
                onChange={(e) =>
                  setDraft({ ...draft, systemNotificationStyle: e.target.value as ImSystemNotificationStyle })
                }
                optionType="button"
                buttonStyle="solid"
              >
                <Radio.Button value="heads_up">悬浮通知</Radio.Button>
                <Radio.Button value="status_bar">状态栏通知</Radio.Button>
              </Radio.Group>
              <p className="text-xs pisa-text-tertiary">
                悬浮通知使用高优先级通道（弹出顶部横幅 + 状态栏）；状态栏通知仅在状态栏与通知抽屉提醒，不弹出悬浮横幅。
              </p>
            </div>

            <div className="flex items-start justify-between gap-3 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3.5">
              <div>
                <div className="text-sm font-medium pisa-text-primary">桌面角标数字</div>
                <p className="mt-1 text-xs pisa-text-tertiary">
                  开启后随系统通知同步更新桌面图标未读角标数字（实际展示受手机桌面权限与通知存活状态影响）。
                </p>
              </div>
              <Switch
                disabled={!draft.systemNotificationEnabled}
                checked={draft.systemNotificationBadgeEnabled}
                onChange={(systemNotificationBadgeEnabled) =>
                  setDraft({ ...draft, systemNotificationBadgeEnabled })
                }
              />
            </div>

            <div className="flex items-start justify-between gap-3 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3.5">
              <div>
                <div className="text-sm font-medium pisa-text-primary">隐藏通知正文内容</div>
                <p className="mt-1 text-xs pisa-text-tertiary">
                  开启后仅显示「收到 N 条新消息」，不展示具体发送人正文摘要，保护锁屏与后台隐私。
                </p>
              </div>
              <Switch
                disabled={!draft.systemNotificationEnabled}
                checked={draft.systemNotificationHideContent}
                onChange={(systemNotificationHideContent) =>
                  setDraft({ ...draft, systemNotificationHideContent })
                }
              />
            </div>
          </div>
        </div>
      </section>

      {/* 卡片 5：图片与文件传输限制（大小上限 + 黑白名单） */}
      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">图片与文件传输限制</h2>
          <Tag>
            {draft.attachmentFilterMode === "whitelist"
              ? `白名单（${draft.attachmentFilterTypes.length} 项）`
              : draft.attachmentFilterTypes.length === 0
                ? "黑名单（空 · 全允许）"
                : `黑名单（禁止 ${draft.attachmentFilterTypes.length} 项）`}
          </Tag>
        </div>
        <div className="pisa-panel-body space-y-4">
          <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
            <div className="space-y-1.5 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3.5">
              <label className="text-sm font-medium pisa-text-primary">单张图片大小上限</label>
              <InputNumber
                className="w-full"
                min={1}
                max={100}
                precision={0}
                value={draft.imageMaxSizeMb}
                onChange={(val) =>
                  setDraft({ ...draft, imageMaxSizeMb: typeof val === "number" ? val : 10 })
                }
                addonAfter="MB"
              />
              <p className="text-xs pisa-text-tertiary">
                范围 1–100 MB，默认 10 MB。客户端默认压缩为 WebP 90%（最长边 1920px），GIF 与小于 300KB 自动保持原图。
              </p>
            </div>

            <div className="space-y-1.5 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3.5">
              <label className="text-sm font-medium pisa-text-primary">单个文件大小上限</label>
              <InputNumber
                className="w-full"
                min={1}
                max={5120}
                precision={0}
                value={draft.fileMaxSizeMb}
                onChange={(val) =>
                  setDraft({ ...draft, fileMaxSizeMb: typeof val === "number" ? val : 1024 })
                }
                addonAfter="MB"
              />
              <p className="text-xs pisa-text-tertiary">
                范围 1–5120 MB（5 GB），默认 1024 MB（1 GB）。大文件直传公开桶自动走 R2 分片上传。
              </p>
            </div>
          </div>

          <div className="space-y-3 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className="text-sm font-medium pisa-text-primary">文件类型限制模式（图片与文件共用）</div>
                <p className="mt-0.5 text-xs pisa-text-tertiary">
                  {draft.attachmentFilterMode === "blacklist"
                    ? "黑名单模式：名单中的扩展名禁止发送；名单为空时允许所有类型。"
                    : "白名单模式：仅名单中的扩展名允许发送；名单为空时禁止发送任何图片与文件。"}
                </p>
              </div>
              <Radio.Group
                value={draft.attachmentFilterMode}
                onChange={(e) =>
                  setDraft({
                    ...draft,
                    attachmentFilterMode: e.target.value as ImAttachmentFilterMode,
                  })
                }
                optionType="button"
                buttonStyle="solid"
              >
                <Radio.Button value="blacklist">黑名单模式</Radio.Button>
                <Radio.Button value="whitelist">白名单模式</Radio.Button>
              </Radio.Group>
            </div>

            <div className="space-y-1.5">
              <label className="text-xs font-medium pisa-text-secondary">
                {draft.attachmentFilterMode === "blacklist" ? "禁止发送的扩展名列表" : "允许发送的扩展名列表"}
              </label>
              <Select
                mode="tags"
                allowClear
                className="w-full"
                placeholder="输入扩展名回车添加（如 exe、apk、pdf、jpg），不区分大小写与前导点号…"
                options={COMMON_ATTACHMENT_EXT_OPTIONS}
                value={draft.attachmentFilterTypes}
                onChange={(values: string[]) => {
                  const normalized: string[] = [];
                  const seen = new Set<string>();
                  for (const item of values) {
                    const ext = normalizeExtension(item);
                    if (ext && !seen.has(ext)) {
                      seen.add(ext);
                      normalized.push(ext);
                    }
                  }
                  setDraft({ ...draft, attachmentFilterTypes: normalized });
                }}
              />
              <p className="text-xs pisa-text-tertiary">
                最多支持 200 项；自动归一化为小写无点号格式，jpg 与 jpeg 自动互认，配置保存后实时同步给客户端。
              </p>
            </div>
          </div>
        </div>
      </section>

      {/* Modal 1：复用 AdminUserPicker 选择作者系统账号 */}
      <Modal
        open={pickerOpen}
        centered
        width={MODAL_WIDTH.lg}
        title={
          <ModalTitle
            icon={<UserSwitchOutlined className="pisa-text-primary" />}
            title="选择作者系统账号"
          />
        }
        onCancel={() => setPickerOpen(false)}
        onOk={handleConfirmPicker}
        okText="确定选择"
        okButtonProps={{ disabled: pickerSelected.length === 0 }}
        cancelText="取消"
        destroyOnClose
      >
        <div className="pt-2">
          <AdminUserPicker
            selected={pickerSelected}
            onChange={setPickerSelected}
            maxSelection={1}
          />
        </div>
      </Modal>

      {/* Modal 2：换绑作者二次确认 */}
      <Modal
        open={rebindModalOpen}
        centered
        width={MODAL_WIDTH.sm}
        title={
          <ModalTitle
            icon={<ExclamationCircleOutlined className="text-amber-500" />}
            title="确认换绑官方作者账号"
          />
        }
        onCancel={() => {
          setRebindModalOpen(false);
          setPendingAuthor(null);
        }}
        onOk={handleConfirmRebind}
        okText="确认换绑"
        okButtonProps={{ danger: true }}
        cancelText="取消"
        destroyOnClose
      >
        <div className="space-y-3 pt-2 text-sm">
          <Alert
            type="warning"
            showIcon
            message={`将递增 authorEpoch（#${serverConfig.authorEpoch} → #${serverConfig.authorEpoch + 1}）`}
          />
          <ul className="list-disc space-y-1.5 pl-5 text-xs pisa-text-secondary">
            <li>现有全部活跃会话将自动转为只读历史归档，并保留归档时刻的官方资料快照。</li>
            <li>
              新作者 <b className="pisa-text-primary">{pendingAuthor?.nickname || pendingAuthor?.username}</b>{" "}
              与新收件箱不会继承前任作者的历史消息和权限。
            </li>
            <li>点击「保存配置」后正式生效，前任与新任作者的在线 IM 连接将立即断开重鉴权。</li>
          </ul>
          <Checkbox
            checked={rebindClearOverrides}
            onChange={(e) => setRebindClearOverrides(e.target.checked)}
          >
            同时清空旧的官方昵称与头像覆盖（默认推荐，防止误沿用前任资料）
          </Checkbox>
        </div>
      </Modal>
    </div>
  );
}
