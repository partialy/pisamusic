
import { useCallback, useEffect, useRef, useState } from "react";
import { Alert, Button, Drawer, List, Pagination, Space, Tag, Typography } from "antd";
import { listFaqComments, moderateFaqComment } from "../../api/faqs";
import type { FaqPage, FaqSummary, QaComment } from "../../types/faq";

type Props = { item: FaqSummary; onClose: () => void };
const PAGE_SIZE = 20;

export function FaqCommentsDrawer({ item, onClose }: Props) {
  const [root, setRoot] = useState<QaComment | null>(null);
  const [offset, setOffset] = useState(0);
  const [rootOffset, setRootOffset] = useState(0);
  const [page, setPage] = useState<FaqPage<QaComment>>();
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");
  const generation = useRef(0);
  const moderationLock = useRef(false);

  const load = useCallback(async () => {
    const request = ++generation.current;
    setLoading(true);
    setError("");
    try {
      const result = await listFaqComments(item.id, offset, PAGE_SIZE, root?.id);
      if (request === generation.current) setPage(result);
    } catch (failure) {
      if (request === generation.current) setError(failure instanceof Error ? failure.message : "加载评论失败");
    } finally {
      if (request === generation.current) setLoading(false);
    }
  }, [item.id, offset, root?.id]);

  useEffect(() => {
    void load();
    return () => { generation.current++; };
  }, [load]);

  async function moderate(comment: QaComment) {
    if (moderationLock.current) return;
    moderationLock.current = true;
    setBusy(comment.id);
    setError("");
    try {
      await moderateFaqComment(comment.id, comment.hidden ? "visible" : "hidden");
      await load();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "审核操作失败");
    } finally {
      moderationLock.current = false;
      setBusy("");
    }
  }

  function openReplies(comment: QaComment) {
    setRootOffset(offset);
    setOffset(0);
    setPage(undefined);
    setRoot(comment);
  }

  return (
    <Drawer open title={"评论管理 · " + item.title} width="min(760px, 100vw)" onClose={onClose}>
      {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={() => void load()}>重试</Button>} />}
      {root && <Space className="mb-3" wrap>
        <Button onClick={() => { setRoot(null); setOffset(rootOffset); setPage(undefined); }}>返回主评论</Button>
        <Typography.Text type="secondary">{root.authorNickname}的评论</Typography.Text>
      </Space>}
      <List<QaComment> rowKey="id" loading={loading} dataSource={page?.list ?? []} locale={{ emptyText: "暂无评论" }}
        renderItem={comment => (
          <List.Item>
            <div className="w-full min-w-0 space-y-2">
              <Space wrap>
                <Typography.Text strong>{comment.authorNickname}</Typography.Text>
                <Typography.Text type="secondary">{new Date(comment.createdAt).toLocaleString("zh-CN", { hour12: false })}</Typography.Text>
                {comment.hidden && <Tag>已隐藏</Tag>}
              </Space>
              <p className="whitespace-pre-wrap break-words">{comment.replyToNickname && "回复 " + comment.replyToNickname + " · "}{comment.content}</p>
              <Space wrap>
                {!root && Boolean(comment.replyCount) && <Button size="small" disabled={Boolean(busy)}
                  onClick={() => openReplies(comment)}>查看 {comment.replyCount} 条回复</Button>}
                <Button size="small" danger={!comment.hidden} loading={busy === comment.id} disabled={Boolean(busy)}
                  onClick={() => void moderate(comment)}>
                  {comment.hidden ? "恢复" : "隐藏"}
                </Button>
              </Space>
            </div>
          </List.Item>
        )} />
      <Pagination className="mt-4" current={offset / PAGE_SIZE + 1} pageSize={PAGE_SIZE} total={page?.total ?? 0}
        showSizeChanger={false} onChange={pageNumber => setOffset((pageNumber - 1) * PAGE_SIZE)} />
    </Drawer>
  );
}
