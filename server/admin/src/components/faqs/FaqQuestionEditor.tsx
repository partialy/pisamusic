
import { useEffect, useRef, useState } from "react";
import { Alert, Button, Drawer, Input, Modal, Progress, Space, Typography, message } from "antd";
import { discardFaqImages, publishFaqQuestion, replyFaqQuestion, unpublishFaqQuestion, uploadFaqImage } from "../../api/faqs";
import type { QaQuestionDetail } from "../../types/faq";
import { buildQaFaqPayload, canSaveQaFaq, createQaFaqDraft, unusedFaqFiles } from "../../utils/faqV2";
import { FaqBlocksEditor } from "./FaqBlocksEditor";
import { FaqDraftFields } from "./FaqEditModal";
import { FaqV2Preview } from "./FaqV2Preview";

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
  const reserved = useRef(new Set<string>());
  const busy = useRef(false);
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

  async function run(operation: NonNullable<typeof pending>, task: () => Promise<void>) {
    if (busy.current) return;
    busy.current = true;
    setPending(operation);
    setError("");
    try { await task(); }
    catch (failure) { setError(failure instanceof Error ? failure.message : "操作失败，请重试"); }
    finally { busy.current = false; setPending(null); }
  }

  async function upload(file: File) {
    if (draft.content.length >= 60) return;
    await run("upload", async () => {
      let fileId: string | undefined;
      setProgress(0);
      try {
        const result = await uploadFaqImage(draft.id, file, id => { fileId = id; reserved.current.add(id); }, setProgress);
        setDraft(previous => ({ ...previous, content: [...previous.content, {
          type: "image", fileId: result.fileId, content: result.url, alt: "", sort: previous.content.length, end_wrap: 1,
        }] }));
      } catch (failure) {
        if (fileId) await cleanup([fileId]);
        throw failure;
      }
    });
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

  return (
    <Drawer open width="min(1160px, 100vw)" title="处理用户提问" onClose={close} maskClosable={false}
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
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
        <section className="min-w-0 space-y-3">
          <h3 className="font-semibold">用户原始提问</h3>
          <Typography.Text strong className="break-words">{question.title}</Typography.Text>
          <p className="whitespace-pre-wrap break-words">{question.description || "用户仅填写了标题"}</p>
          <label className="block text-sm">私有答复（仅提问人可见）
            <Input.TextArea rows={7} maxLength={10000} showCount value={privateReply} disabled={Boolean(pending) || published}
              onChange={event => setPrivateReply(event.target.value)} />
          </label>
        </section>
        <section className="min-w-0 space-y-4">
          <h3 className="font-semibold">对外公开稿</h3>
          <FaqDraftFields draft={draft} disabled={Boolean(pending)} onChange={setDraft} />
          {pending === "upload" && <Progress percent={progress} />}
          <FaqBlocksEditor blocks={draft.content} disabled={Boolean(pending)} onUpload={upload}
            onChange={content => setDraft(previous => ({ ...previous, content }))} />
          <FaqV2Preview title={draft.title} blocks={draft.content} />
        </section>
      </div>
    </Drawer>
  );
}
