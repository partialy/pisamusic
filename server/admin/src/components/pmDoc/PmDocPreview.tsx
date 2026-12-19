import { Fragment, useContext, useState, type ReactNode } from "react";
import { Button, Segmented, Space, Tooltip, Typography } from "antd";
import { CopyOutlined } from "@ant-design/icons";
import {
  describeAction,
  parseAction,
  selectAction,
  supportsPlatform,
  type ActionBinding,
  type Platform,
} from "../../shared/pmAction/protocol";
import type { PmDoc, PmDocBlock, PmDocInline } from "../../shared/pmDoc/protocol";
import { ActionTemplateContext, sampleUri, type ActionTemplateVariable } from "../pmAction/actionTemplate";
import "./pmDocEditor.css";

const LINK_OPS = new Set(["open_url", "open_page", "open_setting", "open_faq", "join_room", "open_share"]);

function resolvePlatformAction(
  binding: ActionBinding,
  platform: Platform,
  vars: ActionTemplateVariable[] = [],
) {
  try {
    const uri = sampleUri(selectAction(binding, platform), vars);
    const parsed = parseAction(uri);
    if (!supportsPlatform(parsed, platform)) return null;
    return {
      operation: parsed.operation,
      description: describeAction(parsed),
      isCopy: parsed.operation === "copy_text",
      underline: LINK_OPS.has(parsed.operation),
    };
  } catch {
    return null;
  }
}

function renderMultiline(text: string) {
  const parts = text.split("\n");
  return parts.map((part, idx) => (
    <Fragment key={idx}>
      {idx > 0 && <br />}
      {part}
    </Fragment>
  ));
}

function InlineRun({
  inlines,
  platform,
  vars,
}: {
  inlines: PmDocInline[];
  platform: Platform;
  vars: ActionTemplateVariable[];
}) {
  return (
    <>
      {inlines.map((inline, idx) => {
        const toneClass = inline.tone ? `pmdoc-tone-${inline.tone}` : "";
        if (inline.type === "text") {
          const classes = [toneClass, inline.bold ? "font-semibold" : "", inline.italic ? "italic" : ""]
            .filter(Boolean)
            .join(" ");
          return (
            <span key={idx} className={classes || undefined}>
              {renderMultiline(inline.text)}
            </span>
          );
        }

        if (inline.target.kind === "external") {
          return (
            <Tooltip key={idx} title={`外部链接：${inline.target.url}`}>
              <span
                className={`${toneClass || "pmdoc-tone-brand"} font-semibold underline underline-offset-2 cursor-pointer`}
              >
                {inline.text}
              </span>
            </Tooltip>
          );
        }

        const resolved = resolvePlatformAction(inline.target.binding, platform, vars);
        if (!resolved) {
          return (
            <Tooltip key={idx} title={`当前平台（${platform === "android" ? "手机端" : "桌面端"}）不支持该动作，降级为纯文本`}>
              <span className={`${toneClass || "pmdoc-tone-brand"} ${inline.bold ? "font-semibold" : ""}`}>
                {inline.text}
              </span>
            </Tooltip>
          );
        }

        return (
          <Tooltip key={idx} title={resolved.description}>
            <span
              className={[
                toneClass || "pmdoc-tone-brand",
                "font-semibold cursor-pointer",
                resolved.underline ? "underline underline-offset-2" : "",
              ]
                .filter(Boolean)
                .join(" ")}
            >
              {inline.text}
              {resolved.isCopy && <CopyOutlined className="ml-1 text-[11px]" />}
            </span>
          </Tooltip>
        );
      })}
    </>
  );
}

function BlockItem({
  block,
  platform,
  vars,
}: {
  block: PmDocBlock;
  platform: Platform;
  vars: ActionTemplateVariable[];
}) {
  if (block.type === "paragraph") {
    return (
      <p className="m-0 text-sm leading-relaxed break-words">
        <InlineRun inlines={block.inlines} platform={platform} vars={vars} />
      </p>
    );
  }
  if (block.type === "heading") {
    return block.level === 2 ? (
      <h3 className="m-0 text-base font-bold leading-snug">{block.text}</h3>
    ) : (
      <h4 className="m-0 text-[15px] font-bold leading-snug">{block.text}</h4>
    );
  }
  if (block.type === "list") {
    const ListTag = block.ordered ? "ol" : "ul";
    return (
      <ListTag className={`m-0 pl-5 space-y-1 text-sm leading-relaxed ${block.ordered ? "list-decimal" : "list-disc"}`}>
        {block.items.map((item, idx) => (
          <li key={idx}>
            <InlineRun inlines={item} platform={platform} vars={vars} />
          </li>
        ))}
      </ListTag>
    );
  }
  if (block.type === "image") {
    return (
      <div className="space-y-1">
        {block.url ? (
          <img
            src={block.url}
            alt={block.alt || "图片"}
            className="block w-full rounded-xl border border-[var(--pisa-page-line)] object-cover max-h-[260px]"
          />
        ) : (
          <div className="flex h-28 items-center justify-center rounded-xl border border-dashed border-[var(--pisa-page-line)] text-xs pisa-text-secondary">
            图片占位（{block.alt || block.fileId}）
          </div>
        )}
        {block.alt && <div className="text-center text-xs pisa-text-secondary">{block.alt}</div>}
      </div>
    );
  }
  if (block.type === "callout") {
    const act = block.action ? resolvePlatformAction(block.action.binding, platform, vars) : null;
    return (
      <div className="pmdoc-card rounded-xl px-3.5 py-3 text-sm leading-relaxed space-y-2" data-tone={block.tone}>
        <div className="whitespace-pre-wrap break-words">{block.text}</div>
        {block.action && (
          <Tooltip title={act ? act.description : "当前平台不支持此动作"}>
            <span className="inline-flex items-center gap-1 text-xs font-semibold pmdoc-tone-brand cursor-pointer">
              {block.action.label} ›
            </span>
          </Tooltip>
        )}
      </div>
    );
  }
  if (block.type === "kv_card") {
    return (
      <div className="pmdoc-card rounded-xl px-3.5 py-2.5 text-xs space-y-1.5" data-tone={block.tone}>
        {block.items.map((item, idx) => (
          <div
            key={idx}
            className={`flex items-center justify-between gap-3 ${idx > 0 ? "border-t border-dashed border-[var(--pisa-page-line)] pt-1.5" : ""}`}
          >
            <span className="pisa-text-secondary">{item.label}</span>
            <span className={`font-semibold tabular-nums ${item.accent ? `pmdoc-tone-${block.tone}` : ""}`}>
              {item.value}
            </span>
          </div>
        ))}
      </div>
    );
  }
  if (block.type === "action_bar") {
    return (
      <div className="flex flex-col gap-2 pt-1">
        {block.actions.map((act, idx) => {
          const resolved = resolvePlatformAction(act.binding, platform, vars);
          return (
            <Tooltip key={idx} title={resolved ? resolved.description : "当前平台不支持此动作"}>
              <Button type="primary" block disabled={!resolved}>
                {act.label}
              </Button>
            </Tooltip>
          );
        })}
      </div>
    );
  }
  if (block.type === "divider") {
    return <hr className="my-1 border-0 border-t border-[var(--pisa-page-line)]" />;
  }
  return null;
}

export function PmDocPreview({
  doc,
  title,
  subtitle,
  platform: controlledPlatform,
  onPlatformChange,
  showPlatformToggle = true,
  footer,
}: {
  doc: PmDoc;
  title?: string;
  subtitle?: string;
  platform?: Platform;
  onPlatformChange?: (platform: Platform) => void;
  showPlatformToggle?: boolean;
  footer?: ReactNode;
}) {
  const vars = useContext(ActionTemplateContext);
  const [innerPlatform, setInnerPlatform] = useState<Platform>("android");
  const platform = controlledPlatform ?? innerPlatform;
  const setPlatform = (next: Platform) => {
    setInnerPlatform(next);
    onPlatformChange?.(next);
  };

  return (
    <div className="pmdoc-editor-surface rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] overflow-hidden">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--pisa-page-line)] px-3.5 py-2">
        <Typography.Text strong className="text-xs">
          客户端预览（{platform === "android" ? "Pisa Music手机端" : "Pisa Music桌面端"}）
        </Typography.Text>
        {showPlatformToggle && (
          <Segmented
            size="small"
            value={platform}
            options={[
              { label: "手机端", value: "android" },
              { label: "桌面端", value: "desktop" },
            ]}
            onChange={(val) => setPlatform(val as Platform)}
          />
        )}
      </div>
      <div className="p-4 space-y-3">
        {(title || subtitle) && (
          <div className="space-y-1 border-b border-[var(--pisa-page-line)] pb-2.5">
            {title && <div className="text-base font-bold break-words">{title}</div>}
            {subtitle && <div className="text-xs pisa-text-secondary">{subtitle}</div>}
          </div>
        )}
        {doc.blocks.length ? (
          <div className="space-y-2.5">
            {doc.blocks.map((block, idx) => (
              <BlockItem key={idx} block={block} platform={platform} vars={vars} />
            ))}
          </div>
        ) : (
          <Typography.Text type="secondary" className="text-xs">
            暂无正文内容
          </Typography.Text>
        )}
        {footer && (
          <div className="border-t border-[var(--pisa-page-line)] pt-3">
            <Space className="w-full justify-end" wrap>
              {footer}
            </Space>
          </div>
        )}
      </div>
    </div>
  );
}
