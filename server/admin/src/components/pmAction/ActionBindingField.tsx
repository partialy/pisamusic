import { useContext, useState } from "react";
import { ActionTemplateContext, sampleUri } from "./actionTemplate";
import { Button, Modal, Space, Tag, Typography } from "antd";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import {
  ProtocolError,
  definition,
  describeAction,
  parseAction,
  selectAction,
  supportsPlatform,
  type ActionBinding,
} from "../../shared/pmAction/protocol";
import {
  ActionBindingEditor,
  defaultActionDraft,
  serializeBinding,
  toBindingDraft,
  type BindingDraft,
} from "./PmActionEditor";

/** Edits a draft in a modal or inline; the parent only receives a fully valid binding. */
export function ActionBindingField({
  value,
  onChange,
  allowEmpty = true,
  mode = "modal",
}: {
  value?: ActionBinding | null;
  onChange: (value: ActionBinding | null) => void;
  allowEmpty?: boolean;
  mode?: "modal" | "inline";
}) {
  const vars = useContext(ActionTemplateContext);
  const [draft, setDraft] = useState<BindingDraft | null>(null);
  let binding: ActionBinding | undefined;
  let error: string | undefined;
  if (draft) {
    try {
      binding = serializeBinding(draft, vars);
    } catch (e) {
      error = e instanceof ProtocolError ? e.message : "动作配置无效";
    }
  }

  const parsedSummary = (() => {
    if (!value) return null;
    try {
      const defAction = parseAction(sampleUri(value.default, vars));
      const androidOk = supportsPlatform(parseAction(sampleUri(selectAction(value, "android"), vars)), "android");
      const desktopOk = supportsPlatform(parseAction(sampleUri(selectAction(value, "desktop"), vars)), "desktop");
      return {
        label: definition(defAction.operation).label,
        description: describeAction(defAction),
        hasAndroidOverride: Boolean(value.overrides?.android),
        hasDesktopOverride: Boolean(value.overrides?.desktop),
        androidOk,
        desktopOk,
      };
    } catch {
      return null;
    }
  })();

  if (mode === "inline") {
    const inlineDraft = (() => {
      if (!value) return null;
      try {
        return toBindingDraft(value, vars);
      } catch {
        return { default: defaultActionDraft() };
      }
    })();

    return (
      <div className="space-y-2">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Typography.Text strong className="text-xs">点击执行动作</Typography.Text>
          {inlineDraft ? (
            allowEmpty && (
              <Button size="small" type="link" danger onClick={() => onChange(null)}>
                清除动作
              </Button>
            )
          ) : (
            <Button
              size="small"
              onClick={() => onChange(serializeBinding({ default: defaultActionDraft() }))}
            >
              添加执行动作
            </Button>
          )}
        </div>
        {inlineDraft && (
          <ActionBindingEditor
            compact
            value={inlineDraft}
            onChange={(next) => {
              try {
                onChange(serializeBinding(next, vars));
              } catch {
                // 等待用户补全必填参数时暂不覆盖外部合法绑定
              }
            }}
          />
        )}
      </div>
    );
  }

  return (
    <>
      <Space wrap size={6}>
        <Typography.Text className="text-xs">
          {parsedSummary ? parsedSummary.label : value ? "动作格式异常" : "未配置动作"}
        </Typography.Text>
        {parsedSummary?.hasAndroidOverride && <Tag color="green" className="!mr-0">手机端独立</Tag>}
        {parsedSummary?.hasDesktopOverride && <Tag color="purple" className="!mr-0">桌面端独立</Tag>}
        <Button
          size="small"
          onClick={() => setDraft(value ? toBindingDraft(value, vars) : { default: defaultActionDraft() })}
        >
          {value ? "编辑动作" : "配置动作"}
        </Button>
        {allowEmpty && value && (
          <Button size="small" type="link" onClick={() => onChange(null)}>
            清除动作
          </Button>
        )}
      </Space>
      {parsedSummary && (
        <Typography.Paragraph type="secondary" className="!mb-0 text-xs" style={{ overflowWrap: "anywhere" }}>
          {parsedSummary.description}
        </Typography.Paragraph>
      )}
      <Modal
        open={draft !== null}
        title={<ModalTitle title="配置执行动作" />}
        width={MODAL_WIDTH.md}
        onCancel={() => setDraft(null)}
        okText="确定"
        cancelText="取消"
        okButtonProps={{ disabled: !binding }}
        onOk={() => {
          if (binding) {
            onChange(binding);
            setDraft(null);
          }
        }}
      >
        {draft && <ActionBindingEditor value={draft} onChange={setDraft} />}
        {error && <Typography.Text type="danger" className="mt-2 block text-xs">{error}</Typography.Text>}
      </Modal>
    </>
  );
}
