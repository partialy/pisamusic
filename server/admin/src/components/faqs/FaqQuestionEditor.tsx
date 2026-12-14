import { useEffect, useRef, useState } from "react";
import { Alert, Button, Drawer, Input, Modal, Space, Tabs, Typography, message } from "antd";
import { discardFaqImages, publishFaqQuestion, replyFaqQuestion, unpublishFaqQuestion, uploadFaqImage } from "../../api/faqs";
import type { QaBlock, QaQuestionDetail } from "../../types/faq";
import { buildQaFaqPayload, canSaveQaFaq, createQaFaqDraft, unusedFaqFiles } from "../../utils/faqV2";
import { ContentBlocksWorkspace } from "../contentBlocks/ContentBlocksWorkspace";
import { fromQaBlocks, toQaBlocks } from "../contentBlocks/adapters";
import { capabilitiesForMode, type UnifiedBlock } from "../contentBlocks/types";
import { FaqDraftFields } from "./FaqEditModal";
import { FaqV2Preview } from "./FaqV2Preview";

const FAQ_CAPS = capabilitiesForMode("faq");

function draftFor(question: QaQuestionDetail) {
  const draft = createQaFaqDraft(question.publicFaq ?? undefined, question.draftFaqId);
  return question.publicFaq ? draft : { ...draft, title: question.title, askerName: question.askerName };
}

type Props = {
  initial: QaQuestionDetail;
  onClose: () => void;
  onSaved: (publishedChange: boolean) => void;
  onDirtyChange: (dirty: boolean) => void;
};

export function FaqQuestionEditor({ initial, onClose, onSaved, onDirtyChange }: Props) {
  const [modal, holder] = Modal.useModal();
  const [question, setQuestion] = useState(initial);
  const [draft, setDraft] = useState(() => draftFor(initial));
  const [privateReply, setPrivateReply] = useState(initial.privateReply);
  const [pending, setPending] = useState<"upload" | "reply" | "publish" | "withdraw" | null>(null);
  const [progress, setProgress] = useState(0);
  const [error, setError] = useState("");
  const [activeTab, setActiveTab] = useState<"question" | "public_blocks" | "public_meta">("question");
  const reserved = useRef(new Set<string>());
  const busy = useRef(false);
  const runtimeBlocksRef = useRef<UnifiedBlock[] | undefined>(undefined);
  const published = question.publicAvailable;
  const dirty = privateReply !== question.privateReply || JSON.stringify(draft) !== JSON.stringify(draftFor(question)) ||
    reserved.current.size > 0 || pending !== null;

  useEffect(() => { onDirtyChange(dirty); }, [dirty, onDirtyChange]);
  useEffect(() => () => onDirtyChange(false), [onDirtyChange]);

  async function cleanup(ids: string[]) {
    if (!ids.length) return;
    try {
      await discardFaqImages(draft.id, ids);
      ids.forEach(id => reserved.current.delete(id));
    } catch {
      void message.warning("未使用图片将由服务端定期清理");
    }
  }

  async function run<T>(operation: NonNullable<typeof pending>, task: () => Promise<T>): Promise<T | undefined> {
    if (busy.current) return undefined;
    busy.current = true;
    setPending(operation);
    setError("");
    try { return await task(); }
    catch (failure) {
      setError(failure instanceof Error ? failure.message : "操作失败，请重试");
      return undefined;
    } finally { busy.current = false; setPending(null); }
  }

  async function upload(file: File, onProgress?: (percent: number) => void): Promise<{ fileId: string; url: string }> {
    const result = await run("upload", async () => {
      let fileId: string | undefined;
      setProgress(0);
      try {
        return await uploadFaqImage(
          draft.id,
          file,
          (id) => { fileId = id; reserved.current.add(id); },
          (p) => { setProgress(p); onProgress?.(p); },
        );
      } catch (failure) {
        if (fileId) await cleanup([fileId]);
        throw failure;
      }
    });
    if (!result) {
      throw new Error("图片上传失败");
    }
    return result;
  }

  function handleBlocksChange(nextBlocks: QaBlock[]) {
    const prevBlocks = draft.content;
    const retained = new Set(nextBlocks.flatMap((b) => (b.type === "image" ? [b.fileId] : [])));
    const removed = prevBlocks.flatMap((b) =>
      b.type === "image" && reserved.current.has(b.fileId) && !retained.has(b.fileId) ? [b.fileId] : [],
    );
    setDraft((previous) => ({ ...previous, content: nextBlocks }));
    if (removed.length) void cleanup(removed);
  }

  function close() {
    if (busy.current) return;
    if (!dirty) { onClose(); return; }
    modal.confirm({
      title: "放弃未保存的修改？", okText: "放弃修改", cancelText: "继续编辑",
      okButtonProps: { danger: true },
      onOk: async () => { await cleanup([...reserved.current]); onClose(); },
    });
  }

  function saveReply() {
    void run("reply", async () => {
      const saved = await replyFaqQuestion(question.id, privateReply, question.updatedAt);
      setQuestion(saved);
      setPrivateReply(saved.privateReply);
      onSaved(false);
      void message.success("已保存仅提问人可见的答复");
    });
  }

  function publish() {
    void run("publish", async () => {
      const payload = buildQaFaqPayload(draft);
      const saved = await publishFaqQuestion(question.id, payload, published ? undefined : privateReply, question.updatedAt);
      await cleanup(unusedFaqFiles(payload, reserved.current));
      reserved.current.clear();
      setQuestion(saved);
      setDraft(draftFor(saved));
      setPrivateReply(saved.privateReply);
      onSaved(true);
      void message.success("公开稿已保存");
    });
  }

  function withdraw() {
    const publicFaq = question.publicFaq;
    if (!publicFaq) return;
    modal.confirm({
      title: "撤下公开内容？", content: "撤下后，提问人仍可在历史中查看原提问和私有答复。",
      okText: "撤下内容", cancelText: "取消", okButtonProps: { danger: true },
      onOk: () => run("withdraw", async () => {
        const saved = await unpublishFaqQuestion(question.id, question.updatedAt, publicFaq.updatedAt);
        setQuestion(saved);
        setDraft(previous => ({ ...previous, status: "hidden", expectedUpdatedAt: saved.publicFaq?.updatedAt }));
        onSaved(true);
        void message.success("公开内容已撤下");
      }),
    });
  }

  const unifiedBlocks = fromQaBlocks(draft.content, runtimeBlocksRef.current);
  runtimeBlocksRef.current = unifiedBlocks;

  return (
    <Drawer open width="min(1480px, 96vw)" title="处理用户提问" onClose={close} maskClosable={false}
      keyboard={pending === null} footer={
        <Space wrap>
          {!published && <Button loading={pending === "reply"} disabled={Boolean(pending) || !privateReply.trim()}
            onClick={saveReply}>仅回复（仅本人可见）</Button>}
          <Button type="primary" loading={pending === "publish"}
            disabled={Boolean(pending) || !privateReply.trim() || !canSaveQaFaq(draft)} onClick={publish}>
            {published ? "更新公开内容" : "回复并公开"}
          </Button>
          {published && <Button danger loading={pending === "withdraw"} disabled={Boolean(pending)} onClick={withdraw}>撤下公开内容</Button>}
        </Space>
      }>
      {holder}
      {error && <Alert className="mb-3" type="error" showIcon message={error} />}
      <Tabs
        activeKey={activeTab}
        onChange={(key) => setActiveTab(key as typeof activeTab)}
        items={[
          {
            key: "question",
            label: "用户提问与私有答复",
            children: (
              <section className="max-w-3xl space-y-4">
                <div className="rounded-lg border border-[var(--pisa-page-line)] p-4 space-y-2">
                  <Typography.Text type="secondary" className="text-xs">用户原始提问</Typography.Text>
                  <div className="text-base font-semibold break-words">{question.title}</div>
                  <p className="m-0 whitespace-pre-wrap break-words text-sm pisa-text-secondary">
                    {question.description || "用户仅填写了标题"}
                  </p>
                </div>
                <label className="block text-sm space-y-1.5">
                  <span className="font-medium">私有答复（仅提问人可见）</span>
                  <Input.TextArea
                    rows={8}
                    maxLength={10000}
                    showCount
                    value={privateReply}
                    disabled={Boolean(pending) || published}
                    onChange={event => setPrivateReply(event.target.value)}
                  />
                </label>
              </section>
            ),
          },
          {
            key: "public_blocks",
            label: `对外公开稿 · 答案编排 (${draft.content.length})`,
            children: (
              <div className="space-y-3">
                <Input
                  disabled={Boolean(pending)}
                  value={draft.title}
                  maxLength={200}
                  addonBefore="公开问题标题"
                  onChange={event => setDraft(previous => ({ ...previous, title: event.target.value }))}
                />
                <ContentBlocksWorkspace
                  blocks={unifiedBlocks}
                  capabilities={FAQ_CAPS}
                  disabled={Boolean(pending && pending !== "upload")}
                  imageUploader={{
                    uploading: pending === "upload",
                    uploadProgress: progress,
                    upload,
                  }}
                  onChange={(next) => {
                    runtimeBlocksRef.current = next;
                    handleBlocksChange(toQaBlocks(next));
                  }}
                  renderPreview={({ platform }) => (
                    <FaqV2Preview title={draft.title} blocks={draft.content} platform={platform} />
                  )}
                />
              </div>
            ),
          },
          {
            key: "public_meta",
            label: "对外公开稿 · 基础信息",
            children: (
              <div className="grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
                <FaqDraftFields draft={draft} disabled={Boolean(pending)} onChange={setDraft} />
                <FaqV2Preview title={draft.title} blocks={draft.content} />
              </div>
            ),
          },
        ]}
      />
    </Drawer>
  );
}
