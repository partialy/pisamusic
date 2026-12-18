import { useRef, useState } from "react";
import { Alert, Button, Empty, Input, InputNumber, Modal, Progress, Space, Switch, Tag, message } from "antd";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  PlusOutlined,
  UnorderedListOutlined,
} from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { batchCreateFaqs, FaqApiError } from "../../api/faqs";
import type { FaqBatchDraft, FaqBatchRow } from "../../types/faq";
import {
  applyFaqBatchResult,
  clearFaqBatchSession,
  faqDraftError,
  newFaqBatchDraft,
  splitFaqBatches,
  storeFaqBatchSession,
  type FaqBatchSession,
} from "../../utils/faqBatch";
import { PmDocEditor } from "../pmDoc/PmDocEditor";

const LABELS = { pending: "待保存", failed: "保存失败", uncertain: "结果待确认", conflict: "标识冲突", saved: "已保存" } as const;
const COLORS = { pending: "default", failed: "red", uncertain: "orange", conflict: "red", saved: "green" } as const;
const rowFor = (draft: FaqBatchDraft): FaqBatchRow => ({ draft, status: "pending", message: "" });

type Props = {
  mode: "manual" | "import";
  initialDrafts?: FaqBatchDraft[];
  restored?: FaqBatchSession;
  onClose: () => void;
  onSaved: () => void;
};

export function FaqBatchEditModal({ mode, initialDrafts, restored, onClose, onSaved }: Props) {
  const [modal, modalHolder] = Modal.useModal();
  const [rows, setRows] = useState<FaqBatchRow[]>(() => restored?.rows ?? (initialDrafts ?? [newFaqBatchDraft()]).map(rowFor));
  const rowsRef = useRef(rows);
  const persist = useRef(Boolean(restored));
  const lock = useRef(false);
  const [selected, setSelected] = useState(rows[0]?.draft.id ?? "");
  const [saving, setSaving] = useState(false);
  const [notice, setNotice] = useState("");
  const [storageFailed, setStorageFailed] = useState(false);
  const [maxItems, setMaxItems] = useState(5);

  const limit = mode === "manual" ? 5 : 99;
  const current = rows.find((row) => row.draft.id === selected);
  const savedCount = rows.filter((row) => row.status === "saved").length;
  const uncertainCount = rows.filter((row) => row.status === "uncertain").length;
  const failedCount = rows.filter((row) => row.status === "failed" || row.status === "conflict").length;
  const pendingCount = rows.length - savedCount - uncertainCount - failedCount;
  const editable = Boolean(current) && !saving && (current?.status === "pending" || current?.status === "failed");

  function updateRows(next: FaqBatchRow[]) {
    rowsRef.current = next;
    setRows(next);
    if (persist.current && !storeFaqBatchSession({ mode, rows: next })) setStorageFailed(true);
  }

  function patch(value: Partial<FaqBatchDraft>) {
    if (!editable || lock.current) return;
    updateRows(
      rowsRef.current.map((row) =>
        row.draft.id === selected
          ? { draft: { ...row.draft, ...value }, status: "pending", message: "" }
          : row,
      ),
    );
  }

  function add() {
    if (lock.current || rowsRef.current.length >= limit) return;
    const row = rowFor(newFaqBatchDraft());
    updateRows([...rowsRef.current, row]);
    setSelected(row.draft.id);
  }

  function remove() {
    if (!current || lock.current || current.status === "saved") return;
    const act = () => {
      const index = rowsRef.current.findIndex((r) => r.draft.id === selected);
      const next = rowsRef.current.filter((r) => r.draft.id !== selected);
      updateRows(next);
      setSelected(next[Math.min(index, next.length - 1)]?.draft.id ?? "");
    };
    if (current.status === "uncertain" || current.status === "conflict") {
      modal.confirm({
        title: "移除待核对问题？",
        content: "这不会删除数据库中的记录。若请求此前已成功，问题仍然存在。",
        okText: "移除草稿",
        cancelText: "取消",
        onOk: act,
      });
    } else {
      act();
    }
  }

  function move(delta: number) {
    if (lock.current || !current) return;
    const next = [...rowsRef.current];
    const i = next.findIndex((r) => r.draft.id === selected);
    const j = i + delta;
    if (j < 0 || j >= next.length) return;
    [next[i], next[j]] = [next[j], next[i]];
    updateRows(next);
  }

  function close() {
    if (lock.current) return;
    const finish = () => {
      clearFaqBatchSession();
      onClose();
    };
    if (rows.some((row) => row.status !== "saved")) {
      modal.confirm({
        title: "放弃未完成的批量编辑？",
        content: "尚未提交的草稿将丢弃，已经保存或结果待确认的数据库记录不会回滚。",
        okText: "放弃编辑",
        okButtonProps: { danger: true },
        cancelText: "继续编辑",
        onOk: finish,
      });
    } else {
      finish();
    }
  }

  async function save() {
    if (lock.current) return;
    const start = rowsRef.current;
    const eligible = start.filter((row) => row.status !== "saved" && row.status !== "conflict");
    if (!eligible.length) return;
    lock.current = true;
    setSaving(true);
    setNotice("");
    persist.current = true;
    let changed = false;
    try {
      const checked = start.map((row) => {
        if (row.status === "saved" || row.status === "uncertain" || row.status === "conflict") return row;
        const error = faqDraftError(row.draft);
        return error ? { ...row, status: "failed" as const, message: error } : row;
      });
      updateRows(checked);
      const items = checked
        .filter((row) => row.status === "uncertain" || ((row.status === "pending" || row.status === "failed") && !faqDraftError(row.draft)))
        .map((row) => ({ ...row.draft, title: row.draft.title.trim() }));
      if (!items.length) {
        setNotice("请先修正问题内容");
        return;
      }
      for (const batch of splitFaqBatches(items, maxItems)) {
        const ids = new Set(batch.map((item) => item.id));
        const payloads = new Map(batch.map((item) => [item.id, item]));
        // 发送前先记录原请求，页面跳转或登录过期后仍以同 UUID、同快照核对。
        const prior = rowsRef.current;
        updateRows(
          prior.map((row) =>
            ids.has(row.draft.id)
              ? { draft: payloads.get(row.draft.id)!, status: "uncertain", message: "保存结果待确认" }
              : row,
          ),
        );
        try {
          changed = true; // 即使响应丢失，也可能已有记录写入。
          const verifyOnlyIds = prior
            .filter((row) => ids.has(row.draft.id) && row.status === "uncertain")
            .map((row) => row.draft.id);
          const result = await batchCreateFaqs(batch, verifyOnlyIds);
          const next = applyFaqBatchResult(rowsRef.current, batch, result);
          updateRows(next);
          if (next.some((row) => ids.has(row.draft.id) && row.status === "uncertain")) {
            setNotice("部分保存结果待确认，已暂停后续提交。请重试核对原请求。");
            break;
          }
        } catch (error) {
          if (error instanceof FaqApiError && error.status === 413) {
            updateRows(rowsRef.current.map((row) => (ids.has(row.draft.id) ? prior.find((r) => r.draft.id === row.draft.id)! : row)));
            setMaxItems(1);
            setNotice("请求体超过服务器限制，已暂停；再次保存将按单条提交。");
          } else {
            setNotice(
              error instanceof FaqApiError && error.status === 401
                ? "登录已失效，重新登录后可恢复本标签页草稿。"
                : "请求未确认，已暂停后续提交。再次保存将只核对待确认记录，不会自动新建或覆盖。",
            );
          }
          break;
        }
      }
      const finalRows = rowsRef.current;
      const saved = finalRows.filter((row) => row.status === "saved").length;
      if (saved === finalRows.length && saved > 0) {
        clearFaqBatchSession();
        void message.success(`已保存 ${saved} 条常见问题`);
        onSaved();
        onClose();
        return;
      }
      if (changed) onSaved();
      if (saved > 0) void message.success(`已确认保存 ${saved} 条，其余问题可继续处理`);
      const next = finalRows.find((row) => row.status !== "saved");
      if (next) setSelected(next.draft.id);
    } catch {
      setNotice("批量保存失败，请检查问题内容后重试");
    } finally {
      lock.current = false;
      setSaving(false);
    }
  }

  return (
    <>
      {modalHolder}
      <Modal
        open
        centered
        title={<ModalTitle title={mode === "manual" ? "批量添加问题" : "编辑导入问题"} icon={<UnorderedListOutlined />} />}
        width={MODAL_WIDTH.xl}
        maskClosable={false}
        closable={!saving}
        keyboard={!saving}
        onCancel={close}
        footer={(
          <Space>
            <Button onClick={close} disabled={saving}>关闭</Button>
            <Button
              type="primary"
              loading={saving}
              disabled={!rows.some((r) => r.status !== "saved" && r.status !== "conflict")}
              onClick={() => void save()}
            >
              保存待处理问题
            </Button>
          </Space>
        )}
      >
        <div className={MODAL_BODY_SCROLL_CLASS}>
          <p className="m-0 text-xs pisa-text-secondary">
            仅支持文字问题；最多 {limit} 条。每批最多 5 条，成功项不会重复提交。
          </p>
          {notice && <Alert showIcon type="warning" message={notice} />}
          {storageFailed && <Alert showIcon type="warning" message="浏览器无法暂存本次草稿，请勿刷新或关闭页面。" />}
          <Space wrap>
            <Tag>待保存 {pendingCount}</Tag>
            <Tag color="green">已保存 {savedCount}</Tag>
            <Tag color="red">失败 {failedCount}</Tag>
            <Tag color="orange">待确认 {uncertainCount}</Tag>
          </Space>
          {saving && (
            <Progress
              percent={rows.length ? Math.round((savedCount / rows.length) * 100) : 0}
              status="active"
              format={() => `${savedCount}/${rows.length} 已确认`}
            />
          )}
          <div className="grid grid-cols-1 gap-4 md:grid-cols-[minmax(180px,230px)_minmax(0,1fr)]">
            <div className="min-w-0 space-y-2">
              <Button block icon={<PlusOutlined />} disabled={saving || rows.length >= limit} onClick={add}>
                新增问题（{rows.length}/{limit}）
              </Button>
              <div className="max-h-[50vh] space-y-1 overflow-y-auto pr-1">
                {rows.map((row, index) => (
                  <Button
                    key={row.draft.id}
                    block
                    disabled={saving}
                    type={row.draft.id === selected ? "primary" : "default"}
                    style={{ height: "auto", textAlign: "left", padding: "8px 10px" }}
                    onClick={() => setSelected(row.draft.id)}
                  >
                    <div className="w-full min-w-0 space-y-1">
                      <div className="truncate">{index + 1}. {row.draft.title || "未填写标题"}</div>
                      <Tag color={COLORS[row.status]}>
                        {row.status === "pending" && faqDraftError(row.draft) ? "待完善" : LABELS[row.status]}
                      </Tag>
                    </div>
                  </Button>
                ))}
              </div>
            </div>
            <div className="min-w-0 space-y-3">
              {current ? (
                <>
                  <Space wrap>
                    <Button size="small" icon={<ArrowUpOutlined />} disabled={saving || rows[0]?.draft.id === selected} onClick={() => move(-1)}>上移</Button>
                    <Button size="small" icon={<ArrowDownOutlined />} disabled={saving || rows.at(-1)?.draft.id === selected} onClick={() => move(1)}>下移</Button>
                    <Button size="small" danger icon={<DeleteOutlined />} disabled={saving || current.status === "saved"} onClick={remove}>移除</Button>
                  </Space>
                  {current.message && <Alert type={current.status === "uncertain" ? "warning" : "error"} showIcon message={current.message} />}
                  {current.status === "uncertain" && (
                    <p className="m-0 text-xs pisa-text-secondary">
                      待确认问题暂不可编辑。再次保存先核对原记录，不会新建；未查到记录时须确认后再保存。
                    </p>
                  )}
                  {current.status === "conflict" && (
                    <p className="m-0 text-xs pisa-text-secondary">
                      同一标识已有不同内容，请核对主列表；不能在此覆盖。可移除该草稿。
                    </p>
                  )}
                  <div className="space-y-3">
                    <Input
                      disabled={!editable}
                      value={current.draft.title}
                      maxLength={200}
                      addonBefore="问题标题"
                      placeholder="请输入问题标题"
                      onChange={(e) => patch({ title: e.target.value })}
                    />
                    <Space wrap size={16}>
                      <Space size={6}>
                        <span className="text-xs pisa-text-secondary">排序</span>
                        <InputNumber
                          size="small"
                          precision={0}
                          disabled={!editable}
                          value={current.draft.sortOrder}
                          onChange={(val) => patch({ sortOrder: val ?? 0 })}
                        />
                      </Space>
                      <Space size={6}>
                        <span className="text-xs pisa-text-secondary">公开显示</span>
                        <Switch
                          size="small"
                          disabled={!editable}
                          checked={current.draft.visible}
                          onChange={(visible) => patch({ visible })}
                        />
                      </Space>
                    </Space>
                    <PmDocEditor
                      key={current.draft.id}
                      value={current.draft.content}
                      preset="faq"
                      disabled={!editable}
                      showPreview={false}
                      onChange={(content) => patch({ content })}
                    />
                  </div>
                </>
              ) : (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="请选择或新增问题" />
              )}
            </div>
          </div>
        </div>
      </Modal>
    </>
  );
}
