import { useEffect } from "react";
import { QuestionCircleOutlined } from "@ant-design/icons";
import { Form, Input, Modal } from "antd";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { createDiscoverItemId, type DiscoverFaqItem } from "../../types/discoverNative";
import { ModalTitle } from "../ui/ModalTitle";

type FormValues = {
  question: string;
  answer: string;
};

type Props = {
  open: boolean;
  initialItem: DiscoverFaqItem | null;
  onCancel: () => void;
  onSubmit: (item: DiscoverFaqItem) => void;
};

export default function DiscoverFaqModal({ open, initialItem, onCancel, onSubmit }: Props) {
  const [form] = Form.useForm<FormValues>();

  useEffect(() => {
    if (!open) return;
    form.setFieldsValue({
      question: initialItem?.question ?? "",
      answer: initialItem?.answer ?? "",
    });
  }, [open, initialItem, form]);

  const handleOk = async () => {
    const values = await form.validateFields();
    onSubmit({
      id: initialItem?.id ?? createDiscoverItemId("faq"),
      sourceFaqId: initialItem?.sourceFaqId ?? null,
      question: values.question.trim(),
      answer: values.answer.trim(),
    });
  };

  return (
    <Modal
      open={open}
      centered
      title={
        <ModalTitle
          icon={<QuestionCircleOutlined className="text-blue-500" />}
          title={initialItem ? "编辑常见问题速览" : "新增常见问题速览"}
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
        <Form.Item
          label="问题标题"
          name="question"
          rules={[
            { required: true, whitespace: true, message: "请输入问题标题" },
            { max: 120, message: "最多 120 字" },
          ]}
        >
          <Input maxLength={120} showCount placeholder="例如：为什么部分音源偶尔播放失败？" />
        </Form.Item>
        <Form.Item
          label="精简回答（纯文本）"
          name="answer"
          rules={[
            { required: true, whitespace: true, message: "请输入回答内容" },
            { max: 600, message: "最多 600 字" },
          ]}
        >
          <Input.TextArea rows={5} maxLength={600} showCount placeholder="支持独立编辑精简问答内容" />
        </Form.Item>
      </Form>
    </Modal>
  );
}
