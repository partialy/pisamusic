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
  // ==================== 权益与活动 (benefit) ====================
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
      { key: "grantedAt", label: "发放时间", example: "2026-12-18 20:00" },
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
    code: "vip_updated",
    category: "benefit",
    name: "VIP 权益变更通知",
    description: "管理员在用户管理中单独或批量赋予、调整或取消账号 VIP 权益时触发。",
    tone: "amber",
    titleTemplate: "你的账号 VIP 权益已更新",
    variables: [
      { key: "actionLabel", label: "变更类型", example: "已开通 / 延长 VIP" },
      { key: "detailText", label: "变更详情", example: "VIP Lv1，有效期至 2027-01-18 00:00" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "管理员已更新你的账号 VIP 状态，变更即时生效。" },
          ],
        },
        {
          type: "kv_card",
          tone: "amber",
          items: [
            { label: "变更结果", value: "{{actionLabel}}", accent: true },
            { label: "权益详情", value: "{{detailText}}" },
          ],
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "查看个人资料",
              binding: { default: "pm://action/open_page?page=profile" },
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
    description: "萤火计划每日巡检或管理员历史补发完成奖励结算、永久下载次数到账时触发。",
    tone: "amber",
    titleTemplate: "萤火计划贡献奖励已到账",
    variables: [
      { key: "rewardText", label: "奖励内容", example: "+20 次永久下载" },
      { key: "periodLabel", label: "结算日期", example: "2026-12-17" },
      { key: "source", label: "贡献音源", example: "KG" },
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
            { label: "贡献音源", value: "{{source}}" },
            { label: "结算日期", value: "{{periodLabel}}" },
          ],
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "查看奖励明细",
              binding: { default: "pm://action/open_page?page=credential_contribution&tab=rewards" },
            },
          ],
        },
      ],
    },
  },

  // ==================== 互动与审核 (interaction) ====================
  {
    code: "cloud_submission_approved",
    category: "interaction",
    name: "云盘投稿通过通知",
    description: "管理员审核通过用户投稿的云盘歌曲并上架时触发。",
    tone: "emerald",
    titleTemplate: "你的云盘音乐投稿已通过审核",
    variables: [
      { key: "songName", label: "歌曲名称", example: "稻香" },
      { key: "artistName", label: "歌手名称", example: "周杰伦" },
      { key: "reason", label: "审核备注", example: "管理员审核通过" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你投稿的歌曲 " },
            { type: "text", text: "{{songName}} - {{artistName}}", bold: true, tone: "emerald" },
            { type: "text", text: " 已通过审核，现已在音乐空间开放。" },
          ],
        },
        {
          type: "callout",
          tone: "emerald",
          text: "审核说明：{{reason}}",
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
    description: "管理员驳回或违规销毁用户投稿的云盘歌曲时触发。",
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
          text: "审核反馈：{{reason}}",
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
    code: "firefly_submission_approved",
    category: "interaction",
    name: "萤火计划审核通过通知",
    description: "管理员（或自动复核）审核通过用户的萤火计划凭据投稿时触发。",
    tone: "emerald",
    titleTemplate: "你的萤火计划投稿已通过审核",
    variables: [
      { key: "source", label: "投稿音源", example: "KG" },
      { key: "reason", label: "审核反馈", example: "审核通过，已加入共享号池" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你提交的 " },
            { type: "text", text: "{{source}}", bold: true, tone: "emerald" },
            { type: "text", text: " 萤火计划凭据已通过审核并生效，感谢你的贡献！" },
          ],
        },
        {
          type: "callout",
          tone: "emerald",
          text: "审核反馈：{{reason}}",
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "查看我的投稿",
              binding: { default: "pm://action/open_page?page=credential_contribution&tab=mine" },
            },
          ],
        },
      ],
    },
  },
  {
    code: "firefly_submission_rejected",
    category: "interaction",
    name: "萤火计划审核未通过通知",
    description: "管理员审核驳回用户的萤火计划凭据投稿并填写审核反馈时触发。",
    tone: "amber",
    titleTemplate: "你的萤火计划投稿未通过审核",
    variables: [
      { key: "source", label: "投稿音源", example: "KG" },
      { key: "reason", label: "审核反馈", example: "当前凭据会员已过期，请重新登录后提交" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你提交的 " },
            { type: "text", text: "{{source}}", bold: true, tone: "amber" },
            { type: "text", text: " 萤火计划凭据未通过审核。" },
          ],
        },
        {
          type: "callout",
          tone: "amber",
          text: "审核反馈：{{reason}}",
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "前往萤火计划",
              binding: { default: "pm://action/open_page?page=credential_contribution&tab=mine" },
            },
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
    code: "qa_comment_replied",
    category: "interaction",
    name: "问答评论收到回复通知",
    description: "其他用户在常见问题评论区回复你的评论时触发。",
    tone: "violet",
    titleTemplate: "{{replierName}} 回复了你的评论",
    variables: [
      { key: "replierName", label: "回复人昵称", example: "音乐爱好者" },
      { key: "faqTitle", label: "问答标题", example: "如何切换音源？" },
      { key: "replyExcerpt", label: "回复内容", example: "在设置里开启自动换源就可以了。" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "{{replierName}}", bold: true, tone: "violet" },
            { type: "text", text: " 在问答「{{faqTitle}}」中回复了你：" },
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
              label: "前往常见问题",
              binding: { default: "pm://action/open_page?page=faq" },
            },
          ],
        },
      ],
    },
  },

  // ==================== 系统与安全 (system) ====================
  {
    code: "firefly_credential_disabled",
    category: "system",
    name: "萤火计划凭据失效停用提醒",
    description: "每日巡检或管理员人工复检发现投稿凭据失效/过期并自动停用时触发。",
    tone: "rose",
    titleTemplate: "你的萤火计划 {{source}} 凭据已自动停用",
    variables: [
      { key: "source", label: "音源", example: "KG" },
      { key: "reason", label: "停用说明", example: "投稿已失效或未开通会员，请尽快更新凭据" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你在萤火计划中贡献的 " },
            { type: "text", text: "{{source}}", bold: true, tone: "rose" },
            { type: "text", text: " 凭据校验未通过，系统已自动停用该凭据。" },
          ],
        },
        {
          type: "callout",
          tone: "rose",
          text: "{{reason}}",
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "前往更新凭据",
              binding: { default: "pm://action/open_page?page=credential_contribution&tab=mine" },
            },
          ],
        },
      ],
    },
  },
  {
    code: "firefly_credential_20028",
    category: "system",
    name: "萤火计划凭据 20028 异常停用提醒",
    description: "酷狗/概念版凭据在巡检、人工排查或取链时触发 20028 错误并短暂禁用时触发。",
    tone: "rose",
    titleTemplate: "你的萤火计划 {{source}} 凭据请求发生错误",
    variables: [
      { key: "source", label: "音源", example: "KG" },
      { key: "credentialId", label: "凭据 ID", example: "cred_demo_20028" },
      { key: "notificationId", label: "通知 ID", example: "notification_demo_20028" },
      { key: "reason", label: "错误说明", example: "请求发生了错误，请重新登录。" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "请求发生了错误，请重新登录。" },
          ],
        },
        {
          type: "action_bar",
          actions: [
            { label: "重新校验并启用", binding: { default: "pm://action/appeal_20028?credentialId={{credentialId}}&notificationId={{notificationId}}" } },
            {
              label: "前往萤火计划",
              binding: { default: "pm://action/open_page?page=credential_contribution&tab=mine" },
            },
          ],
        },
      ],
    },
  },
  {
    code: "download_permission_changed",
    category: "system",
    name: "下载权限变更通知",
    description: "管理员单独或批量修改账号的歌曲下载权限策略时触发。",
    tone: "brand",
    titleTemplate: "你的歌曲下载权限已变更",
    variables: [
      { key: "modeLabel", label: "权限状态", example: "已暂停歌曲下载权限" },
      { key: "remark", label: "变更说明", example: "触发风控限制，如有疑问请联系作者" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "管理员已更新你的账号下载权限策略。" },
          ],
        },
        {
          type: "kv_card",
          tone: "brand",
          items: [
            { label: "当前策略", value: "{{modeLabel}}", accent: true },
            { label: "说明备注", value: "{{remark}}" },
          ],
        },
      ],
    },
  },
  {
    code: "im_muted",
    category: "system",
    name: "联系作者禁言提醒",
    description: "管理员在联系作者收件箱中对用户设置限时或永久禁言时触发。",
    tone: "rose",
    titleTemplate: "你的「联系作者」发言已被限制",
    variables: [
      { key: "durationLabel", label: "限制时长", example: "限制至 2026-12-25 12:00" },
      { key: "reason", label: "限制原因", example: "发送重复刷屏消息" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "你的账号在「联系作者」会话中的发言功能已被管理员限制。" },
          ],
        },
        {
          type: "kv_card",
          tone: "rose",
          items: [
            { label: "限制状态", value: "{{durationLabel}}", accent: true },
            { label: "限制原因", value: "{{reason}}" },
          ],
        },
      ],
    },
  },
  {
    code: "im_unmuted",
    category: "system",
    name: "联系作者解除禁言通知",
    description: "管理员解除用户在联系作者收件箱中的禁言限制时触发。",
    tone: "emerald",
    titleTemplate: "你的「联系作者」发言限制已解除",
    variables: [
      { key: "operatedAt", label: "解除时间", example: "2026-12-18 12:00" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "管理员已于 {{operatedAt}} 解除你在「联系作者」中的发言限制，现已可正常发送消息。" },
          ],
        },
      ],
    },
  },
  {
    code: "account_unbanned",
    category: "system",
    name: "账号解封恢复通知",
    description: "管理员将封禁状态的账号恢复为正常状态时触发。",
    tone: "emerald",
    titleTemplate: "你的账号已恢复正常使用",
    variables: [
      { key: "operatedAt", label: "恢复时间", example: "2026-12-18 12:00" },
    ],
    bodyDoc: {
      schemaVersion: PM_DOC_SCHEMA_VERSION,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "管理员已于 {{operatedAt}} 解除你账号的封禁限制，欢迎回来！请遵守社区与使用规范。" },
          ],
        },
      ],
    },
  },
];

export const BUILTIN_TEMPLATE_MAP = new Map(
  BUILTIN_NOTIFICATION_TEMPLATES.map((t) => [t.code, t]),
);
