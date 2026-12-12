import type { RawEntity } from "../../types/rawRecord";

type EntityDefinition = {
  table: string;
  primaryKey?: "id" | "uuid" | "event_id" | "batch_id";
  readable: Record<string, string>;
  protected?: Record<string, string>;
};

const sharedDevice = {
  id: "设备 ID", fingerprint: "设备指纹", device_name: "设备名称",
  os_version: "系统版本", app_version: "应用版本", locked: "封禁标记",
  lock_end_time: "封禁截止时间", first_seen_at: "首次上报时间", last_active_at: "最后活跃时间",
  first_seen_ip: "首次上报 IP", last_seen_ip: "最后上报 IP", extra_info: "扩展设备信息",
};

// readable 是显式授权投影，protected 仅登记元数据；不能仅因发现新列而自动开放字段值。
export const registry: Record<RawEntity, EntityDefinition> = {
  user: {
    table: "users",
    readable: {
      id: "用户 ID", email: "邮箱", phone: "手机号", username: "登录名",
      display_name: "昵称", avatar: "头像地址", avatar_key: "头像标识",
      gender: "性别", birthday: "生日", bio: "简介",
      vip_enabled: "VIP 开关", vip_expires_at: "VIP 到期时间", vip_level: "VIP 等级",
      sync_version: "同步版本", sync_log_floor: "同步日志下限",
      created_at: "创建时间", updated_at: "更新时间", last_login_at: "最后认证活动时间",
      account_status: "账号存储状态", ban_expires_at: "封禁截止时间",
      username_change_day: "登录名修改日期", username_change_count: "登录名修改次数",
      username_lower: "登录名小写辅助列", nonempty_phone: "非空手机号辅助列",
    },
    protected: { password_hash: "密码哈希" },
  },
  "android-device": {
    table: "device_info",
    readable: {
      ...sharedDevice, brand: "品牌", model: "型号", sdk_version: "SDK 版本",
      app_version_code: "应用版本号", last_country_code: "最后国家代码",
      last_timezone: "最后时区", last_locale: "最后语言区域",
    },
  },
  "desktop-device": {
    table: "desktop_device_info",
    readable: { ...sharedDevice, hostname: "主机名", os_name: "系统名称", platform: "平台", arch: "架构" },
  },
  "verification-code": {
    table: "verification_code_records",
    readable: {
      id: "记录 ID", channel: "发送通道", target: "目标联系人", purpose: "验证码用途",
      user_id: "关联用户 ID", device_id: "触发设备 ID", client_ip: "客户端 IP",
      user_agent: "客户端 UA", status: "数据库存储状态", error_message: "发送错误信息",
      created_at: "创建时间", expires_at: "失效时间", verified_at: "验证时间",
    },
    protected: { code: "验证码" },
  },
  "feedback": {
    table: "feedback", primaryKey: "id",
    readable: {"id":"记录 ID","created_at":"创建时间","feedback_type":"反馈类型","description":"描述","contact":"联系方式","status":"状态","processed_at":"处理时间","user_id":"用户 ID","device_kind":"设备类型","device_id":"设备 ID","reply_content":"回复内容","replied_at":"回复时间","reply_read":"回复已读","remark":"备注"},
    protected: {"device_json":"设备快照","reply_images":"回复图片"},
  },
  "fault-report": {
    table: "fault_reports", primaryKey: "id",
    readable: {"id":"报告 ID","user_id":"用户 ID","scene":"场景","platform":"平台","arch":"架构","app_version":"应用版本","app_version_code":"应用版本号","os_version":"系统版本","sdk_int":"SDK 版本","brand":"品牌","model":"型号","network_type":"网络类型","log_count":"日志条数","status":"状态","created_at":"创建时间","processed_at":"处理时间"},
    protected: {},
  },
  "announcement": {
    table: "announcements", primaryKey: "id",
    readable: {"id":"公告 ID","time":"发布时间","publisher":"发布人","confirm_text":"确认文案","show_every_time":"每次显示","show_goto_button":"显示跳转按钮","sort_order":"排序","enabled":"启用状态","announcement_version":"公告版本"},
    protected: {"content_json":"公告正文结构","delivery_json":"投放配置","goto_url":"跳转地址"},
  },
  "file": {
    table: "file_records", primaryKey: "id",
    readable: {"id":"文件 ID","usage_type":"用途","owner_type":"归属类型","owner_user_id":"归属用户","platform":"平台","version":"版本","asset_type":"资产类型","provider":"存储供应商","bucket":"存储桶","object_key":"对象标识","hash":"文件哈希","file_name":"文件名","mime_type":"MIME 类型","file_size":"文件大小","status":"状态","referenced_by":"引用关系","created_at":"创建时间","deleted_at":"删除时间"},
    protected: {"owner_snapshot_json":"归属快照","download_url":"下载地址"},
  },
  "update-history": {
    table: "update_history", primaryKey: "id",
    readable: {"id":"记录 ID","platform":"平台","version":"版本","update_time":"更新时间","force_update":"强制更新","update_content":"更新内容","release_file_id":"发布文件 ID","created_at":"创建时间","deleted_at":"删除时间"},
    protected: {"download_url":"下载地址","official_url":"官网地址"},
  },
  "cloud-track": {
    table: "cloud_music_tracks", primaryKey: "uuid",
    readable: {"uuid":"歌曲 UUID","status":"状态","upload_state":"上传状态","status_reason":"状态原因","title":"歌曲名","artist":"歌手","album":"专辑","duration_ms":"时长（毫秒）","format":"格式","codec":"编码","bitrate":"码率","sample_rate":"采样率","channels":"声道数","year":"年份","track_no":"曲目号","lyrics_format":"歌词格式","reviewed_by":"审核人","reviewed_at":"审核时间","created_at":"创建时间","updated_at":"更新时间","deleted_at":"删除时间"},
    protected: {"metadata_json":"音频元数据"},
  },
  "share": {
    table: "share_records", primaryKey: "uuid",
    readable: {"uuid":"分享 UUID","type":"类型","source":"音源","source_id":"音源 ID","subject_key":"主题标识","title":"标题","description":"描述","sharer_user_id":"分享人 ID","created_at":"创建时间","updated_at":"更新时间","access_count":"访问次数","valid":"有效状态","invalidated_at":"失效时间","active_subject":"有效主题辅助列"},
    protected: {"cover_url":"封面地址","raw_json":"分享内容","sharer_snapshot_json":"分享人快照"},
  },
  "checkin-log": {
    table: "user_checkin_logs", primaryKey: "id",
    readable: {"id":"签到 ID","user_id":"用户 ID","checkin_day":"签到日期","streak_days":"连续天数","cycle_day":"周期天数","reward_type":"奖励类型","extra_quota_granted":"发放额外次数","vip_days_granted":"发放 VIP 天数","vip_level_granted":"发放 VIP 等级","device_kind":"设备类型","device_id":"设备 ID","client_ip":"客户端 IP","created_at":"创建时间"},
    protected: {},
  },
  "song-download": {
    table: "song_download_records", primaryKey: "id",
    readable: {"id":"记录 ID","batch_id":"批次 ID","subject_type":"主体类型","subject_key":"主体标识","user_id":"用户 ID","device_kind":"设备类型","device_id":"设备 ID","platform":"平台","source":"音源","song_id":"歌曲 ID","song_name":"歌名","singer":"歌手","album":"专辑","duration_ms":"时长（毫秒）","quality_key":"音质","download_day":"下载日期","download_week":"下载周","download_month":"下载月","created_at":"创建时间"},
    protected: {"cover_url":"封面地址"},
  },
  "extra-quota-log": {
    table: "song_download_extra_logs", primaryKey: "id",
    readable: {"id":"流水 ID","subject_type":"主体类型","subject_key":"主体标识","delta":"变动次数","balance_after":"变动后余额","source_type":"来源类型","ref_id":"关联 ID","remark":"备注","created_at":"创建时间"},
    protected: {},
  },
  "redemption-code": {
    table: "redemption_codes", primaryKey: "id",
    readable: {"id":"记录 ID","batch_id":"批次 ID","batch_name":"批次名称","reward_type":"奖励类型","reward_amount":"奖励数量","vip_level":"VIP 等级","max_uses":"最大使用次数","used_count":"已使用次数","expires_at":"过期时间","enabled":"启用状态","remark":"备注","created_by":"创建人","created_at":"创建时间","updated_at":"更新时间"},
    protected: {"code":"兑换码"},
  },
  "redemption-log": {
    table: "redemption_logs", primaryKey: "id",
    readable: {"id":"记录 ID","code_id":"兑换码 ID","user_id":"用户 ID","reward_type":"奖励类型","reward_amount":"奖励数量","vip_level":"VIP 等级","created_at":"创建时间"},
    protected: {"code":"兑换码"},
  },
  "benefit-batch": {
    table: "user_benefit_grant_batches", primaryKey: "id",
    readable: {"id":"批次 ID","request_id":"请求 ID","remark":"发放原因","operator":"操作人","status":"状态","total_count":"总人数","success_count":"成功人数","failed_count":"失败人数","retry_count":"重试次数","lease_until":"租约截止时间","revision":"修订版本","created_at":"创建时间","started_at":"开始时间","completed_at":"完成时间","updated_at":"更新时间"},
    protected: {"request_hash":"请求哈希","benefits_json":"权益参数","lease_owner":"租约持有者"},
  },
  "benefit-record": {
    table: "user_benefit_grant_records", primaryKey: "id",
    readable: {"id":"执行记录 ID","batch_id":"批次 ID","user_id":"用户 ID","username_snapshot":"用户名快照","nickname_snapshot":"昵称快照","status":"状态","attempt_count":"执行次数","error_code":"错误码","error_message":"错误信息","created_at":"创建时间","completed_at":"完成时间","updated_at":"更新时间"},
    protected: {"before_json":"变更前快照","after_json":"变更后快照","result_json":"执行结果","attempt_history_json":"执行历史"},
  },
  "direct-message": {
    table: "direct_messages", primaryKey: "id",
    readable: {"id":"消息 ID","user_id":"用户 ID","android_device_id":"手机设备 ID","desktop_device_id":"桌面设备 ID","content":"消息内容","created_by_admin":"发送管理员","created_at":"创建时间","read_at":"阅读时间","read_platform":"阅读平台","read_device_id":"阅读设备 ID"},
    protected: {},
  },
  "app-share": {
    table: "app_share_records", primaryKey: "id",
    readable: {"id":"分享 ID","device_kind":"设备类型","device_id":"设备 ID","user_id":"用户 ID","identity_key":"身份标识","created_at":"创建时间","last_requested_at":"最后请求时间","last_visit_at":"最后访问时间","last_download_at":"最后下载时间","visit_count":"访问次数","download_count":"下载次数","android_download_count":"手机端下载次数","desktop_download_count":"桌面端下载次数","valid":"有效状态","invalidated_at":"失效时间"},
    protected: {"code":"分享短码","user_snapshot_json":"用户快照","device_snapshot_json":"设备快照"},
  },
  "music-link-log": {
    table: "music_link_logs", primaryKey: "id",
    readable: {"id":"记录 ID","created_at":"创建时间","completed_at":"完成时间","duration_ms":"耗时（毫秒）","user_id":"用户 ID","device_id":"设备 ID","device_kind":"设备类型","client_ip":"客户端 IP","source":"音源","song_id":"歌曲 ID","purpose":"用途","requested_quality":"请求音质","effective_quality":"实际音质","cache_status":"缓存状态","cache_hit":"缓存命中","cache_key":"缓存标识","operation_id":"操作 ID","status":"状态","http_status":"HTTP 状态","error_stage":"错误阶段","error_code":"错误码","error_message":"错误信息"},
    protected: {"media_url":"媒体地址","trace_json":"链路详情","response_json":"响应详情"},
  },
  "scheduled-task": {
    table: "scheduled_tasks", primaryKey: "id",
    readable: {"id":"任务 ID","type":"任务类型","name":"任务名称","schedule_type":"调度类型","interval_ms":"固定间隔","min_interval_ms":"最小间隔","max_interval_ms":"最大间隔","enabled":"启用状态","status":"任务状态","next_run_at":"下次执行时间","last_run_at":"最近执行时间","lease_until":"租约截止时间","revision":"版本","created_at":"创建时间","updated_at":"更新时间"},
    protected: {"config_json":"任务配置","resource_key":"资源标识","lease_owner":"租约持有者"},
  },
  "scheduled-task-run": {
    table: "scheduled_task_runs", primaryKey: "id",
    readable: {"id":"执行 ID","task_id":"任务 ID","started_at":"开始时间","finished_at":"结束时间","outcome":"执行结果"},
    protected: {"detail_json":"执行详情"},
  },
  "faq": {
    table: "faq_items", primaryKey: "id",
    readable: {"id":"问题 ID","title":"标题","type":"类型","plain_text":"纯文本正文","visible":"可见状态","sort_order":"排序","created_at":"创建时间","updated_at":"更新时间","answer_summary":"回答摘要","asker_user_id":"提问用户","asker_name":"提问人","source_question_id":"来源问题 ID","scope":"范围","status":"状态","permission":"评论权限","asked_at":"提问时间","answered_at":"回答时间"},
    protected: {"answer_html":"历史 HTML 正文","blocks_json":"历史结构化正文","content_json":"结构化正文"},
  },
  "qa-question": {
    table: "qa_user_questions", primaryKey: "id",
    readable: {"id":"问题 ID","user_id":"用户 ID","request_id":"请求 ID","title":"标题","description":"描述","status":"状态","private_reply":"私下回复","replied_by":"回复人","public_faq_id":"公开 FAQ ID","asked_at":"提问时间","answered_at":"回答时间","created_at":"创建时间","updated_at":"更新时间"},
    protected: {},
  },
  "website-visit": {
    table: "site_visit_records", primaryKey: "id",
    readable: {"id":"记录 ID","domain":"域名","visit_day":"访问日期","visitor_hash":"访客哈希","ip_address":"IP 地址","language":"语言","timezone":"时区","screen_width":"屏幕宽度","screen_height":"屏幕高度","created_at":"创建时间"},
    protected: {"path":"访问路径","referrer":"来源地址","user_agent":"客户端 UA"},
  },
  "website-download": {
    table: "download_records", primaryKey: "id",
    readable: {"id":"记录 ID","domain":"域名","download_day":"下载日期","platform":"平台","version":"版本","file_record_id":"文件 ID","ip_address":"IP 地址","created_at":"创建时间"},
    protected: {"referrer":"来源地址","user_agent":"客户端 UA"},
  },
  "announcement-read": {
    table: "announcement_reads", primaryKey: "id",
    readable: {"id":"记录 ID","announcement_id":"公告 ID","reader_key":"阅读人标识","user_id":"用户 ID","platform":"平台","device_id":"设备 ID","client_ip":"客户端 IP","created_at":"创建时间","read_at":"阅读时间"},
    protected: {"user_snapshot_json":"用户快照","device_snapshot_json":"设备快照","user_agent":"客户端 UA"},
  },
  "app-share-visit": {
    table: "app_share_visits", primaryKey: "event_id",
    readable: {"event_id":"访问事件 ID","share_record_id":"分享记录 ID","visit_day":"访问日期","visitor_hash":"访客哈希","opened_at":"打开时间","navigation_sequence":"导航序号","received_at":"接收时间","browser_device_type":"浏览器设备类型","is_unique_for_share_day":"分享日独立访客","is_unique_global_day":"全局日独立访客"},
    protected: {"code":"分享短码","referrer_path":"来源路径","user_agent":"客户端 UA"},
  },
  "app-share-download": {
    table: "app_share_downloads", primaryKey: "id",
    readable: {"id":"记录 ID","share_record_id":"分享记录 ID","download_record_id":"下载记录 ID","visitor_hash":"访客哈希","download_day":"下载日期","platform":"平台","version":"版本","file_record_id":"文件 ID","attribution_source":"归因来源","triggered_at":"触发时间"},
    protected: {"safe_referrer_path":"来源路径","safe_user_agent":"客户端 UA"},
  },
  "admin-login-audit": {
    table: "admin_login_audit_logs", primaryKey: "id",
    readable: {id:"记录 ID",username:"登录账号",outcome:"登录结果",reason:"原因",client_ip:"客户端 IP",
      peer_ip:"连接对端 IP",user_agent:"浏览器标识",host:"请求主机",protocol:"协议",http_status:"HTTP 状态",
      duration_ms:"耗时（毫秒）",created_at:"登录时间"},
  },
  "device-audit": {
    table: "user_device_audit_logs", primaryKey: "id",
    readable: {"id":"记录 ID","user_id":"用户 ID","device_kind":"设备类型","device_id":"设备 ID","fingerprint":"设备指纹","installation_id":"安装实例 ID","event_type":"事件类型","auth_method":"认证方式","client_ip":"客户端 IP","error_code":"错误码","created_at":"创建时间"},
    protected: {"snapshot_json":"审计快照"},
  },
  "client-log-event": {
    table: "client_log_events", primaryKey: "id",
    readable: {"id":"服务端记录 ID","event_id":"客户端事件 ID","batch_id":"上报批次 ID","user_id":"用户 ID","platform":"平台","device_id":"设备 ID","app_version":"应用版本","trace_id":"链路 ID","span_id":"跨度 ID","parent_span_id":"父跨度 ID","session_id":"会话 ID","occurred_at":"事件发生时间","received_at":"接收时间","elapsed_ms":"相对耗时","category":"日志模块","level":"日志级别","event_name":"事件名称","outcome":"结果","source":"音源","duration_ms":"耗时","error_code":"错误码","message":"日志消息","schema_version":"结构版本"},
    protected: {"installation_scope":"安装范围","payload_json":"日志详情"},
  },
  "client-log-batch": {
    table: "client_log_upload_batches", primaryKey: "batch_id",
    readable: {"batch_id":"上报批次 ID","user_id":"用户 ID","platform":"平台","device_id":"设备 ID","app_version":"应用版本","trigger_mode":"触发方式","policy_revision":"策略版本","received_count":"接收数量","accepted_count":"接纳数量","duplicate_count":"重复数量","rejected_count":"拒绝数量","payload_bytes":"负载字节数","status":"状态","error_summary":"错误摘要","created_at":"创建时间"},
    protected: {"installation_scope":"安装范围"},
  },
  "music-credential": {
    table: "music_source_credentials", primaryKey: "id",
    readable: {
      id: "账号 ID", source: "音源", name: "账号名称", enabled: "启用状态",
      status: "凭据状态", priority: "优先级", revision: "修订版本",
      cooldown_until: "冷却截止时间", last_used_at: "最近使用时间",
      last_checked_at: "最近检测时间", last_refresh_at: "最近刷新时间",
      request_count: "请求次数", success_count: "成功次数", failure_count: "失败次数",
      last_error: "最近错误", created_at: "创建时间", updated_at: "更新时间",
      submitted_by_user_id: "投稿用户 ID",
    },
    protected: { cookie_encrypted: "加密 Cookie", account_fingerprint: "账号指纹" },
  },
  "client-log-audit": {
    table: "client_log_audit_logs", primaryKey: "id",
    readable: {"id":"审计 ID","admin_username":"管理员","action":"操作","summary":"摘要","created_at":"创建时间"},
    protected: {"detail_json":"审计详情"},
  },
};

export const isRawEntity = (value: string): value is RawEntity => Object.hasOwn(registry, value);

export function labelFor(entity: RawEntity, name: string): string | undefined {
  const definition = registry[entity];
  if (definition.protected && Object.hasOwn(definition.protected, name)) return definition.protected[name];
  return Object.hasOwn(definition.readable, name) ? definition.readable[name] : undefined;
}

export function canRead(entity: RawEntity, name: string): boolean {
  const definition = registry[entity];
  if (definition.protected && Object.hasOwn(definition.protected, name)) return false;
  // 即使后续误登记到 readable，也禁止直接查询凭据类字段。
  return Object.hasOwn(definition.readable, name) &&
    !/^(?:code|password_hash)$|(?:token|cookie|secret|credential|api[_-]?key)/i.test(name);
}
