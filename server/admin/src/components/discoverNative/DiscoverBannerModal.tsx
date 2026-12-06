import { useEffect, useState } from "react";
import { DeleteOutlined, PictureOutlined, UploadOutlined } from "@ant-design/icons";
import { Button, Form, Input, Modal, Progress, Radio, Space, Upload, message } from "antd";
import { uploadDiscoverImage } from "../../api/discoverNative";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import {
  createDiscoverItemId,
  DISCOVER_SEMANTIC_TONE_OPTIONS,
  type DiscoverBannerBgType,
  type DiscoverBannerItem,
  type DiscoverImageSlot,
  type DiscoverSemanticTone,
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
  capsule: string;
  title: string;
  subtitle: string;
  bgType: DiscoverBannerBgType;
  bgGradient: DiscoverSemanticTone;
  bgImageUrl: string;
  thumbUrl: string;
  actionDraft: BindingDraft;
};

type Props = {
  open: boolean;
  initialItem: DiscoverBannerItem | null;
  onCancel: () => void;
  onSubmit: (item: DiscoverBannerItem) => void;
};

function isValidHttpsUrl(url: string): boolean {
  try {
    const parsed = new URL(url);
    return parsed.protocol === "https:" && !parsed.username && !parsed.password;
  } catch {
    return false;
  }
}

export default function DiscoverBannerModal({ open, initialItem, onCancel, onSubmit }: Props) {
  const [form] = Form.useForm<FormValues>();
  const bgType = Form.useWatch("bgType", form);
  const bgGradient = Form.useWatch("bgGradient", form);
  const bgImageUrl = Form.useWatch("bgImageUrl", form);
  const thumbUrl = Form.useWatch("thumbUrl", form);

  const [bgMode, setBgMode] = useState<"upload" | "url">("upload");
  const [bgFileId, setBgFileId] = useState<string | null>(null);
  const [thumbMode, setThumbMode] = useState<"none" | "upload" | "url">("none");
  const [thumbFileId, setThumbFileId] = useState<string | null>(null);
  const [uploadingSlot, setUploadingSlot] = useState<DiscoverImageSlot | null>(null);
  const [uploadPercent, setUploadPercent] = useState(0);
  const [messageApi, contextHolder] = message.useMessage();

  useEffect(() => {
    if (!open) return;
    const hasBgFile = Boolean(initialItem?.bgImageFileId);
    const hasBgUrl = Boolean(initialItem?.bgImageUrl);
    setBgMode(hasBgFile || !hasBgUrl ? "upload" : "url");
    setBgFileId(initialItem?.bgImageFileId ?? null);

    const hasThumbFile = Boolean(initialItem?.thumbFileId);
    const hasThumbUrl = Boolean(initialItem?.thumbUrl);
    setThumbMode(hasThumbFile ? "upload" : hasThumbUrl ? "url" : "none");
    setThumbFileId(initialItem?.thumbFileId ?? null);
    setUploadingSlot(null);
    setUploadPercent(0);

    form.setFieldsValue({
      capsule: initialItem?.capsule ?? "",
      title: initialItem?.title ?? "",
      subtitle: initialItem?.subtitle ?? "",
      bgType: initialItem?.bgType ?? "gradient",
      bgGradient: initialItem?.bgGradient ?? "sky",
      bgImageUrl: initialItem?.bgImageUrl ?? "",
      thumbUrl: initialItem?.thumbUrl ?? "",
      actionDraft: initialItem?.action
        ? toBindingDraft(initialItem.action)
        : { default: defaultActionDraft() },
    });
  }, [open, initialItem, form]);

  const handleUpload = async (file: File, slot: DiscoverImageSlot) => {
    if (uploadingSlot) return;
    setUploadingSlot(slot);
    setUploadPercent(0);
    try {
      const result = await uploadDiscoverImage(file, slot, (p) => {
        setUploadPercent(Math.round(p * 100));
      });
      if (slot === "banner-bg") {
        setBgFileId(result.fileId);
        form.setFieldValue("bgImageUrl", result.url);
      } else {
        setThumbFileId(result.fileId);
        form.setFieldValue("thumbUrl", result.url);
      }
      void messageApi.success("图片上传并校验完成");
    } catch (err) {
      void messageApi.error(err instanceof Error ? err.message : "图片上传失败");
    } finally {
      setUploadingSlot(null);
    }
  };

  const handleOk = async () => {
    const values = await form.validateFields();
    const resolvedBgFileId = values.bgType === "image" && bgMode === "upload" ? bgFileId : null;
    const resolvedBgUrl = values.bgType === "image" ? values.bgImageUrl.trim() : "";
    if (values.bgType === "image" && !resolvedBgFileId && !isValidHttpsUrl(resolvedBgUrl)) {
      void messageApi.error("请上传背景图片或填写合法的 HTTPS 图片地址");
      return;
    }

    const resolvedThumbFileId = thumbMode === "upload" ? thumbFileId : null;
    const resolvedThumbUrl = thumbMode === "none" ? "" : values.thumbUrl.trim();
    if (thumbMode === "url" && resolvedThumbUrl && !isValidHttpsUrl(resolvedThumbUrl)) {
      void messageApi.error("右侧小图地址必须是合法的 HTTPS URL");
      return;
    }

    onSubmit({
      id: initialItem?.id ?? createDiscoverItemId("banner"),
      capsule: values.capsule.trim(),
      title: values.title.trim(),
      subtitle: values.subtitle.trim(),
      bgType: values.bgType,
      bgGradient: values.bgGradient,
      bgImageUrl: resolvedBgUrl,
      bgImageFileId: resolvedBgFileId,
      thumbUrl: resolvedThumbUrl,
      thumbFileId: resolvedThumbFileId,
      sortOrder: initialItem?.sortOrder ?? 0,
      action: serializeBinding(values.actionDraft),
    });
  };

  return (
    <Modal
      open={open}
      centered
      title={
        <ModalTitle
          icon={<PictureOutlined className="text-blue-500" />}
          title={initialItem ? "编辑运营轮播" : "新增运营轮播"}
        />
      }
      onCancel={onCancel}
      onOk={() => void handleOk()}
      okText="确定"
      cancelText="取消"
      okButtonProps={{ disabled: Boolean(uploadingSlot) }}
      width={MODAL_WIDTH.lg}
      destroyOnClose
    >
      {contextHolder}
      <Form form={form} layout="vertical" className={`${MODAL_BODY_SCROLL_CLASS} pt-2`}>
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <Form.Item
            label="胶囊文案（可选）"
            name="capsule"
            rules={[{ max: 24, message: "最多 24 字" }]}
          >
            <Input maxLength={24} showCount placeholder="例如：专题上线" />
          </Form.Item>
          <Form.Item
            label="主标题"
            name="title"
            className="sm:col-span-2"
            rules={[
              { required: true, whitespace: true, message: "请输入轮播主标题" },
              { max: 60, message: "最多 60 字" },
            ]}
          >
            <Input maxLength={60} showCount placeholder="例如：2026 冬季暖声歌单合集" />
          </Form.Item>
        </div>

        <Form.Item
          label="副标题（可选）"
          name="subtitle"
          rules={[{ max: 120, message: "最多 120 字" }]}
        >
          <Input maxLength={120} showCount placeholder="简短补充描述，最多两行显示" />
        </Form.Item>

        <Form.Item label="背景样式" name="bgType">
          <Radio.Group>
            <Radio value="gradient">语义渐变背景</Radio>
            <Radio value="image">图片背景（自动叠加暗角遮罩）</Radio>
          </Radio.Group>
        </Form.Item>

        {bgType === "gradient" ? (
          <Form.Item label="选择语义渐变色" name="bgGradient">
            <div className="flex flex-wrap gap-2">
              {DISCOVER_SEMANTIC_TONE_OPTIONS.map((opt) => {
                const active = bgGradient === opt.value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    onClick={() => form.setFieldValue("bgGradient", opt.value)}
                    className={`flex items-center gap-2 rounded-xl border px-3 py-1.5 text-xs font-medium transition ${
                      active ? "ring-2 ring-blue-500 border-blue-500" : "border-slate-200"
                    }`}
                    style={{ background: opt.gradient, color: opt.accent }}
                  >
                    <span>{opt.label}</span>
                  </button>
                );
              })}
            </div>
          </Form.Item>
        ) : (
          <div className="mb-4 rounded-xl border border-slate-200/80 p-3 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <Radio.Group
                value={bgMode}
                onChange={(e) => {
                  const next = e.target.value as "upload" | "url";
                  setBgMode(next);
                  if (next === "url") setBgFileId(null);
                }}
              >
                <Radio value="upload">对象存储直传</Radio>
                <Radio value="url">粘贴 HTTPS 链接</Radio>
              </Radio.Group>
              {bgMode === "upload" && (
                <Space>
                  <Upload
                    accept="image/jpeg,image/png,image/webp"
                    showUploadList={false}
                    customRequest={({ file }) => {
                      void handleUpload(file as File, "banner-bg");
                    }}
                  >
                    <Button
                      icon={<UploadOutlined />}
                      loading={uploadingSlot === "banner-bg"}
                    >
                      {bgImageUrl ? "更换背景图" : "上传背景图"}
                    </Button>
                  </Upload>
                  {bgImageUrl && (
                    <Button
                      icon={<DeleteOutlined />}
                      onClick={() => {
                        setBgFileId(null);
                        form.setFieldValue("bgImageUrl", "");
                      }}
                    >
                      清空
                    </Button>
                  )}
                </Space>
              )}
            </div>
            {uploadingSlot === "banner-bg" && <Progress percent={uploadPercent} size="small" />}
            <Form.Item
              name="bgImageUrl"
              className="!mb-0"
              rules={[
                {
                  validator: (_, value: string) => {
                    if (bgType !== "image") return Promise.resolve();
                    if (bgMode === "upload" && bgFileId) return Promise.resolve();
                    if (!value?.trim() || !isValidHttpsUrl(value.trim())) {
                      return Promise.reject(new Error("请输入合法的 HTTPS 背景图链接或上传图片"));
                    }
                    return Promise.resolve();
                  },
                },
              ]}
            >
              <Input
                readOnly={bgMode === "upload"}
                placeholder={bgMode === "upload" ? "上传后自动生成 HTTPS 地址" : "https://..."}
                className="pisa-mono"
              />
            </Form.Item>
            {bgImageUrl && (
              <div className="h-24 w-full overflow-hidden rounded-xl border border-slate-200/70">
                <img src={bgImageUrl} alt="轮播背景预览" className="h-full w-full object-cover" />
              </div>
            )}
          </div>
        )}

        <div className="mb-4 rounded-xl border border-slate-200/80 p-3 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-sm font-medium">右侧装饰小图（可选）</span>
            <Radio.Group
              value={thumbMode}
              onChange={(e) => {
                const next = e.target.value as "none" | "upload" | "url";
                setThumbMode(next);
                if (next === "none") {
                  setThumbFileId(null);
                  form.setFieldValue("thumbUrl", "");
                } else if (next === "url") {
                  setThumbFileId(null);
                }
              }}
            >
              <Radio value="none">不使用</Radio>
              <Radio value="upload">对象存储直传</Radio>
              <Radio value="url">粘贴 HTTPS 链接</Radio>
            </Radio.Group>
          </div>
          {thumbMode !== "none" && (
            <>
              <div className="flex flex-wrap items-center gap-2">
                {thumbMode === "upload" && (
                  <Upload
                    accept="image/jpeg,image/png,image/webp"
                    showUploadList={false}
                    customRequest={({ file }) => {
                      void handleUpload(file as File, "banner-thumb");
                    }}
                  >
                    <Button
                      icon={<UploadOutlined />}
                      loading={uploadingSlot === "banner-thumb"}
                    >
                      {thumbUrl ? "更换小图" : "上传小图"}
                    </Button>
                  </Upload>
                )}
                <Form.Item name="thumbUrl" className="!mb-0 flex-1 min-w-[200px]">
                  <Input
                    readOnly={thumbMode === "upload"}
                    placeholder={thumbMode === "upload" ? "上传后自动生成 HTTPS 地址" : "https://..."}
                    className="pisa-mono"
                  />
                </Form.Item>
                {thumbUrl && (
                  <img
                    src={thumbUrl}
                    alt="小图预览"
                    className="h-10 w-10 rounded-lg border border-slate-200 object-cover"
                  />
                )}
              </div>
              {uploadingSlot === "banner-thumb" && <Progress percent={uploadPercent} size="small" />}
            </>
          )}
        </div>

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
