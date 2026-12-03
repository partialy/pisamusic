import { createElement, Fragment, useMemo, type ReactNode } from "react";
import { Empty, Image } from "antd";
import type { FaqBlock } from "../../types/faq";

const TAGS = new Set([
  "div", "p", "span", "br", "strong", "b", "em", "i", "u", "s", "del", "small",
  "ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre",
  "code", "hr", "table", "thead", "tbody", "tr", "td", "th", "a",
]);
const BLOCKED = new Set([
  "script", "style", "iframe", "object", "embed", "template", "svg", "math",
  "form", "textarea", "option", "noscript", "img",
]);

function secureUrl(url: string) {
  try {
    const parsed = new URL(url);
    return /^https:\/\//i.test(url)
      && parsed.protocol === "https:"
      && !parsed.username
      && !parsed.password
      && !/[\x00-\x20\x7f]/.test(url);
  } catch {
    return false;
  }
}

function renderSafeNodes(parent: ParentNode, depth = 0): ReactNode[] {
  if (depth > 32) return [];
  return Array.from(parent.childNodes).flatMap<ReactNode>((node, index) => {
    if (node.nodeType === Node.TEXT_NODE) return [node.textContent];
    if (!(node instanceof HTMLElement) || BLOCKED.has(node.localName)) return [];
    const tag = node.localName;
    const children = renderSafeNodes(node, depth + 1);
    if (!TAGS.has(tag)) return [createElement(Fragment, { key: index }, children)];
    if (tag === "br" || tag === "hr") return [createElement(tag, { key: index })];
    if (tag === "a") {
      const href = node.getAttribute("href") || "";
      return secureUrl(href)
        ? [createElement("a", { key: index, href, target: "_blank", rel: "noopener noreferrer" }, children)]
        : [createElement(Fragment, { key: index }, children)];
    }
    return [createElement(tag, { key: index }, children)];
  });
}

export function SafeFaqHtml({ html }: { html: string }) {
  const content = useMemo(() => {
    const tpl = document.createElement("template");
    tpl.innerHTML = html;
    return renderSafeNodes(tpl.content);
  }, [html]);

  return (
    <div className="pisa-text-primary break-words text-sm leading-relaxed [&_p]:mb-2 [&_ul]:list-disc [&_ol]:list-decimal [&_ul]:pl-5 [&_ol]:pl-5 [&_a]:underline [&_pre]:whitespace-pre-wrap">
      {content}
    </div>
  );
}

export function FaqContentPreview({
  type,
  answerHtml,
  blocks,
}: {
  type: "text" | "article";
  answerHtml: string;
  blocks: FaqBlock[];
}) {
  if (type === "text") {
    return answerHtml ? <SafeFaqHtml html={answerHtml} /> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无正文" />;
  }
  return blocks.length ? (
    <div className="space-y-4">
      {blocks.map((block, index) => (
        block.type === "html" ? (
          <SafeFaqHtml key={index} html={block.html} />
        ) : (
          <figure key={index} className="m-0 space-y-1">
            {block.url && secureUrl(block.url) ? (
              <Image
                src={block.url}
                alt={block.alt}
                style={{ maxWidth: "100%", maxHeight: 480, objectFit: "contain" }}
              />
            ) : (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="图片尚未上传或不可用" />
            )}
            {block.alt && <figcaption className="text-xs pisa-text-secondary">{block.alt}</figcaption>}
          </figure>
        )
      ))}
    </div>
  ) : (
    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无图文内容" />
  );
}
