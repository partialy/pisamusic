import { useEffect, useState } from "react";
import { Alert, Button, Modal, Skeleton, Table, Tag } from "antd";
import { deleteFiles, previewBatchFileDeletion, type BatchDeleteItem } from "../../api/files";
import type { FileRecordInfo } from "../../types/config";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { formatFileSize } from "../../utils/fileRecords";

const statuses: Record<BatchDeleteItem["status"], [string, string]> = {
  ready: ["可删除", "processing"], blocked: ["受保护", "warning"], missing: ["不存在", "default"],
  "already-deleted": ["已删除", "default"], deleted: ["删除成功", "success"], pending: ["已登记回收", "processing"], failed: ["失败", "error"],
};

export default function FileBatchDeleteModal({ files, onClose, onChanged }: {
  files: FileRecordInfo[]; onClose: () => void; onChanged: () => void;
}) {
  const [items, setItems] = useState<BatchDeleteItem[]>();
  const [result, setResult] = useState<BatchDeleteItem[]>();
  const [loading, setLoading] = useState(true);
  const [deleting, setDeleting] = useState(false);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const request = new AbortController();
    setLoading(true);
    setError("");
    void previewBatchFileDeletion(files.map(file => file.id), request.signal)
      .then(data => { if (!request.signal.aborted) setItems(data.items); })
      .catch(err => { if (!request.signal.aborted) setError(err instanceof Error ? err.message : "预检失败"); })
      .finally(() => { if (!request.signal.aborted) setLoading(false); });
    return () => request.abort();
  }, [files, attempt]);

  const eligible = items?.filter(item => item.status === "ready") ?? [];
  async function confirm() {
    if (deleting || !eligible.length) return;
    setDeleting(true);
    setError("");
    try {
      const data = await deleteFiles(eligible.map(item => item.id));
      const updates = new Map(data.items.map(item => [item.id, item]));
      setResult(items?.map(item => updates.get(item.id) ?? item));
      onChanged();
    } catch (err) {
      setError(err instanceof Error ? err.message : "批量删除失败");
      onChanged();
    } finally { setDeleting(false); }
  }

  const visible = result ?? items;
  return <Modal open width={MODAL_WIDTH.lg} title={<ModalTitle title={result ? "批量删除结果" : "确认批量删除"} />}
    onCancel={onClose} closable={!deleting} keyboard={!deleting} maskClosable={!deleting}
    footer={result ? <Button onClick={onClose}>关闭</Button> : [
      <Button key="cancel" autoFocus disabled={deleting} onClick={onClose}>取消</Button>,
      <Button key="delete" type="primary" danger loading={deleting} disabled={loading || !eligible.length}
        onClick={() => void confirm()}>确认删除</Button>,
    ]}>
    {error && <Alert type="error" showIcon message={error} className="!mb-3"
      action={!items && !loading && <Button size="small" onClick={() => setAttempt(value => value + 1)}>重试预检</Button>} />}
    {loading ? <Skeleton active /> : visible && <>
      <Alert className="!mb-3" showIcon type={result ? "info" : "warning"}
        message={result
          ? `删除成功 ${result.filter(item => item.status === "deleted").length} 项，待回收 ${result.filter(item => item.status === "pending").length} 项，失败 ${result.filter(item => item.status === "failed").length} 项`
          : `已选 ${files.length} 项，可删除 ${eligible.length} 项，共 ${formatFileSize(eligible.reduce((size, item) => size + item.fileSize, 0))}`}
        description={result ? undefined : "确认后将删除可处理的对象存储文件，此操作无法撤销。"} />
      <Table<BatchDeleteItem> rowKey="id" size="small" bordered dataSource={visible} pagination={false} scroll={{ y: 300 }}
        columns={[
          { title: "文件名", dataIndex: "fileName", ellipsis: true },
          { title: "大小", dataIndex: "fileSize", width: 90, render: formatFileSize },
          { title: "状态", dataIndex: "status", width: 110, render: (status: BatchDeleteItem["status"]) =>
            <Tag color={statuses[status][1]}>{statuses[status][0]}</Tag> },
          { title: "说明", dataIndex: "reason", width: 220, render: reason => reason || "—" },
        ]} />
    </>}
  </Modal>;
}
