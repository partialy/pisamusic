import { useEffect } from "react";
import { NotificationOutlined } from "@ant-design/icons";
import { Form, Input, Modal, Select } from "antd";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import {
  createDiscoverItemId,
  DISCOVER_NOTICE_TONE_OPTIONS,
  type DiscoverNoticeItem,
  type DiscoverNoticeTone,
} from "../../types/discoverNative";
import { BusinessPageLinkPicker } from "../businessPages/BusinessPageLinkPicker";
import {
  ActionBindingEditor,
  defaultActionDraft,
  serializeBinding,
  toBindingDraft,
  type BindingDraft,
} from "../pmAction/PmActionEditor";
import { ModalTitle } from "../ui/ModalTitle";

type FormValues = {
  badge: string;
  tone: DiscoverNoticeTone;
  title: string;
  actionDraft: BindingDraft;
};

type Props = {
  open: boolean;
  initialItem: DiscoverNoticeItem | null;
  onCancel: () => void;
  onSubmit: (item: DiscoverNoticeItem) => void;
};

export default function DiscoverNoticeModal({ open, initialItem, onCancel, onSubmit }: Props) {
  const [form] = Form.useForm<FormValues>();

  useEffect(() => {
    if (!open) return;
    form.setFieldsValue({
      badge: initialItem?.badge ?? "公告",
      tone: initialItem?.tone ?? "brand",
      title: initialItem?.title ?? "",
      actionDraft: initialItem?.action
        ? toBindingDraft(initialItem.action)
        : {
            default: {
              operation: "open_page",
              params: { page: "announcements" },
            },
          },
    });
  }, [open, initialItem, form]);

  const handleOk = async () => {
    const values = await form.validateFields();
    onSubmit({
      id: initialItem?.id ?? createDiscoverItemId("notice"),
      sourceAnnouncementId: initialItem?.sourceAnnouncementId ?? null,
      badge: values.badge.trim(),
      tone: values.tone,
      title: values.title.trim(),
      action: serializeBinding(values.actionDraft),
    });
  };

  return (
    <Modal
      open={open}
      centered
      title={
        <ModalTitle
          icon={<NotificationOutlined className="text-blue-500" />}
          title={initialItem ? "编辑发现页公告" : "新增发现页公告"}
        />
      }
      onCancel={onCancel}
      onOk={() => void handleOk()}
      okText="确定"
      cancelText="取消"
      width={MODAL_WIDTH.md}
      destroyOnClose
    >
      <Form form={form} layout="vertical" className={`${MODAL_BODY_SCROLL_CLASS} pt-2`}>
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <Form.Item
            label="徽标文案"
            name="badge"
            rules={[
              { required: true, whitespace: true, message: "请输入徽标文案" },
              { max: 12, message: "最多 12 字" },
            ]}
          >
            <Input maxLength={12} showCount placeholder="例如：公告 / 更新 / 活动" />
          </Form.Item>
          <Form.Item label="徽标色系" name="tone" rules={[{ required: true }]}>
            <Select
              options={DISCOVER_NOTICE_TONE_OPTIONS.map((o) => ({
                value: o.value,
                label: o.label,
              }))}
            />
          </Form.Item>
        </div>

        <Form.Item
          label="公告标题"
          name="title"
          rules={[
            { required: true, whitespace: true, message: "请输入公告标题" },
            { max: 120, message: "最多 120 字" },
          ]}
        >
          <Input maxLength={120} showCount placeholder="单行展示的简短公告内容" />
        </Form.Item>

        <Form.Item
          label={
            <span className="inline-flex items-center gap-2">
              <span>点击执行动作</span>
              <BusinessPageLinkPicker
                onSelect={(picked) => {
                  const current = form.getFieldValue("actionDraft") as BindingDraft | undefined;
                  form.setFieldValue("actionDraft", {
                    ...current,
                    default: {
                      operation: "open_url",
                      params: {
                        mode: picked.recommendedOpenMode === "fullscreen_web" ? "no_header" : "header",
                        url: picked.url,
                        title: picked.page.title,
                      },
                    },
                  });
                }}
              />
            </span>
          }
          name="actionDraft"
          rules={[
            {
              validator: (_, draft: BindingDraft) => {
                try {
                  serializeBinding(draft);
                  return Promise.resolve();
                } catch (err) {
                  return Promise.reject(err);
                }
              },
            },
          ]}
        >
          <ActionBindingEditor value={{ default: defaultActionDraft() }} onChange={() => undefined} />
        </Form.Item>
      </Form>
    </Modal>
  );
}
