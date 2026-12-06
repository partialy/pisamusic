import { useState } from "react";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  EditOutlined,
  ImportOutlined,
  LinkOutlined,
  PlusOutlined,
} from "@ant-design/icons";
import { Button, Empty, Modal, Popconfirm, Space, Tag, Tooltip, Typography } from "antd";
import { MODAL_WIDTH } from "../../constants/theme";
import { describeAction, parseAction, type ActionBinding } from "../../shared/pmAction/protocol";
import type { DiscoverFaqItem } from "../../types/discoverNative";
import { BusinessPageLinkPicker } from "../businessPages/BusinessPageLinkPicker";
import {
  ActionBindingEditor,
  defaultActionDraft,
  serializeBinding,
  toBindingDraft,
  type BindingDraft,
} from "../pmAction/PmActionEditor";
import { ModalTitle } from "../ui/ModalTitle";
import DiscoverFaqModal from "./DiscoverFaqModal";
import FaqImportModal from "./FaqImportModal";

type Props = {
  faqs: DiscoverFaqItem[];
  faqMoreAction: ActionBinding | null;
  onChangeFaqs: (next: DiscoverFaqItem[]) => void;
  onChangeMoreAction: (next: ActionBinding | null) => void;
};

function actionSummary(binding: ActionBinding | null): string {
  if (!binding) return "默认由客户端打开业务域名 /h5/faq";
  try {
    return describeAction(parseAction(binding.default));
  } catch {
    return binding.default;
  }
}

export default function DiscoverFaqSection({
  faqs,
  faqMoreAction,
  onChangeFaqs,
  onChangeMoreAction,
}: Props) {
  const [editOpen, setEditOpen] = useState(false);
  const [importOpen, setImportOpen] = useState(false);
  const [moreOpen, setMoreOpen] = useState(false);
  const [editingItem, setEditingItem] = useState<DiscoverFaqItem | null>(null);
  const [moreDraft, setMoreDraft] = useState<BindingDraft>({ default: defaultActionDraft() });
  const [moreError, setMoreError] = useState<string | null>(null);

  const atLimit = faqs.length >= 3;

  const move = (index: number, delta: -1 | 1) => {
    const target = index + delta;
    if (target < 0 || target >= faqs.length) return;
    const copy = [...faqs];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved!);
    onChangeFaqs(copy);
  };

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs pisa-text-secondary">
          开启「常见问题」模块时需配置 1–3 条问答（当前 {faqs.length}/3）。支持从 FAQ 管理导入后独立修改。
        </span>
        <Space size={8} wrap>
          <Button
            icon={<LinkOutlined />}
            onClick={() => {
              setMoreError(null);
              setMoreDraft(
                faqMoreAction ? toBindingDraft(faqMoreAction) : { default: defaultActionDraft() },
              );
              setMoreOpen(true);
            }}
          >
            配置「全部 ›」动作
          </Button>
          <Button
            icon={<ImportOutlined />}
            disabled={atLimit}
            onClick={() => setImportOpen(true)}
          >
            从 FAQ 管理导入
          </Button>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            disabled={atLimit}
            onClick={() => {
              setEditingItem(null);
              setEditOpen(true);
            }}
          >
            新增问答
          </Button>
        </Space>
      </div>

      <div className="text-xs pisa-text-secondary">
        右上角「全部 ›」当前动作：{actionSummary(faqMoreAction)}
      </div>

      {!faqs.length ? (
        <Empty description="暂无常见问题速览" image={Empty.PRESENTED_IMAGE_SIMPLE} />
      ) : (
        <div className="divide-y divide-[var(--pisa-page-line)]">
          {faqs.map((item, idx) => (
            <div
              key={item.id}
              className="flex flex-wrap items-start justify-between gap-2 py-2.5"
            >
              <div className="min-w-0 flex-1 space-y-1">
                <div className="flex flex-wrap items-center gap-1.5">
                  <Typography.Text strong>
                    {idx + 1}. {item.question}
                  </Typography.Text>
                  {item.sourceFaqId && <Tag style={{ marginInlineEnd: 0 }}>已导入</Tag>}
                </div>
                <div className="text-xs pisa-text-secondary line-clamp-2">{item.answer}</div>
              </div>
              <Space size={4}>
                <Tooltip title="上移">
                  <Button
                    type="link"
                    size="small"
                    aria-label="上移"
                    icon={<ArrowUpOutlined />}
                    disabled={idx === 0}
                    onClick={() => move(idx, -1)}
                  />
                </Tooltip>
                <Tooltip title="下移">
                  <Button
                    type="link"
                    size="small"
                    aria-label="下移"
                    icon={<ArrowDownOutlined />}
                    disabled={idx === faqs.length - 1}
                    onClick={() => move(idx, 1)}
                  />
                </Tooltip>
                <Tooltip title="编辑">
                  <Button
                    type="link"
                    size="small"
                    aria-label="编辑"
                    icon={<EditOutlined />}
                    onClick={() => {
                      setEditingItem(item);
                      setEditOpen(true);
                    }}
                  />
                </Tooltip>
                <Tooltip title="删除">
                  <Popconfirm
                    title="确认删除该问答？"
                    onConfirm={() => onChangeFaqs(faqs.filter((f) => f.id !== item.id))}
                  >
                    <Button
                      type="link"
                      danger
                      size="small"
                      aria-label="删除"
                      icon={<DeleteOutlined />}
                    />
                  </Popconfirm>
                </Tooltip>
              </Space>
            </div>
          ))}
        </div>
      )}

      <DiscoverFaqModal
        open={editOpen}
        initialItem={editingItem}
        onCancel={() => setEditOpen(false)}
        onSubmit={(submitted) => {
          const exists = faqs.some((f) => f.id === submitted.id);
          onChangeFaqs(
            exists
              ? faqs.map((f) => (f.id === submitted.id ? submitted : f))
              : [...faqs, submitted].slice(0, 3),
          );
          setEditOpen(false);
        }}
      />

      <FaqImportModal
        open={importOpen}
        onCancel={() => setImportOpen(false)}
        onImport={(imported) => {
          setImportOpen(false);
          setEditingItem(imported);
          setEditOpen(true);
        }}
      />

      <Modal
        open={moreOpen}
        centered
        title={<ModalTitle icon={<LinkOutlined className="text-blue-500" />} title="配置「全部 ›」跳转动作" />}
        onCancel={() => setMoreOpen(false)}
        width={MODAL_WIDTH.md}
        destroyOnClose
        footer={[
          <Button
            key="reset"
            onClick={() => {
              onChangeMoreAction(null);
              setMoreOpen(false);
            }}
          >
            恢复客户端默认
          </Button>,
          <Button key="cancel" onClick={() => setMoreOpen(false)}>
            取消
          </Button>,
          <Button
            key="ok"
            type="primary"
            onClick={() => {
              try {
                const binding = serializeBinding(moreDraft);
                onChangeMoreAction(binding);
                setMoreOpen(false);
              } catch (err) {
                setMoreError(err instanceof Error ? err.message : "动作配置无效");
              }
            }}
          >
            确定
          </Button>,
        ]}
      >
        <div className="space-y-3 pt-2">
          <div className="flex items-center justify-between">
            <span className="text-sm font-medium">自定义跳转动作</span>
            <BusinessPageLinkPicker
              onSelect={(picked) =>
                setMoreDraft((prev) => ({
                  ...prev,
                  default: {
                    operation: "open_url",
                    params: {
                      mode: picked.recommendedOpenMode === "fullscreen_web" ? "no_header" : "header",
                      url: picked.url,
                      title: picked.page.title,
                    },
                  },
                }))
              }
            />
          </div>
          <ActionBindingEditor value={moreDraft} onChange={setMoreDraft} />
          {moreError && <div className="text-xs text-red-500">{moreError}</div>}
        </div>
      </Modal>
    </div>
  );
}
