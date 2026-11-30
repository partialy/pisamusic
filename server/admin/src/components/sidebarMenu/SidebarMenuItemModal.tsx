import { useEffect, useState } from "react";
import { Checkbox, Form, Input, InputNumber, Modal, Radio, Select, Switch, Typography, message } from "antd";
import { MenuOutlined } from "@ant-design/icons";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import SidebarIconField from "./SidebarIconField";
import { BusinessPageLinkPicker } from "../businessPages/BusinessPageLinkPicker";
import {
  DEFAULT_SIDEBAR_BADGE_RULE,
  SIDEBAR_APP_ACTION_OPTIONS,
  SIDEBAR_BADGE_PERIOD_LABELS,
  getSidebarAppActionLabel,
  type SidebarBadgeMode,
  type SidebarBadgePeriod,
  type SidebarBadgeRule,
  type SidebarBadgeType,
  type SidebarIconType,
  type SidebarMenuItem,
  type SidebarOpenType,
  type SidebarSectionKind,
} from "../../types/sidebarMenu";

type ItemFormValues = {
  name: string;
  enabled: boolean;
  iconType: SidebarIconType;
  iconFileId: string | null;
  iconValue: string;
  badgeType: SidebarBadgeType;
  subtitleText: string;
  retriggerDotOnce: boolean;
  badgeRuleMode: SidebarBadgeMode;
  badgeRulePeriod: SidebarBadgePeriod;
  badgeRuleStartMinute: number;
  badgeRuleEndMinute: number;
  openType: SidebarOpenType;
  url: string;
  actionKey: string;
};

type Props = {
  open: boolean;
  section: SidebarSectionKind;
  initialItem: SidebarMenuItem | null;
  onCancel: () => void;
  onSubmit: (item: SidebarMenuItem) => void;
};

function clampBadgeRuleMinute(value: number | undefined): number {
  const n = Math.round(Number(value ?? 0));
  if (!Number.isFinite(n)) return 0;
  return Math.min(44640, Math.max(0, n));
}

function createItemId(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return crypto.randomUUID().replace(/-/g, "").slice(0, 16);
  }
  return `menu_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 8)}`;
}

export default function SidebarMenuItemModal({
  open,
  section,
  initialItem,
  onCancel,
  onSubmit,
}: Props) {
  const [form] = Form.useForm<ItemFormValues>();
  const badgeType = Form.useWatch("badgeType", form);
  const badgeRuleMode = Form.useWatch("badgeRuleMode", form);
  const badgeRulePeriod = Form.useWatch("badgeRulePeriod", form);
  const openType = Form.useWatch("openType", form);
  const [imageMode, setImageMode] = useState<"upload" | "url">("upload");
  const [uploadedPreviewUrl, setUploadedPreviewUrl] = useState("");
  const [uploading, setUploading] = useState(false);
  const [messageApi, contextHolder] = message.useMessage();

  useEffect(() => {
    if (!open) return;
    const defaultIconType: SidebarIconType =
      initialItem?.iconType ?? (section === "grid" ? "preset" : "none");
    const safeIconType: SidebarIconType =
      section === "grid" && defaultIconType === "none" ? "preset" : defaultIconType;
    const safeBadgeType: SidebarBadgeType =
      section === "grid" && initialItem?.badgeType === "text"
        ? "none"
        : initialItem?.badgeType ?? "none";

    const badgeRule = initialItem?.badgeRule ?? DEFAULT_SIDEBAR_BADGE_RULE;
    const hasUploadedFile = Boolean(initialItem?.iconType === "image" && initialItem.iconFileId);
    setImageMode(initialItem?.iconType === "image" && !hasUploadedFile ? "url" : "upload");
    setUploadedPreviewUrl(initialItem?.iconUrl || "");

    form.setFieldsValue({
      name: initialItem?.name ?? "",
      enabled: initialItem?.enabled ?? true,
      iconType: safeIconType,
      iconFileId: initialItem?.iconFileId ?? null,
      iconValue: initialItem?.iconValue ?? (safeIconType === "preset" ? "link" : ""),
      badgeType: safeBadgeType,
      subtitleText: initialItem?.subtitleText ?? "",
      retriggerDotOnce: false,
      badgeRuleMode: badgeRule.mode,
      badgeRulePeriod: badgeRule.period,
      badgeRuleStartMinute: badgeRule.startMinute,
      badgeRuleEndMinute: badgeRule.endMinute,
      openType: initialItem?.openType ?? "web",
      url: initialItem?.url || "https://",
      actionKey: initialItem?.actionKey || SIDEBAR_APP_ACTION_OPTIONS[0]!.key,
    });
  }, [open, section, initialItem, form]);

  const handleOk = async () => {
    const values = await form.validateFields();
    const prevVersion = initialItem?.badgeVersion ?? 1;
    let nextBadgeVersion = prevVersion;
    if (values.badgeType === "dot_once") {
      if (initialItem && initialItem.badgeType !== "dot_once") {
        nextBadgeVersion = prevVersion + 1;
      } else if (values.retriggerDotOnce) {
        nextBadgeVersion = prevVersion + 1;
      }
    }

    const nextIconFileId =
      values.iconType === "image" && imageMode === "upload" ? values.iconFileId || null : null;
    const nextIconValue =
      values.iconType === "none"
        ? ""
        : values.iconType === "image" && imageMode === "upload"
          ? ""
          : (values.iconValue ?? "").trim();
    const nextIconUrl =
      values.iconType === "image"
        ? imageMode === "upload"
          ? uploadedPreviewUrl
          : nextIconValue
        : "";

    const isAppAction = values.openType === "app_action";
    const badgeRule: SidebarBadgeRule =
      values.badgeRuleMode === "scheduled"
        ? {
            mode: "scheduled",
            period: values.badgeRulePeriod,
            startMinute: clampBadgeRuleMinute(values.badgeRuleStartMinute),
            endMinute: clampBadgeRuleMinute(values.badgeRuleEndMinute),
          }
        : { mode: values.badgeRuleMode, period: "daily", startMinute: 0, endMinute: 0 };

    onSubmit({
      id: initialItem?.id ?? createItemId(),
      enabled: values.enabled,
      sortOrder: initialItem?.sortOrder ?? 0,
      name: values.name.trim(),
      iconType: values.iconType,
      iconFileId: nextIconFileId,
      iconValue: nextIconValue,
      iconUrl: nextIconUrl,
      badgeType: values.badgeType,
      badgeRule,
      subtitleText: values.badgeType === "text" ? values.subtitleText.trim() : "",
      badgeVersion: nextBadgeVersion,
      openType: values.openType,
      url: isAppAction ? "" : values.url.trim(),
      actionKey: isAppAction ? values.actionKey : "",
    });
  };

  return (
    <Modal
      open={open}
      centered
      title={
        <ModalTitle
          icon={<MenuOutlined className="text-blue-500" />}
          title={`${initialItem ? "编辑" : "新增"}${section === "list" ? "横栏入口" : "宫格入口"}`}
        />
      }
      onCancel={onCancel}
      onOk={() => void handleOk()}
      okText="确定"
      cancelText="取消"
      okButtonProps={{ disabled: uploading }}
      width={MODAL_WIDTH.md}
      destroyOnClose
    >
      {contextHolder}
      <Form form={form} layout="vertical" className="pt-2 max-h-[calc(85vh-120px)] overflow-y-auto pr-1">
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <Form.Item
            label="名称"
            name="name"
            className="sm:col-span-2"
            rules={[
              { required: true, whitespace: true, message: "请输入入口名称" },
              { max: 30, message: "最多 30 字" },
            ]}
          >
            <Input maxLength={30} showCount placeholder="例如：活动中心" />
          </Form.Item>
          <Form.Item label="启用状态" name="enabled" valuePropName="checked">
            <div className="flex h-8 items-center">
              <Switch checkedChildren="启用" unCheckedChildren="停用" />
            </div>
          </Form.Item>
        </div>

        <SidebarIconField
          form={form}
          allowDefault={false}
          allowNone={section === "list"}
          imageMode={imageMode}
          onImageModeChange={setImageMode}
          uploadedPreviewUrl={uploadedPreviewUrl}
          onUploadedPreviewUrlChange={setUploadedPreviewUrl}
          uploading={uploading}
          onUploadingChange={setUploading}
          onMessageSuccess={(msg) => void messageApi.success(msg)}
          onMessageError={(msg) => void messageApi.error(msg)}
        />

        <Form.Item label={section === "list" ? "副标题 / 红点" : "角标红点"} name="badgeType">
          <Radio.Group>
            <Radio value="none">无</Radio>
            {section === "list" && <Radio value="text">文字副标题</Radio>}
            <Radio value="dot_once">一次性红点（点击后消失）</Radio>
            <Radio value="dot_always">常驻红点</Radio>
          </Radio.Group>
        </Form.Item>

        {/* 定时红点规则：横栏与宫格入口共用同一套 item 级配置，各自独立 */}
        <Form.Item label="定时红点规则" name="badgeRuleMode">
          <Radio.Group>
            <Radio value="off">关闭</Radio>
            <Radio value="always">常驻显示</Radio>
            <Radio value="scheduled">按周期显示</Radio>
          </Radio.Group>
        </Form.Item>

        {badgeRuleMode === "scheduled" && (
          <div className="mb-4 rounded-xl border border-slate-200/80 bg-slate-50/60 p-3 space-y-3">
            <Form.Item label="重复周期" name="badgeRulePeriod" className="!mb-1">
              <Select
                options={SIDEBAR_BADGE_PERIOD_LABELS.map((p) => ({
                  value: p.value,
                  label: p.label,
                }))}
              />
            </Form.Item>
            <Typography.Text type="secondary" className="block text-xs">
              {SIDEBAR_BADGE_PERIOD_LABELS.find((p) => p.value === badgeRulePeriod)
                ?.totalMinutesHint ?? ""}
              。起始/结束均为周期内的分钟偏移（0 起算，含起始、不含结束，范围 0–44640）。
            </Typography.Text>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <Form.Item
                label="起始分钟（周期内，含）"
                name="badgeRuleStartMinute"
                className="!mb-0"
              >
                <InputNumber
                  min={0}
                  max={44640}
                  precision={0}
                  className="w-full"
                  placeholder="0"
                  onChange={() => {
                    void form.validateFields(["badgeRuleEndMinute"]).catch(() => undefined);
                  }}
                />
              </Form.Item>
              <Form.Item
                label="结束分钟（周期内，不含）"
                name="badgeRuleEndMinute"
                className="!mb-0"
                extra="填 0 表示一直显示到周期结束"
                rules={[
                  {
                    validator: (_, value: number) => {
                      const start = clampBadgeRuleMinute(form.getFieldValue("badgeRuleStartMinute"));
                      const end = clampBadgeRuleMinute(value);
                      if (end > 0 && end <= start) {
                        return Promise.reject(
                          new Error("结束分钟必须大于起始分钟，或填 0 表示到周期结束"),
                        );
                      }
                      return Promise.resolve();
                    },
                  },
                ]}
              >
                <InputNumber min={0} max={44640} precision={0} className="w-full" placeholder="0" />
              </Form.Item>
            </div>

            <Typography.Paragraph type="secondary" className="!mb-0 text-xs leading-relaxed">
              红点在周期起点（UTC+8 整点 / 每日 0 点 / 周一 0 点 / 每月 1 号 0 点）显示；本周期内点击该入口后隐藏，进入下个周期自动重新显示，以此循环。点击消除只与红点自身有关，与入口内容无关；横栏与宫格入口各自独立配置。「常驻显示」不受点击影响。配置定时规则后新版客户端以规则为准，旧版客户端仍按上方基础角标显示。结束分钟填 0 表示「到周期结束」。
            </Typography.Paragraph>
          </div>
        )}

        {section === "list" && badgeType === "text" && (
          <Form.Item
            label="副标题文字"
            name="subtitleText"
            rules={[
              { required: true, whitespace: true, message: "请输入副标题文字" },
              { max: 20, message: "最多 20 字" },
            ]}
          >
            <Input maxLength={20} showCount placeholder="例如：限时活动" />
          </Form.Item>
        )}

        {badgeType === "dot_once" && initialItem && initialItem.badgeType === "dot_once" && (
          <Form.Item name="retriggerDotOnce" valuePropName="checked">
            <Checkbox>
              保存后重新触发客户端红点（当前版本 v{initialItem.badgeVersion}）
            </Checkbox>
          </Form.Item>
        )}

        <Form.Item label="打开方式" name="openType">
          <Radio.Group optionType="button">
            <Radio.Button value="web">打开网页</Radio.Button>
            <Radio.Button value="fullscreen_web">全屏网页</Radio.Button>
            <Radio.Button value="app_action">App 页面 / 功能</Radio.Button>
          </Radio.Group>
        </Form.Item>

        {openType === "app_action" ? (
          <Form.Item
            label="App 页面 / 功能"
            name="actionKey"
            rules={[{ required: true, message: "请选择目标页面或功能" }]}
          >
            <Select
              options={SIDEBAR_APP_ACTION_OPTIONS.map((item) => ({
                value: item.key,
                label: `${item.label}（${item.key}）`,
              }))}
              onChange={(key: string) => {
                if (!form.getFieldValue("name")?.trim()) {
                  form.setFieldValue("name", getSidebarAppActionLabel(key).replace(/（.*$/, ""));
                }
              }}
            />
          </Form.Item>
        ) : (
          <Form.Item
            label={
              <span className="inline-flex items-center gap-2">
                <span>目标链接</span>
                <BusinessPageLinkPicker
                  onSelect={(picked) => {
                    const patch: Record<string, unknown> = {
                      url: picked.url,
                      openType: picked.recommendedOpenMode,
                    };
                    if (!form.getFieldValue("name")?.trim()) {
                      patch.name = picked.page.title;
                    }
                    form.setFieldsValue(patch);
                  }}
                />
              </span>
            }
            name="url"
            extra="支持输入任意 http/https 链接，或直接从「业务页面」选取并自动匹配推荐打开方式。"
            rules={[
              { required: true, whitespace: true, message: "请输入目标链接" },
              { max: 1000, message: "最多 1000 字符" },
              {
                validator: (_, val: string) => {
                  try {
                    const u = new URL((val ?? "").trim());
                    if ((u.protocol === "http:" || u.protocol === "https:") && !u.username && !u.password) {
                      return Promise.resolve();
                    }
                  } catch {
                    // ignore
                  }
                  return Promise.reject(new Error("请输入合法的 http:// 或 https:// 链接"));
                },
              },
            ]}
          >
            <Input placeholder="https://example.com" />
          </Form.Item>
        )}

        {badgeType === "dot_once" && (
          <Typography.Text type="secondary" className="text-xs">
            提示：一次性红点默认会在客户端点击该项后消除；修改名称或目标不会重置红点，仅在勾选“重新触发”或列表点击“重置红点”时递增版本。
          </Typography.Text>
        )}
      </Form>
    </Modal>
  );
}
