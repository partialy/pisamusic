import { useEffect, useRef, useState } from "react";
import { Alert, Button, Form, Input, InputNumber, Space, Switch, Tag, Typography, message } from "antd";
import { SaveOutlined, UndoOutlined } from "@ant-design/icons";
import type { TextAreaRef } from "antd/es/input/TextArea";
import { getFireflyActivitySettings, saveFireflyActivitySettings, type FireflyActivitySettings } from "../../api/musicCredentials";

const variableLabels: Record<string, string> = {
  leaderboardLimit: "榜单人数",
  rewardRatio: "奖励比例",
  settlementTime: "结算时间",
  dailyMin: "每日保底",
  dailyCap: "每日上限",
  nicknamePrivacy: "昵称隐私",
  avatarPrivacy: "头像隐私",
  rewardPrivacy: "奖励隐私",
  growthRatio: "成长值比例",
};
const token = (key: string) => `{{${key}}}`;

async function copyVariable(value: string) {
  try {
    if (navigator.clipboard) {
      await navigator.clipboard.writeText(value);
      return;
    }
  } catch {
    /* HTTP 环境回退到选区复制。 */
  }
  const node = document.createElement("textarea");
  node.value = value;
  node.style.position = "fixed";
  node.style.opacity = "0";
  document.body.appendChild(node);
  try {
    node.select();
    if (!document.execCommand("copy")) throw Error("复制失败");
  } finally {
    node.remove();
  }
}

export default function FireflyActivitySettingsPanel({ version }: { version: number }) {
  const [form] = Form.useForm<FireflyActivitySettings>();
  const [saved, setSaved] = useState<FireflyActivitySettings>();
  const [saving, setSaving] = useState(false);
  const editor = useRef<TextAreaRef>(null);
  const cursor = useRef<{ start: number; end: number }>();
  const draft = Form.useWatch([], form) as Partial<FireflyActivitySettings> | undefined;

  useEffect(() => {
    let active = true;
    getFireflyActivitySettings()
      .then((data) => {
        if (active) {
          setSaved(data);
          form.setFieldsValue(data);
        }
      })
      .catch((e) => message.error(e.message));
    return () => {
      active = false;
    };
  }, [version, form]);

  const remember = () => {
    const el = editor.current?.resizableTextArea?.textArea;
    if (el) cursor.current = { start: el.selectionStart, end: el.selectionEnd };
  };

  function insert(key: string) {
    const value = String(form.getFieldValue("rulesText") ?? "");
    const { start, end } = cursor.current ?? { start: value.length, end: value.length };
    const t = token(key);
    form.setFieldValue("rulesText", value.slice(0, start) + t + value.slice(end));
    const next = start + t.length;
    cursor.current = { start: next, end: next };
    requestAnimationFrame(() => {
      editor.current?.focus();
      editor.current?.resizableTextArea?.textArea?.setSelectionRange(next, next);
    });
  }

  const variables = {
    ...saved?.variables,
    leaderboardLimit: String(draft?.leaderboardLimit ?? saved?.leaderboardLimit ?? 10),
    nicknamePrivacy: draft?.maskNickname ? "脱敏昵称" : "公开昵称",
    avatarPrivacy: draft?.maskAvatar ? "匿名头像" : "公开头像",
    rewardPrivacy: draft?.maskRewardCount ? "隐藏" : "公开",
  };
  const preview = String(draft?.rulesText ?? "").replace(/\{\{([^{}]+)\}\}/g, (full, key) => variables[key as keyof typeof variables] ?? full);
  const flag = (name: keyof FireflyActivitySettings, label: string, disabled = false) => (
    <Form.Item name={name} label={label} valuePropName="checked">
      <Switch checkedChildren="开启" unCheckedChildren="关闭" disabled={disabled} />
    </Form.Item>
  );

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div className="flex items-center gap-2 flex-wrap">
          <h2 className="pisa-panel-title">萤火活动配置</h2>
          {saved && <Tag style={{ marginInlineEnd: 0 }}>版本 v{saved.revision}</Tag>}
        </div>
        <Space size={8} wrap>
          <Button
            icon={<UndoOutlined />}
            disabled={!saved || saving}
            onClick={() => {
              if (saved) form.setFieldsValue(saved);
            }}
          >
            撤销修改
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!saved}
            onClick={() => form.submit()}
          >
            保存活动配置
          </Button>
        </Space>
      </div>

      <div className="pisa-panel-body">
        <Form
          form={form}
          layout="vertical"
          disabled={!saved || saving}
          onFinish={async (values) => {
            if (!saved) return;
            setSaving(true);
            try {
              const data = await saveFireflyActivitySettings({ ...saved, ...values, revision: saved.revision });
              setSaved(data);
              form.setFieldsValue(data);
              message.success("活动配置已保存");
            } catch (e) {
              message.error(e instanceof Error ? e.message : "保存失败");
            } finally {
              setSaving(false);
            }
          }}
        >
          <div className="space-y-5">
            <div>
              <div className="text-sm font-semibold pisa-text-primary mb-3">排行榜展示</div>
              <Space wrap size="large">
                {flag("leaderboardEnabled", "展示贡献榜")}
                <Form.Item name="leaderboardLimit" label="排行榜展示数量" rules={[{ required: true }]}>
                  <InputNumber min={3} max={100} precision={0} addonAfter="人" />
                </Form.Item>
                {flag("includeHistorical", "展示历史贡献者")}
                {flag("showRankGap", "展示入榜差距", !!draft?.maskRewardCount)}
              </Space>
            </div>

            <div>
              <div className="text-sm font-semibold pisa-text-primary mb-3">隐私保护</div>
              <Space wrap size="large">
                {flag("maskNickname", "昵称脱敏")}
                {flag("maskAvatar", "头像脱敏")}
                {flag("maskRewardCount", "奖励次数脱敏")}
              </Space>
              {draft?.maskRewardCount && (
                <Alert
                  type="info"
                  showIcon
                  className="mb-3"
                  message="开启次数脱敏后自动隐藏入榜差距，旧版客户端不返回榜单。"
                />
              )}
              <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3">
                <div className="text-xs font-medium pisa-text-secondary mb-2">榜单预览（示例）</div>
                {draft?.leaderboardEnabled === false ? (
                  <span className="text-xs pisa-text-tertiary">贡献榜已关闭</span>
                ) : (
                  <Space wrap>
                    <Tag>TOP {draft?.leaderboardLimit ?? 10}</Tag>
                    <Tag>{draft?.maskAvatar ? "匿名头像" : "公开头像"}</Tag>
                    <span>{draft?.maskNickname ? "音***家" : "音乐玩家"}</span>
                    <Tag>萤火 Lv.5</Tag>
                    <Typography.Text strong>{draft?.maskRewardCount ? "****" : "2,850"} 次</Typography.Text>
                  </Space>
                )}
              </div>
            </div>

            <div>
              <div className="text-sm font-semibold pisa-text-primary mb-2">活动规则</div>
              <Space wrap className="mb-2">
                {Object.entries(variableLabels).map(([key, label]) => (
                  <Space.Compact key={key}>
                    <Button size="small" onMouseDown={(e) => e.preventDefault()} onClick={() => insert(key)}>
                      {label} · 插入
                    </Button>
                    <Button
                      size="small"
                      onClick={async () => {
                        try {
                          await copyVariable(token(key));
                          message.success(`已复制 ${token(key)}`);
                        } catch {
                          message.error("复制失败");
                        }
                      }}
                    >
                      复制
                    </Button>
                  </Space.Compact>
                ))}
              </Space>
              <Form.Item name="rulesText" rules={[{ required: true, whitespace: true, max: 12000 }]}>
                <Input.TextArea ref={editor} rows={8} onSelect={remember} onBlur={remember} maxLength={12000} showCount />
              </Form.Item>
              <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3">
                <div className="text-xs font-medium pisa-text-secondary mb-2">规则实时预览</div>
                <Typography.Paragraph className="!mb-0 whitespace-pre-wrap">{preview}</Typography.Paragraph>
              </div>
            </div>

            <div>
              <div className="text-sm font-semibold pisa-text-primary mb-2">授权说明</div>
              <Alert
                type="warning"
                showIcon
                className="mb-3"
                message="修改授权说明将更新授权版本，客户端需重新确认；请保留凭据用途、安全存储和撤回说明。"
              />
              <Form.Item name="consentText" className="!mb-0" rules={[{ required: true, whitespace: true, max: 12000 }]}>
                <Input.TextArea rows={6} maxLength={12000} showCount />
              </Form.Item>
            </div>
          </div>
        </Form>
      </div>
    </section>
  );
}
