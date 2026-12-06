import { useEffect } from "react";
import { AppstoreOutlined } from "@ant-design/icons";
import { Checkbox, Form, Input, InputNumber, Modal, Radio, Select, Typography } from "antd";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import {
  createDiscoverItemId,
  DISCOVER_SEMANTIC_TONE_OPTIONS,
  DISCOVER_SERVICE_ICON_OPTIONS,
  type DiscoverSemanticTone,
  type DiscoverServiceEntry,
} from "../../types/discoverNative";
import {
  DEFAULT_SIDEBAR_BADGE_RULE,
  SIDEBAR_BADGE_PERIOD_LABELS,
  type SidebarBadgeMode,
  type SidebarBadgePeriod,
  type SidebarBadgeRule,
} from "../../types/sidebarMenu";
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
  title: string;
  subtitle: string;
  tone: DiscoverSemanticTone;
  icon: string;
  badgeRuleMode: SidebarBadgeMode;
  badgeRulePeriod: SidebarBadgePeriod;
  badgeRuleStartMinute: number;
  badgeRuleEndMinute: number;
  bumpBadgeVersion: boolean;
  actionDraft: BindingDraft;
};

type Props = {
  open: boolean;
  initialItem: DiscoverServiceEntry | null;
  onCancel: () => void;
  onSubmit: (item: DiscoverServiceEntry) => void;
};

function clampMinute(val: number | undefined): number {
  const n = Math.round(Number(val ?? 0));
  return Number.isFinite(n) ? Math.min(44640, Math.max(0, n)) : 0;
}

export default function DiscoverServiceEntryModal({
  open,
  initialItem,
  onCancel,
  onSubmit,
}: Props) {
  const [form] = Form.useForm<FormValues>();
  const badgeRuleMode = Form.useWatch("badgeRuleMode", form);
  const badgeRulePeriod = Form.useWatch("badgeRulePeriod", form);

  useEffect(() => {
    if (!open) return;
    const rule = initialItem?.badgeRule ?? DEFAULT_SIDEBAR_BADGE_RULE;
    form.setFieldsValue({
      title: initialItem?.title ?? "",
      subtitle: initialItem?.subtitle ?? "",
      tone: initialItem?.tone ?? "sky",
      icon: initialItem?.icon ?? "ticket",
      badgeRuleMode: rule.mode,
      badgeRulePeriod: rule.period,
      badgeRuleStartMinute: rule.startMinute,
      badgeRuleEndMinute: rule.endMinute,
      bumpBadgeVersion: false,
      actionDraft: initialItem?.action
        ? toBindingDraft(initialItem.action)
        : { default: defaultActionDraft() },
    });
  }, [open, initialItem, form]);

  const handleOk = async () => {
    const values = await form.validateFields();
    const badgeRule: SidebarBadgeRule =
      values.badgeRuleMode === "scheduled"
        ? {
            mode: "scheduled",
            period: values.badgeRulePeriod,
            startMinute: clampMinute(values.badgeRuleStartMinute),
            endMinute: clampMinute(values.badgeRuleEndMinute),
          }
        : { mode: values.badgeRuleMode, period: "daily", startMinute: 0, endMinute: 0 };

    const prevVersion = initialItem?.badgeVersion ?? 1;
    const badgeVersion = values.bumpBadgeVersion ? prevVersion + 1 : prevVersion;

    onSubmit({
      id: initialItem?.id ?? createDiscoverItemId("entry"),
      title: values.title.trim(),
      subtitle: values.subtitle.trim(),
      tone: values.tone,
      icon: values.icon,
      badgeRule,
      badgeVersion,
      action: serializeBinding(values.actionDraft),
    });
  };

  return (
    <Modal
      open={open}
      centered
      title={
        <ModalTitle
          icon={<AppstoreOutlined className="text-blue-500" />}
          title="编辑服务入口"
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
            label="入口标题"
            name="title"
            rules={[
              { required: true, whitespace: true, message: "请输入入口标题" },
              { max: 24, message: "最多 24 字" },
            ]}
          >
            <Input maxLength={24} showCount placeholder="例如：兑换码中心" />
          </Form.Item>
          <Form.Item
            label="副标题（可选）"
            name="subtitle"
            rules={[{ max: 40, message: "最多 40 字" }]}
          >
            <Input maxLength={40} showCount placeholder="例如：兑换 VIP 与下载次数" />
          </Form.Item>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <Form.Item label="语义色系" name="tone" rules={[{ required: true }]}>
            <Select
              options={DISCOVER_SEMANTIC_TONE_OPTIONS.map((o) => ({
                value: o.value,
                label: o.label,
              }))}
            />
          </Form.Item>
          <Form.Item label="预设图标" name="icon" rules={[{ required: true }]}>
            <Select options={DISCOVER_SERVICE_ICON_OPTIONS} />
          </Form.Item>
        </div>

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
              （按 UTC+8 起算，范围 0–44640）。
            </Typography.Text>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <Form.Item label="起始分钟（含）" name="badgeRuleStartMinute" className="!mb-0">
                <InputNumber
                  min={0}
                  max={44640}
                  precision={0}
                  className="w-full"
                  onChange={() => {
                    void form.validateFields(["badgeRuleEndMinute"]).catch(() => undefined);
                  }}
                />
              </Form.Item>
              <Form.Item
                label="结束分钟（不含，0 表示到周期结束）"
                name="badgeRuleEndMinute"
                className="!mb-0"
                rules={[
                  {
                    validator: (_, value: number) => {
                      const start = clampMinute(form.getFieldValue("badgeRuleStartMinute"));
                      const end = clampMinute(value);
                      if (end > 0 && end <= start) {
                        return Promise.reject(new Error("结束分钟必须大于起始分钟，或填 0"));
                      }
                      return Promise.resolve();
                    },
                  },
                ]}
              >
                <InputNumber min={0} max={44640} precision={0} className="w-full" />
              </Form.Item>
            </div>
          </div>
        )}

        <Form.Item name="bumpBadgeVersion" valuePropName="checked">
          <Checkbox>递增红点版本号（当前 v{initialItem?.badgeVersion ?? 1}）</Checkbox>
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
