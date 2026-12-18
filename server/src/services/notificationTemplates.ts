import type { NotificationCategory } from "../db/notificationStore";
import { PM_DOC_SCHEMA_VERSION, type PmDoc, type PmDocCardTone } from "./pmDocService";

export type NotificationTemplateVariable = {
  key: string;
  label: string;
  example: string;
};

export type BuiltinNotificationTemplate = {
  code: string;
  category: NotificationCategory;
  name: string;
  description: string;
  tone: PmDocCardTone;
  titleTemplate: string;
  bodyDoc: PmDoc;
  variables: NotificationTemplateVariable[];
};

export const BUILTIN_NOTIFICATION_TEMPLATES: readonly BuiltinNotificationTemplate[] = [
  {
    code: "benefit_granted",
    category: "benefit",
    name: "权益发放通知",
    description: "管理员通过批量权益发放为用户增加 VIP 时长或永久下载次数时触发。",
    tone: "emerald",
    titleTemplate: "你收到一笔新的权益发放",
    variables: [
      { key: "benefitSummary", label: "权益摘要", example: "VIP 30 天 + 50 次永久下载" },
      { key: "remark", label: "发放说明", example: "活动奖励补发" },
      { key: "grantedAt", label: "发放时间", example: "2026-12-17 20:00" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "系统已为你的账号发放新的权益，现已即时生效。" },
          ],
        },
        {
          type: "kv_card",
          tone: "emerald",
          items: [
            { label: "发放内容", value: "{{benefitSummary}}", accent: true },
            { label: "说明备注", value: "{{remark}}" },
            { label: "到账时间", value: "{{grantedAt}}" },
          ],
        },
      ],
    },
  },
  {
    code: "feedback_replied",
    category: "interaction",
    name: "意见反馈回复通知",
    description: "管理员回复用户提交的意见反馈时触发。",
    tone: "brand",
    titleTemplate: "你的意见反馈收到了回复",
    variables: [
      { key: "feedbackType", label: "反馈类型", example: "功能建议" },
      { key: "replyExcerpt", label: "回复摘要", example: "感谢反馈，该问题已在最新版本修复。" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你提交的「" },
            { type: "text", text: "{{feedbackType}}", bold: true, tone: "brand" },
            { type: "text", text: "」反馈已有官方答复：" },
          ],
        },
        {
          type: "callout",
          tone: "brand",
          text: "{{replyExcerpt}}",
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "查看反馈详情",
              binding: { default: "pm://action/open_page?page=feedback_history" },
            },
          ],
        },
      ],
    },
  },
  {
    code: "qa_replied",
    category: "interaction",
    name: "问答提问答复通知",
    description: "管理员对用户在常见问题区提交的提问进行私有答复或公开解答时触发。",
    tone: "violet",
    titleTemplate: "你的提问已收到官方答复",
    variables: [
      { key: "questionTitle", label: "问题标题", example: "如何导出本地歌单？" },
      { key: "replyExcerpt", label: "答复摘要", example: "可在设置 → 数据管理中一键备份。" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你的提问「" },
            { type: "text", text: "{{questionTitle}}", bold: true },
            { type: "text", text: "」已收到官方答复：" },
          ],
        },
        {
          type: "callout",
          tone: "violet",
          text: "{{replyExcerpt}}",
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "查看我的提问",
              binding: { default: "pm://action/open_dialog?dialog=my_questions" },
            },
          ],
        },
      ],
    },
  },
  {
    code: "cloud_submission_approved",
    category: "interaction",
    name: "云盘投稿通过通知",
    description: "用户投稿的云盘歌曲审核通过并上架时触发。",
    tone: "emerald",
    titleTemplate: "你的云盘音乐投稿已通过审核",
    variables: [
      { key: "songName", label: "歌曲名称", example: "稻香" },
      { key: "artistName", label: "歌手名称", example: "周杰伦" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你投稿的歌曲 " },
            { type: "text", text: "{{songName}} - {{artistName}}", bold: true, tone: "emerald" },
            { type: "text", text: " 已通过审核，现已在音乐空间开放试听。" },
          ],
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "查看投稿记录",
              binding: { default: "pm://action/open_page?page=cloud_music_submission&tab=history" },
            },
          ],
        },
      ],
    },
  },
  {
    code: "cloud_submission_rejected",
    category: "interaction",
    name: "云盘投稿未通过通知",
    description: "用户投稿的云盘歌曲审核被拒绝时触发。",
    tone: "amber",
    titleTemplate: "你的云盘音乐投稿未通过审核",
    variables: [
      { key: "songName", label: "歌曲名称", example: "示例歌曲" },
      { key: "reason", label: "审核说明", example: "音频文件不完整或音质异常" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你投稿的歌曲「" },
            { type: "text", text: "{{songName}}", bold: true },
            { type: "text", text: "」暂未通过审核。" },
          ],
        },
        {
          type: "callout",
          tone: "amber",
          text: "未通过原因：{{reason}}",
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "前往修改并重新投稿",
              binding: { default: "pm://action/open_page?page=cloud_music_submission&tab=history" },
            },
          ],
        },
      ],
    },
  },
  {
    code: "firefly_reward_settled",
    category: "benefit",
    name: "萤火计划奖励结算通知",
    description: "萤火计划贡献者周期奖励发放完成时触发。",
    tone: "amber",
    titleTemplate: "萤火计划贡献奖励已到账",
    variables: [
      { key: "rewardText", label: "奖励内容", example: "+20 次永久下载" },
      { key: "periodLabel", label: "结算周期", example: "2026-12-17" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "感谢你参与萤火计划，本期贡献奖励已结算至你的账号。" },
          ],
        },
        {
          type: "kv_card",
          tone: "amber",
          items: [
            { label: "本次奖励", value: "{{rewardText}}", accent: true },
            { label: "结算周期", value: "{{periodLabel}}" },
          ],
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "前往萤火计划",
              binding: { default: "pm://action/open_page?page=credential_contribution&tab=rewards" },
            },
          ],
        },
      ],
    },
  },
];

export const BUILTIN_TEMPLATE_MAP = new Map(
  BUILTIN_NOTIFICATION_TEMPLATES.map((t) => [t.code, t]),
);
