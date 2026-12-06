import type { DynamicConfigItem, DynamicConfigType } from "../types/config";

export type DynamicConfigPreset = Pick<DynamicConfigItem, "id" | "type" | "content"> & { name: string };
export const FEEDBACK_FORM_CONFIG_ID = "feedback_form";

export const DYNAMIC_CONFIG_PRESETS: readonly DynamicConfigPreset[] = [
  {name:"可信原生动作来源（安全配置）",id:"trusted_action_origins",type:"string_array",content:"[]"},
  {
    name: "登录通知",
    id: "login_page_notice",
    type: "object_array",
    content: JSON.stringify([
      { text: "登录通知", title: "1", bold: "0", color: "default", lineBreaksAfter: "0" },
      { text: "请使用已注册的账号登录。", title: "0", bold: "0", color: "default", lineBreaksAfter: "0" },
    ]),
  },
  {
    name: "VIP 账号投稿邀请",
    id: "ask_for_vip_account",
    type: "string",
    content: JSON.stringify({ text: "检测到您登录了VIP账号，是否参与投稿计划？", show: 1 }),
  },
  {
    name: "联系我们",
    id: "pm-contact-us",
    type: "html",
    content: "<p>如有问题，请通过应用内「意见反馈」联系我们。</p>",
  },
  {
    name: "兑换规则",
    id: "redeem_rule",
    type: "html",
    content: "<p><strong>兑换规则</strong></p><p>请登录账号后输入有效的兑换码，兑换成功后奖励将发放至当前账号。</p><p>每个账号仅可兑换同一兑换码一次，具体奖励及有效期以兑换码为准。</p>",
  },
  {
    name: "提升配额方式",
    id: "gain_method",
    type: "object_array",
    content: JSON.stringify([
      { title: "签到", icon: "checkin", target: "/checkin", enable: "1" },
      { title: "兑换码", icon: "redeem", target: "/redeem", enable: "1" },
      { title: "联系作者", icon: "contact", target: "/contact", enable: "1" },
    ]),
  },
  {
    name: "一起听人数上限",
    id: "listen_together_max_people",
    type: "number",
    content: "8",
  },
];

export const DYNAMIC_CONFIG_TYPE_META: Record<DynamicConfigType, { label: string; color: string; hint: string }> = {
  string: { label: "字符串", color: "geekblue", hint: "通用纯文本配置" },
  number: { label: "数字", color: "blue", hint: "保存为文本，服务端校验为有限数值" },
  url: { label: "URL 链接", color: "green", hint: "填写完整的 http / https 链接" },
  html: { label: "HTML 片段", color: "orange", hint: "富文本片段，支持样式与标签渲染" },
  object_array: { label: "对象数组", color: "purple", hint: "逐项添加对象，每个对象填写键和值" },
  string_array: { label: "字符串数组", color: "cyan", hint: "每个输入框对应数组中的一项" },
};

export const DYNAMIC_CONFIG_TYPE_OPTIONS = Object.entries(DYNAMIC_CONFIG_TYPE_META).map(([value, meta]) => ({
  value: value as DynamicConfigType,
  label: meta.label,
}));
