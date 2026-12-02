import { useCallback, useEffect, useState } from "react";
import { Button, Drawer, Input, Space, Tag, Typography, message } from "antd";
import { ReloadOutlined, SendOutlined } from "@ant-design/icons";
import {
  deleteDirectMessage,
  fetchDirectMessages,
  sendDirectMessage,
} from "../../api/client";
import type {
  AdminDirectMessagePage,
  DirectMessageTargetKind,
} from "../../types/config";
import UserDirectMessagesPanel from "./UserDirectMessagesPanel";

const { Text } = Typography;

export type DirectMessageTarget = {
  kind: DirectMessageTargetKind;
  id: string;
  label: string;
};

const EMPTY_PAGE: AdminDirectMessagePage = {
  list: [],
  total: 0,
  offset: 0,
  limit: 20,
  hasMore: false,
};

const TARGET_KIND_META: Record<DirectMessageTargetKind, { label: string; color: string }> = {
  user: { label: "用户", color: "blue" },
  android_device: { label: "Android 设备", color: "green" },
  desktop_device: { label: "PC 设备", color: "cyan" },
};

type Props = {
  target: DirectMessageTarget | null;
  onClose: () => void;
};

export default function DirectMessageDrawer({ target, onClose }: Props) {
  const [content, setContent] = useState("");
  const [sending, setSending] = useState(false);
  const [loading, setLoading] = useState(false);
  const [offset, setOffset] = useState(0);
  const [page, setPage] = useState<AdminDirectMessagePage>(EMPTY_PAGE);

  const loadMessages = useCallback(
    async (currentTarget: DirectMessageTarget, nextOffset: number) => {
      setLoading(true);
      try {
        const res = await fetchDirectMessages({
          targetKind: currentTarget.kind,
          targetId: currentTarget.id,
          offset: nextOffset,
          limit: 20,
        });
        setPage(res);
      } catch (err) {
        void message.error(err instanceof Error ? err.message : "加载私信记录失败");
      } finally {
        setLoading(false);
      }
    },
    [],
  );

  useEffect(() => {
    if (!target) {
      setContent("");
      setOffset(0);
      setPage(EMPTY_PAGE);
      return;
    }
    setContent("");
    setOffset(0);
    void loadMessages(target, 0);
  }, [loadMessages, target]);

  const handleSend = async () => {
    if (!target) return;
    const normalized = content.trim();
    if (!normalized) return;

    setSending(true);
    try {
      await sendDirectMessage({
        targetKind: target.kind,
        targetId: target.id,
        content: normalized,
      });
      void message.success("私信已发送");
      setContent("");
      setOffset(0);
      await loadMessages(target, 0);
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "发送私信失败");
    } finally {
      setSending(false);
    }
  };

  const handlePageChange = (nextOffset: number) => {
    if (!target) return;
    setOffset(nextOffset);
    void loadMessages(target, nextOffset);
  };

  const handleDelete = async (id: string) => {
    if (!target) return;
    try {
      await deleteDirectMessage(id);
      void message.success("私信已删除");
      const currentPage = await fetchDirectMessages({
        targetKind: target.kind,
        targetId: target.id,
        offset,
        limit: page.limit,
      });
      if (currentPage.list.length === 0 && offset > 0) {
        const prevOffset = Math.max(0, offset - page.limit);
        setOffset(prevOffset);
        await loadMessages(target, prevOffset);
      } else {
        setPage(currentPage);
      }
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "删除私信失败");
    }
  };

  const kindMeta = target ? TARGET_KIND_META[target.kind] : TARGET_KIND_META.user;

  return (
    <Drawer
      open={Boolean(target)}
      placement="right"
      width="min(720px, 94vw)"
      onClose={sending ? undefined : onClose}
      maskClosable={!sending}
      keyboard={!sending}
      destroyOnClose
      title={
        target ? (
          <div className="flex items-center gap-2 min-w-0">
            <Tag color={kindMeta.color} style={{ marginInlineEnd: 0 }}>
              {kindMeta.label}
            </Tag>
            <span className="truncate font-semibold">{target.label}</span>
          </div>
        ) : (
          "私信操作"
        )
      }
      extra={
        target ? (
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={() => void loadMessages(target, offset)}
          >
            刷新记录
          </Button>
        ) : null
      }
    >
      {target ? (
        <div className="flex flex-col gap-4">
          {/* 发送私信区 */}
          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h3 className="pisa-panel-title">发送私信</h3>
              <Text type="secondary" className="pisa-mono" copyable={{ text: target.id }}>
                {target.id}
              </Text>
            </div>
            <div className="pisa-panel-body space-y-3">
              <Input.TextArea
                value={content}
                onChange={(event) => setContent(event.target.value)}
                onKeyDown={(event) => {
                  if ((event.metaKey || event.ctrlKey) && event.key === "Enter") {
                    event.preventDefault();
                    if (content.trim() && !sending) {
                      void handleSend();
                    }
                  }
                }}
                placeholder="输入要发送给该用户或设备的私信内容（Ctrl/Cmd + Enter 快捷发送）"
                maxLength={2000}
                showCount
                rows={4}
                disabled={sending}
              />
              <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                <Text type="secondary" className="text-xs">
                  私信删除后客户端不再拉取，不提供撤回语义
                </Text>
                <Space size={8}>
                  {content ? (
                    <Button
                      size="small"
                      disabled={sending}
                      onClick={() => setContent("")}
                    >
                      清空
                    </Button>
                  ) : null}
                  <Button
                    type="primary"
                    icon={<SendOutlined />}
                    loading={sending}
                    disabled={!content.trim()}
                    onClick={() => void handleSend()}
                  >
                    发送私信
                  </Button>
                </Space>
              </div>
            </div>
          </section>

          {/* 消息记录区 */}
          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h3 className="pisa-panel-title">消息记录</h3>
              <span className="text-xs pisa-text-tertiary">共 {page.total} 条</span>
            </div>
            <div className="pisa-panel-body">
              <UserDirectMessagesPanel
                page={page}
                loading={loading}
                onPageChange={handlePageChange}
                onDelete={(id) => void handleDelete(id)}
              />
            </div>
          </section>
        </div>
      ) : null}
    </Drawer>
  );
}
