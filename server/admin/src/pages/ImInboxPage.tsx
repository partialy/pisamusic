import { useCallback, useEffect, useState } from "react";
import { useSearchParams } from "react-router-dom";
import {
  Alert,
  Avatar,
  Badge,
  Button,
  Input,
  Modal,
  Popconfirm,
  Space,
  Table,
  Tabs,
  Tag,
  Tooltip,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  EditOutlined,
  MessageOutlined,
  PlusOutlined,
  ReloadOutlined,
  SearchOutlined,
  SettingOutlined,
  StopOutlined,
  WifiOutlined,
} from "@ant-design/icons";
import { deleteAdminImUserMute, fetchAdminImMutes } from "../api/im";
import { useAuth } from "../auth/AuthContext";
import ImChatPanel from "../components/im/ImChatPanel";
import ImConversationList from "../components/im/ImConversationList";
import ImMuteModal from "../components/im/ImMuteModal";
import { ModalTitle } from "../components/ui/ModalTitle";
import AdminUserPicker from "../components/users/AdminUserPicker";
import { MODAL_WIDTH } from "../constants/theme";
import { useImInbox } from "../hooks/useImInbox";
import { resolveAdminPageTab } from "../router/adminPageTabs";
import type { AdminUserListItem } from "../types/config";
import type { AdminImMuteItem, ImConversation, ImMuteInfo } from "../types/im";
import { formatTimestamp } from "../utils/date";
import SystemImConfigPage from "./system/SystemImConfigPage";

function useIsNarrowScreen(): boolean {
  const [narrow, setNarrow] = useState(() =>
    typeof window !== "undefined" ? window.innerWidth < 960 : false,
  );
  useEffect(() => {
    const onResize = () => setNarrow(window.innerWidth < 960);
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, []);
  return narrow;
}

function extractAdminUsername(token: string | null): string {
  if (!token) return "admin";
  try {
    const payloadSegment = token.split(".")[1];
    if (!payloadSegment) return "admin";
    const normalized = payloadSegment.replace(/-/g, "+").replace(/_/g, "/");
    const padded = normalized + "=".repeat((4 - (normalized.length % 4)) % 4);
    const json = atob(padded);
    const parsed = JSON.parse(json) as { username?: unknown; sub?: unknown };
    if (typeof parsed.username === "string" && parsed.username.trim()) return parsed.username.trim();
    if (typeof parsed.sub === "string" && parsed.sub.trim()) return parsed.sub.trim();
  } catch {
    /* ignore malformed jwt */
  }
  return "admin";
}

type ImPageTab = "inbox" | "mutes" | "config";

export default function ImInboxPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { token } = useAuth();
  const adminUsername = extractAdminUsername(token);
  const isNarrow = useIsNarrowScreen();

  const resolvedTab = (resolveAdminPageTab("imInbox", searchParams)?.value ?? "inbox") as ImPageTab;
  const [mobileShowChat, setMobileShowChat] = useState(false);

  const changeTab = useCallback(
    (nextTab: ImPageTab) => {
      const next = new URLSearchParams(searchParams);
      if (nextTab === "inbox") {
        next.delete("tab");
      } else {
        next.set("tab", nextTab);
      }
      next.delete("section");
      setSearchParams(next, { replace: true });
    },
    [searchParams, setSearchParams],
  );

  const inbox = useImInbox(true, adminUsername);

  // 禁言弹窗（会话页与禁言名单页共用）
  const [muteModalTarget, setMuteModalTarget] = useState<{
    userId: string;
    displayName: string;
    currentMute: ImMuteInfo | null;
  } | null>(null);

  // 禁言名单表状态
  const [muteKeyword, setMuteKeyword] = useState("");
  const [mutePage, setMutePage] = useState(1);
  const [muteRows, setMuteRows] = useState<AdminImMuteItem[]>([]);
  const [muteTotal, setMuteTotal] = useState(0);
  const [muteLoading, setMuteLoading] = useState(false);

  // 新增禁言选人弹窗
  const [addMutePickerOpen, setAddMutePickerOpen] = useState(false);
  const [addMutePicked, setAddMutePicked] = useState<AdminUserListItem[]>([]);

  const loadMuteTable = useCallback(async () => {
    setMuteLoading(true);
    try {
      const res = await fetchAdminImMutes({
        keyword: muteKeyword.trim() || undefined,
        activeOnly: true,
        offset: (mutePage - 1) * 20,
        limit: 20,
      });
      setMuteRows(res.list);
      setMuteTotal(res.total);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "加载禁言名单失败");
    } finally {
      setMuteLoading(false);
    }
  }, [muteKeyword, mutePage]);

  useEffect(() => {
    if (resolvedTab === "mutes") {
      void loadMuteTable();
    }
  }, [resolvedTab, loadMuteTable]);

  const handleSelectConversation = (conv: ImConversation) => {
    inbox.selectConversation(conv.id);
    if (isNarrow) setMobileShowChat(true);
  };

  const handleUnmuteFromTable = async (userId: string) => {
    try {
      await deleteAdminImUserMute(userId);
      message.success("已解除用户 IM 禁言");
      void loadMuteTable();
    } catch (err) {
      message.error(err instanceof Error ? err.message : "解除禁言失败");
    }
  };

  const wsBadgeMeta = {
    connected: { color: "green", text: "/im-admin 已连接" },
    connecting: { color: "default", text: "/im-admin 连接中…" },
    reconnecting: { color: "orange", text: "/im-admin 重连补偿中…" },
    disconnected: { color: "default", text: "/im-admin 未连接" },
  }[inbox.connectionState];

  const muteColumns: ColumnsType<AdminImMuteItem> = [
    {
      title: "用户",
      key: "user",
      render: (_v, item) => (
        <div className="flex items-center gap-2.5">
          <Avatar
            size={32}
            src={item.user.avatarUrl || undefined}
            className="shrink-0 bg-neutral-900 font-semibold text-white dark:bg-neutral-100 dark:text-neutral-900"
          >
            {(item.user.displayName || "用").slice(0, 1)}
          </Avatar>
          <div className="min-w-0">
            <div className="truncate font-medium pisa-text-primary">{item.user.displayName}</div>
            <div className="truncate font-mono text-xs pisa-text-tertiary">{item.userId}</div>
          </div>
        </div>
      ),
    },
    {
      title: "禁言时长 / 到期时间",
      key: "duration",
      width: 210,
      render: (_v, item) =>
        item.forever ? (
          <Tag color="red">永久禁言</Tag>
        ) : (
          <Tag color="orange">
            限时至 {item.mutedUntil ? formatTimestamp(item.mutedUntil) : "—"}
          </Tag>
        ),
    },
    {
      title: "禁言原因（向用户中文展示）",
      dataIndex: "reason",
      ellipsis: true,
      render: (val: string) => val || <span className="pisa-text-tertiary">未填写原因</span>,
    },
    {
      title: "操作管理员",
      dataIndex: "updatedBy",
      width: 140,
      render: (val: string) => <Tag>{val || "—"}</Tag>,
    },
    {
      title: "更新时间",
      dataIndex: "updatedAt",
      width: 170,
      render: (val: number) => (
        <span className="font-mono text-xs pisa-text-secondary">
          {val ? formatTimestamp(val) : "—"}
        </span>
      ),
    },
    {
      title: "操作",
      key: "actions",
      width: 110,
      render: (_v, item) => (
        <Space size={4}>
          <Tooltip title="编辑禁言">
            <Button
              type="link"
              size="small"
              icon={<EditOutlined />}
              onClick={() =>
                setMuteModalTarget({
                  userId: item.userId,
                  displayName: item.user.displayName,
                  currentMute: {
                    muted: item.muted,
                    mutedUntil: item.mutedUntil,
                    forever: item.forever,
                    reason: item.reason,
                    updatedBy: item.updatedBy,
                    updatedAt: item.updatedAt,
                  },
                })
              }
            />
          </Tooltip>
          <Popconfirm
            title="确认解除该用户的 IM 禁言？"
            okText="解除"
            cancelText="取消"
            onConfirm={() => void handleUnmuteFromTable(item.userId)}
          >
            <Tooltip title="解除禁言">
              <Button type="link" size="small" danger icon={<DeleteOutlined />} />
            </Tooltip>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const cfg = inbox.config;
  const authorInvalid = Boolean(cfg && (!cfg.authorUserId || cfg.authorAccount?.banned || cfg.authorEpoch <= 0));

  return (
    <div className="pisa-page flex h-full min-h-0 flex-col">
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">联系作者</h1>
          <p className="pisa-page-desc">
            以当前绑定官方作者身份实时查看与回复用户消息，管理禁言名单与即时通讯配置，与作者 PM 端双向同步。
          </p>
        </div>
        <Space wrap size={8}>
          <Tooltip title={inbox.socketError || "实时通道仅在本页面保持连接"}>
            <Tag
              color={wsBadgeMeta.color}
              icon={<WifiOutlined />}
              className="!m-0 cursor-pointer"
              onClick={() => {
                if (inbox.connectionState === "disconnected") inbox.reconnectSocket();
              }}
            >
              {wsBadgeMeta.text}
            </Tag>
          </Tooltip>
          {cfg?.effectiveOfficialProfile && (
            <Tag className="!m-0">
              当前作者：{cfg.effectiveOfficialProfile.displayName}（Epoch #{cfg.authorEpoch}）
            </Tag>
          )}
          {resolvedTab !== "config" && (
            <Button size="small" icon={<ReloadOutlined />} onClick={() => void inbox.refreshAll()}>
              刷新
            </Button>
          )}
        </Space>
      </header>

      {resolvedTab !== "config" && cfg && !cfg.enabled && (
        <Alert
          showIcon
          type="warning"
          message="即时通讯功能当前已关闭"
          description="您仍可查阅当前作者周期的历史会话，但暂不可向用户发送新消息。"
          action={
            <Button size="small" type="primary" onClick={() => changeTab("config")}>
              前往开启
            </Button>
          }
        />
      )}

      {resolvedTab !== "config" && authorInvalid && (
        <Alert
          showIcon
          type="error"
          message="尚未绑定有效作者账号（或作者账号已被封禁）"
          description="请先在「联系作者配置」中选择有效且未封禁的系统账号作为作者。"
          action={
            <Button size="small" type="primary" onClick={() => changeTab("config")}>
              前往配置
            </Button>
          }
        />
      )}

      <Tabs
        activeKey={resolvedTab}
        onChange={(k) => changeTab(k as ImPageTab)}
        items={[
          {
            key: "inbox",
            label: (
              <Space size={6}>
                <MessageOutlined />
                <span>消息会话</span>
                {inbox.totalUnreadOnPage > 0 && <Badge count={inbox.totalUnreadOnPage} size="small" />}
              </Space>
            ),
          },
          {
            key: "mutes",
            label: (
              <Space size={6}>
                <StopOutlined />
                <span>IM 禁言名单</span>
              </Space>
            ),
          },
          {
            key: "config",
            label: (
              <Space size={6}>
                <SettingOutlined />
                <span>联系作者配置</span>
              </Space>
            ),
          },
        ]}
      />

      {resolvedTab === "inbox" ? (
        <div
          className="grid min-h-[540px] flex-1 overflow-hidden rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)]"
          style={{
            gridTemplateColumns: isNarrow ? "1fr" : "336px minmax(0, 1fr)",
            height: "calc(100vh - 245px)",
          }}
        >
          {(!isNarrow || !mobileShowChat) && (
            <ImConversationList
              conversations={inbox.conversations}
              total={inbox.conversationsTotal}
              page={inbox.page}
              pageSize={inbox.pageSize}
              loading={inbox.conversationsLoading}
              keyword={inbox.keyword}
              filter={inbox.filter}
              activeConversationId={inbox.activeConversationId}
              authorEpoch={cfg?.authorEpoch ?? 0}
              onKeywordChange={inbox.setKeyword}
              onFilterChange={inbox.setFilter}
              onPageChange={inbox.setPage}
              onSelect={handleSelectConversation}
            />
          )}

          {(!isNarrow || mobileShowChat) && (
            <ImChatPanel
              config={cfg}
              adminUsername={adminUsername}
              conversation={inbox.activeConversation}
              messages={inbox.messages}
              loading={inbox.messagesLoading}
              loadingOlder={inbox.loadingOlder}
              hasMore={inbox.messagesHasMore}
              peerLastReadSeq={inbox.peerLastReadSeq}
              incomingNewCount={inbox.incomingNewCount}
              showMobileBack={isNarrow}
              onMobileBack={() => setMobileShowChat(false)}
              onNearBottomChange={inbox.setNearBottom}
              onLoadOlder={inbox.loadOlderMessages}
              onSend={(text) => inbox.sendReply(text)}
              onSendAttachment={(file, kind, original) => inbox.sendAttachment(file, kind, original)}
              onRetry={inbox.retryMessage}
              onModerate={(messageId, action) => inbox.moderateMessage(messageId, action)}
              onOpenMute={() => {
                if (!inbox.activeConversation) return;
                setMuteModalTarget({
                  userId: inbox.activeConversation.peerProfile.userId,
                  displayName: inbox.activeConversation.peerProfile.displayName,
                  currentMute: inbox.activeConversation.muted ?? null,
                });
              }}
              onMuteQuickCleared={() => {
                void inbox.refreshAll();
              }}
            />
          )}
        </div>
      ) : resolvedTab === "mutes" ? (
        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h2 className="pisa-panel-title">生效中的 IM 禁言名单</h2>
            <Space wrap>
              <Input
                allowClear
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                placeholder="搜索用户昵称或 UID…"
                value={muteKeyword}
                onChange={(e) => {
                  setMuteKeyword(e.target.value);
                  setMutePage(1);
                }}
                style={{ width: 220 }}
              />
              <Button icon={<ReloadOutlined />} onClick={() => void loadMuteTable()}>
                刷新
              </Button>
              <Button
                type="primary"
                icon={<PlusOutlined />}
                onClick={() => {
                  setAddMutePicked([]);
                  setAddMutePickerOpen(true);
                }}
              >
                新增禁言用户
              </Button>
            </Space>
          </div>
          <div className="pisa-panel-body">
            <Table<AdminImMuteItem>
              size="middle"
              bordered
              rowKey="userId"
              loading={muteLoading}
              columns={muteColumns}
              dataSource={muteRows}
              scroll={{ x: 760 }}
              pagination={{
                current: mutePage,
                pageSize: 20,
                total: muteTotal,
                showSizeChanger: false,
                showTotal: (t) => `共 ${t} 位受限用户`,
                onChange: setMutePage,
              }}
            />
          </div>
        </section>
      ) : (
        <SystemImConfigPage onSaved={() => void inbox.refreshAll()} />
      )}

      {/* 禁言编辑/设置弹窗 */}
      <ImMuteModal
        open={Boolean(muteModalTarget)}
        userId={muteModalTarget?.userId ?? ""}
        userDisplayName={muteModalTarget?.displayName ?? ""}
        currentMute={muteModalTarget?.currentMute ?? null}
        onCancel={() => setMuteModalTarget(null)}
        onUpdated={() => {
          setMuteModalTarget(null);
          void inbox.refreshAll();
          if (resolvedTab === "mutes") void loadMuteTable();
        }}
      />

      {/* 新增禁言选人弹窗（复用 AdminUserPicker） */}
      <Modal
        open={addMutePickerOpen}
        centered
        width={MODAL_WIDTH.lg}
        title={<ModalTitle icon={<StopOutlined className="text-rose-500" />} title="选择需要禁言的用户" />}
        onCancel={() => setAddMutePickerOpen(false)}
        onOk={() => {
          const picked = addMutePicked[0];
          if (!picked) return;
          setAddMutePickerOpen(false);
          setMuteModalTarget({
            userId: picked.id,
            displayName: picked.nickname?.trim() || picked.username,
            currentMute: null,
          });
        }}
        okText="下一步"
        okButtonProps={{ disabled: addMutePicked.length === 0 }}
        cancelText="取消"
        destroyOnClose
      >
        <div className="pt-2">
          <AdminUserPicker
            selected={addMutePicked}
            onChange={setAddMutePicked}
            maxSelection={1}
          />
        </div>
      </Modal>
    </div>
  );
}
