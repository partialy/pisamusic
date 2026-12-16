import { Avatar, Badge, Empty, Input, Pagination, Segmented, Spin, Tag } from "antd";
import { SearchOutlined } from "@ant-design/icons";
import type { ImAdminInboxFilter, ImConversation } from "../../types/im";

interface ImConversationListProps {
  conversations: ImConversation[];
  total: number;
  page: number;
  pageSize: number;
  loading: boolean;
  keyword: string;
  filter: ImAdminInboxFilter;
  activeConversationId: string | null;
  authorEpoch: number;
  onKeywordChange: (val: string) => void;
  onFilterChange: (val: ImAdminInboxFilter) => void;
  onPageChange: (page: number) => void;
  onSelect: (conv: ImConversation) => void;
}

const WEEKDAYS = ["周日", "周一", "周二", "周三", "周四", "周五", "周六"];

export function formatImListTime(ts: number): string {
  if (!ts) return "";
  const d = new Date(ts);
  const now = new Date();
  const startToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const startTarget = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const diffDays = Math.round((startToday - startTarget) / 86_400_000);
  if (diffDays === 0) {
    return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
  }
  if (diffDays === 1) return "昨天";
  if (diffDays > 1 && diffDays < 7) return WEEKDAYS[d.getDay()] ?? "";
  const mm = String(d.getMonth() + 1).padStart(2, "0");
  const dd = String(d.getDate()).padStart(2, "0");
  if (d.getFullYear() === now.getFullYear()) return `${mm}/${dd}`;
  return `${d.getFullYear()}/${mm}/${dd}`;
}

export default function ImConversationList({
  conversations,
  total,
  page,
  pageSize,
  loading,
  keyword,
  filter,
  activeConversationId,
  authorEpoch,
  onKeywordChange,
  onFilterChange,
  onPageChange,
  onSelect,
}: ImConversationListProps) {
  return (
    <div className="flex h-full min-h-0 flex-col border-r border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)]">
      <div className="space-y-2.5 border-b border-[var(--pisa-page-line)] p-3">
        <Input
          allowClear
          prefix={<SearchOutlined className="pisa-text-tertiary" />}
          placeholder="搜索用户昵称或系统 ID…"
          value={keyword}
          onChange={(e) => onKeywordChange(e.target.value)}
        />
        <Segmented<ImAdminInboxFilter>
          block
          size="small"
          value={filter}
          onChange={(val) => onFilterChange(val)}
          options={[
            { label: "全部", value: "all" },
            { label: "未读", value: "unread" },
            { label: "在线用户", value: "online" },
            { label: "已禁言", value: "muted" },
          ]}
        />
      </div>

      <div className="min-h-0 flex-1 overflow-y-auto">
        {loading && conversations.length === 0 ? (
          <div className="flex h-48 items-center justify-center">
            <Spin />
          </div>
        ) : conversations.length === 0 ? (
          <div className="px-4 py-12">
            <Empty
              image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={keyword || filter !== "all" ? "未找到符合条件的用户会话" : "当前作者周期暂无用户消息"}
            />
          </div>
        ) : (
          conversations.map((conv) => {
            const selected = conv.id === activeConversationId;
            const name = conv.peerProfile.displayName || "用户";
            const initial = name.trim().slice(0, 1) || "用";
            const online = Boolean(conv.presence?.online);
            const muted = Boolean(conv.muted?.muted);
            const lastTime = conv.lastMessage?.createdAt ? formatImListTime(conv.lastMessage.createdAt) : "";
            const preview = conv.lastMessage?.preview || "暂无消息";

            return (
              <button
                key={conv.rowKey}
                type="button"
                onClick={() => onSelect(conv)}
                className={`flex w-full cursor-pointer items-center gap-3 border-0 border-b border-[var(--pisa-page-line)] px-3.5 py-3 text-left transition-colors ${
                  selected
                    ? "bg-neutral-100 dark:bg-neutral-800/90"
                    : "bg-transparent hover:bg-[var(--pisa-page-hover)]"
                }`}
              >
                <div className="relative shrink-0">
                  <Avatar
                    size={42}
                    src={conv.peerProfile.avatarUrl || undefined}
                    className="bg-neutral-900 font-semibold text-white dark:bg-neutral-100 dark:text-neutral-900"
                  >
                    {initial}
                  </Avatar>
                  {online && (
                    <span
                      title="用户当前在线"
                      className="absolute bottom-0 right-0 h-2.5 w-2.5 rounded-full border-2 border-[var(--pisa-page-surface)] bg-emerald-500"
                    />
                  )}
                </div>

                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-1.5">
                    <span className="truncate text-[13.5px] font-semibold pisa-text-primary">{name}</span>
                    {muted && (
                      <Tag color="red" className="!m-0 !px-1 !text-[10px] !leading-[16px]">
                        禁言
                      </Tag>
                    )}
                  </div>
                  <div className="mt-0.5 truncate text-xs pisa-text-secondary">{preview}</div>
                </div>

                <div className="flex shrink-0 flex-col items-end gap-1.5">
                  <span className="text-[11px] tabular-nums pisa-text-tertiary">{lastTime}</span>
                  <Badge
                    count={conv.unreadCount}
                    overflowCount={99}
                    size="small"
                    style={{ boxShadow: "none" }}
                  />
                </div>
              </button>
            );
          })
        )}
      </div>

      <div className="flex items-center justify-between gap-2 border-t border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3 py-2 text-xs pisa-text-secondary">
        <span>Epoch #{authorEpoch} · 共 {total} 条</span>
        {total > pageSize && (
          <Pagination
            simple
            size="small"
            current={page}
            pageSize={pageSize}
            total={total}
            onChange={onPageChange}
          />
        )}
      </div>
    </div>
  );
}
