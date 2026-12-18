import {
  DEVICE_EXPORT_SECTIONS,
  readDeviceExportDataset,
  type DeviceExportSection,
  type ExportDeviceBase,
} from "../db/adminDeviceExportStore";

export class DeviceExportValidationError extends Error {}
export class DeviceExportNotFoundError extends Error {}

export type DeviceExportFormat = "json" | "csv" | "markdown";

const SECTION_LABELS: Record<DeviceExportSection, string> = {
  overview: "基本信息",
  accounts: "关联账号",
  instances: "安装实例",
  legacyBatches: "历史批次",
  auditLogs: "审计日志",
};

const EVENT_LABELS: Record<string, string> = {
  register: "注册成功",
  login: "登录成功",
  login_failed: "登录失败",
  registration_denied: "注册被拒绝",
  device_first_report: "设备首次审计",
  installation_observed: "观察到其他安装实例",
  device_report_changed: "设备上报变化",
};

const METHOD_LABELS: Record<string, string> = {
  password: "密码",
  email: "邮箱验证码",
  phone: "手机验证码",
  code: "验证码",
  register: "注册验证码预检",
  login: "快捷登录预检",
};

function formatBeijingTime(ts: number | null | undefined): string {
  if (!ts || !Number.isFinite(ts) || ts <= 0) return "-";
  const d = new Date(ts + 8 * 3600 * 1000);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}:${pad(d.getUTCSeconds())}`;
}

function beijingDay(now = Date.now()): string {
  const d = new Date(now + 8 * 3600 * 1000);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}`;
}

function sanitizeFileSegment(raw: string): string {
  return raw.replace(/[\\/:*?"<>|\s]+/g, "-").replace(/-+/g, "-").replace(/^-|-$/g, "").slice(0, 40) || "device";
}

function csvCell(value: unknown): string {
  let str = value == null ? "" : String(value);
  if (/^[=+\-@\t\r]/.test(str) && !/^-\d+(?:\.\d+)?$/.test(str)) {
    str = `'${str}`;
  }
  if (/[",\r\n]/.test(str)) return `"${str.replace(/"/g, '""')}"`;
  return str;
}

function mdCell(value: unknown): string {
  const str = value == null || value === "" ? "-" : String(value);
  return str.replace(/\|/g, "\\|").replace(/\r?\n/g, " ");
}

function lockLabel(locked: boolean, lockEndTime: number | null): string {
  if (!locked) return "正常";
  if (lockEndTime === null) return "永久封禁";
  return `临时封禁至 ${formatBeijingTime(lockEndTime)}`;
}

function displayContact(email: string, phone: string | null): string {
  if (email.endsWith("@phone.invalid")) return phone || "-";
  return email || phone || "-";
}

function parseFormat(raw: unknown): DeviceExportFormat {
  const text = String(raw ?? "json").trim().toLowerCase();
  if (text === "json" || text === "csv" || text === "markdown") return text;
  if (text === "md") return "markdown";
  throw new DeviceExportValidationError("导出格式仅支持 json、csv 或 markdown");
}

function parseSections(raw: unknown): DeviceExportSection[] {
  if (raw === undefined || raw === null || String(raw).trim() === "") {
    return [...DEVICE_EXPORT_SECTIONS];
  }
  const items = String(raw)
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  if (items.length === 0) {
    throw new DeviceExportValidationError("请至少选择一项导出内容");
  }
  const validSet = new Set<string>(DEVICE_EXPORT_SECTIONS);
  const result: DeviceExportSection[] = [];
  for (const item of items) {
    if (!validSet.has(item)) {
      throw new DeviceExportValidationError(`不支持的导出模块: ${item}`);
    }
    if (!result.includes(item as DeviceExportSection)) {
      result.push(item as DeviceExportSection);
    }
  }
  return result;
}

function overviewEntries(d: ExportDeviceBase): Array<[string, string]> {
  const base: Array<[string, string]> = [
    ["设备ID", d.id],
    ["平台类型", d.kind === "android" ? "Android" : "电脑端"],
    ["设备指纹", d.fingerprint],
    ["设备名称", d.deviceName || "-"],
  ];
  if (d.kind === "android") {
    base.push(
      ["Android ID", String(d.extraInfo.androidId ?? "-")],
      ["品牌", d.brand || "-"],
      ["型号", d.model || "-"],
      ["系统版本", `Android ${d.osVersion} (SDK ${d.sdkVersion})`],
      ["客户端版本", `v${d.appVersion} (${d.appVersionCode})`],
      ["国家/时区/语言", `${d.lastCountryCode ?? "-"} / ${d.lastTimezone ?? "-"} / ${d.lastLocale ?? "-"}`],
    );
  } else {
    base.push(
      ["客户端ID", String(d.extraInfo.clientId ?? "-")],
      ["主机名", d.hostname || "-"],
      ["系统与架构", `${d.osName} ${d.osVersion} (${d.platform} ${d.arch})`],
      ["客户端版本", `v${d.appVersion}`],
    );
  }
  base.push(
    ["封禁状态", lockLabel(d.locked, d.lockEndTime)],
    ["首次上报时间", formatBeijingTime(d.firstSeenAt)],
    ["最近活跃时间", formatBeijingTime(d.lastActiveAt)],
    ["首次上报IP", d.firstSeenIp ?? "-"],
    ["最近上报IP", d.lastSeenIp ?? "-"],
    ["扩展信息", JSON.stringify(d.extraInfo)],
  );
  return base;
}

function buildCsv(
  sections: DeviceExportSection[],
  data: NonNullable<Awaited<ReturnType<typeof readDeviceExportDataset>>>,
): string {
  const lines: string[] = [];
  const pushTable = (title: string, headers: string[], rows: unknown[][]) => {
    if (lines.length > 0) lines.push("");
    lines.push(csvCell(`# ${title}`));
    lines.push(headers.map(csvCell).join(","));
    for (const row of rows) lines.push(row.map(csvCell).join(","));
  };

  if (sections.includes("overview")) {
    pushTable("基本信息", ["字段", "值"], overviewEntries(data.device));
  }
  if (sections.includes("accounts") && data.accounts) {
    pushTable(
      `关联账号 (当前 ${data.accounts.total} / 历史关联 ${data.accounts.historicalAccountCount} / 历史注册 ${data.accounts.registrationCount})`,
      ["用户ID", "用户名", "联系方式", "来源", "首次关联", "最近关联", "最近登录", "首次IP", "最近IP"],
      data.accounts.list.map((a) => [
        a.userId, a.username, displayContact(a.email, a.phone), a.registeredHere ? "本机注册" : "历史登录",
        formatBeijingTime(a.firstSeenAt), formatBeijingTime(a.lastSeenAt), formatBeijingTime(a.lastLoginAt),
        a.firstIp, a.lastIp,
      ]),
    );
    if (data.accounts.registrationHistory.length > 0) {
      pushTable(
        "设备注册历史",
        ["记录ID", "用户ID", "设备ID", "注册IP", "注册时间"],
        data.accounts.registrationHistory.map((h) => [h.id, h.userId, h.deviceId, h.clientIp, formatBeijingTime(h.createdAt)]),
      );
    }
  }
  if (sections.includes("instances") && data.instances) {
    pushTable(
      `安装实例 (共 ${data.instances.total} 个，冲突审核模式: ${data.instances.requiresReview ? "是" : "否"})`,
      ["实例密钥ID", "安装UUID", "配额组", "核实状态", "令牌版本", "关联账号ID", "首次验签", "最近验签", "最近IP"],
      data.instances.list.map((i) => [
        i.id, i.installationId, i.groupId === "legacy" ? "原共享组" : i.groupId,
        i.reviewed ? "已核实" : "待核实", i.tokenVersion, i.userIds.join(";") || "-",
        formatBeijingTime(i.firstSeenAt), formatBeijingTime(i.lastSeenAt), i.lastIp,
      ]),
    );
    if (data.instances.operations.length > 0) {
      pushTable(
        "实例拆分与合并记录",
        ["时间", "实例ID", "原归属组", "新归属组", "管理员", "核实原因"],
        data.instances.operations.map((o) => [
          formatBeijingTime(o.createdAt), o.instanceId,
          o.fromGroup === "legacy" ? "原共享组" : o.fromGroup,
          o.toGroup === "legacy" ? "原共享组" : o.toGroup,
          o.actor, o.reason,
        ]),
      );
    }
  }
  if (sections.includes("legacyBatches") && data.legacyBatches) {
    pushTable(
      `历史下载批次 (共 ${data.legacyBatches.total} 条)`,
      ["批次ID", "时间", "账号ID", "IP", "总次数", "常规扣次", "额外扣次", "人工归属实例"],
      data.legacyBatches.list.map((b) => [
        b.id, formatBeijingTime(b.createdAt), b.userId ?? "游客", b.clientIp || "-",
        b.itemCount, b.regularCount, b.extraCount, b.instanceId ?? "原共享组",
      ]),
    );
    if (data.legacyBatches.operations.length > 0) {
      pushTable(
        "历史批次归属操作记录",
        ["时间", "批次ID", "原归属", "新归属", "管理员", "核实原因"],
        data.legacyBatches.operations.map((o) => [
          formatBeijingTime(o.createdAt), o.batchId,
          o.fromInstance ?? "原共享组", o.toInstance ?? "原共享组", o.actor, o.reason,
        ]),
      );
    }
  }
  if (sections.includes("auditLogs") && data.auditLogs) {
    pushTable(
      `审计日志 (共 ${data.auditLogs.total} 条)`,
      ["时间", "事件", "错误码", "变更明细", "认证方式", "用户ID", "设备ID", "安装实例ID", "IP", "快照"],
      data.auditLogs.list.map((l) => [
        formatBeijingTime(l.createdAt), EVENT_LABELS[l.eventType] ?? l.eventType, l.errorCode ?? "-",
        String(l.snapshot.changedSummary ?? "-"),
        l.authMethod ? (METHOD_LABELS[l.authMethod] ?? l.authMethod) : "-",
        l.userId ?? "-", l.deviceId, l.installationId ?? "-", l.clientIp, JSON.stringify(l.snapshot),
      ]),
    );
  }
  return `\ufeff${lines.join("\r\n")}`;
}

function buildMarkdown(
  sections: DeviceExportSection[],
  data: NonNullable<Awaited<ReturnType<typeof readDeviceExportDataset>>>,
): string {
  const parts: string[] = [];
  const d = data.device;
  const titleName = d.kind === "android" ? `${d.brand} ${d.model}`.trim() : d.deviceName || d.hostname;
  parts.push(`# 设备档案导出报告：${titleName || d.id}`);
  parts.push(`- 导出时间：${formatBeijingTime(Date.now())} (Asia/Shanghai)\n- 设备 ID：\`${d.id}\`\n- 包含模块：${sections.map((s) => SECTION_LABELS[s]).join("、")}`);

  const mdTable = (headers: string[], rows: unknown[][]) => {
    const head = `| ${headers.map(mdCell).join(" | ")} |`;
    const sep = `| ${headers.map(() => "---").join(" | ")} |`;
    const body = rows.map((r) => `| ${r.map(mdCell).join(" | ")} |`);
    return [head, sep, ...body].join("\n");
  };

  if (sections.includes("overview")) {
    parts.push("## 1. 基本信息\n\n" + mdTable(["字段", "内容"], overviewEntries(d)));
  }
  if (sections.includes("accounts") && data.accounts) {
    parts.push(
      `## 关联账号\n\n- 当前关联：${data.accounts.total} 个，历史关联：${data.accounts.historicalAccountCount} 个，历史注册：${data.accounts.registrationCount} 个\n\n` +
        (data.accounts.list.length
          ? mdTable(
              ["用户ID", "用户名", "联系方式", "来源", "最近关联", "最近IP"],
              data.accounts.list.map((a) => [a.userId, a.username, displayContact(a.email, a.phone), a.registeredHere ? "本机注册" : "历史登录", formatBeijingTime(a.lastSeenAt), a.lastIp]),
            )
          : "_暂无关联账号_"),
    );
  }
  if (sections.includes("instances") && data.instances) {
    parts.push(
      `## 安装实例\n\n- 实例总数：${data.instances.total} 个，冲突审核模式：${data.instances.requiresReview ? "已开启" : "未开启"}\n\n` +
        (data.instances.list.length
          ? mdTable(
              ["安装UUID", "密钥ID", "配额组", "核实状态", "关联账号", "最近验签", "最近IP"],
              data.instances.list.map((i) => [i.installationId, i.id, i.groupId === "legacy" ? "原共享组" : i.groupId, i.reviewed ? "已核实" : "待核实", i.userIds.join(", ") || "-", formatBeijingTime(i.lastSeenAt), i.lastIp]),
            )
          : "_暂无验签实例_"),
    );
  }
  if (sections.includes("legacyBatches") && data.legacyBatches) {
    parts.push(
      `## 历史批次\n\n- 无验签归属批次总数：${data.legacyBatches.total} 条\n\n` +
        (data.legacyBatches.list.length
          ? mdTable(
              ["批次ID", "时间", "账号", "IP", "总/常规/额外", "人工归属"],
              data.legacyBatches.list.map((b) => [b.id, formatBeijingTime(b.createdAt), b.userId ?? "游客", b.clientIp || "-", `${b.itemCount}/${b.regularCount}/${b.extraCount}`, b.instanceId ?? "原共享组"]),
            )
          : "_暂无历史批次_"),
    );
  }
  if (sections.includes("auditLogs") && data.auditLogs) {
    parts.push(
      `## 审计日志\n\n- 日志总数：${data.auditLogs.total} 条\n\n` +
        (data.auditLogs.list.length
          ? mdTable(
              ["时间", "事件", "错误码", "变更明细", "方式", "用户ID", "实例ID", "IP"],
              data.auditLogs.list.map((l) => [formatBeijingTime(l.createdAt), EVENT_LABELS[l.eventType] ?? l.eventType, l.errorCode ?? "-", String(l.snapshot.changedSummary ?? "-"), l.authMethod ? (METHOD_LABELS[l.authMethod] ?? l.authMethod) : "-", l.userId ?? "-", l.installationId ?? "-", l.clientIp]),
            )
          : "_暂无审计日志_"),
    );
  }
  return parts.join("\n\n");
}

export async function exportAdminDeviceArchive(params: {
  kind: "android" | "desktop";
  deviceId: string;
  rawFormat: unknown;
  rawSections: unknown;
}): Promise<{ format: DeviceExportFormat; fileName: string; mimeType: string; content: string }> {
  const format = parseFormat(params.rawFormat);
  const sections = parseSections(params.rawSections);
  const dataset = await readDeviceExportDataset(params.kind, params.deviceId, new Set(sections));
  if (!dataset) {
    throw new DeviceExportNotFoundError("设备不存在");
  }

  const label = dataset.device.kind === "android"
    ? `${dataset.device.brand}-${dataset.device.model}`
    : dataset.device.deviceName || dataset.device.hostname;
  const fileBase = `设备档案-${params.kind}-${sanitizeFileSegment(label)}-${params.deviceId.slice(0, 8)}-${beijingDay()}`;

  if (format === "json") {
    const payload: Record<string, unknown> = {
      exportedAt: new Date().toISOString(),
      exportedAtBeijing: formatBeijingTime(Date.now()),
      sections,
    };
    if (sections.includes("overview")) payload.overview = dataset.device;
    if (sections.includes("accounts")) payload.accounts = dataset.accounts;
    if (sections.includes("instances")) payload.instances = dataset.instances;
    if (sections.includes("legacyBatches")) payload.legacyBatches = dataset.legacyBatches;
    if (sections.includes("auditLogs")) payload.auditLogs = dataset.auditLogs;
    return {
      format,
      fileName: `${fileBase}.json`,
      mimeType: "application/json;charset=utf-8",
      content: JSON.stringify(payload, null, 2),
    };
  }

  if (format === "csv") {
    return {
      format,
      fileName: `${fileBase}.csv`,
      mimeType: "text/csv;charset=utf-8",
      content: buildCsv(sections, dataset),
    };
  }

  return {
    format,
    fileName: `${fileBase}.md`,
    mimeType: "text/markdown;charset=utf-8",
    content: buildMarkdown(sections, dataset),
  };
}
