import { createElement, Fragment, useMemo, type ReactNode } from "react";

// 仅渲染规则富文本，不允许后台 HTML 执行脚本或事件处理器。
const TAGS = new Set(["div", "p", "span", "br", "strong", "b", "em", "i", "u", "s", "del", "small", "ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre", "code", "hr", "table", "thead", "tbody", "tr", "td", "th", "a"]);
const BLOCKED = new Set(["script", "style", "iframe", "object", "embed", "template", "svg", "math"]);

function renderNodes(parent: ParentNode): ReactNode[] {
  return Array.from(parent.childNodes).flatMap<ReactNode>((node, index) => {
    if (node.nodeType === Node.TEXT_NODE) return [node.textContent];
    if (!(node instanceof HTMLElement) || BLOCKED.has(node.localName)) return [];
    const tag = node.localName;
    const children = renderNodes(node);
    if (!TAGS.has(tag)) return [createElement(Fragment, { key: index }, children)];
    if (tag === "br" || tag === "hr") return [createElement(tag, { key: index })];
    if (tag === "a") {
      const href = node.getAttribute("href") ?? "";
      if (!/^https?:\/\//i.test(href)) return [createElement(Fragment, { key: index }, children)];
      return [createElement("a", { key: index, href, target: "_blank", rel: "noopener noreferrer", className: "underline" }, children)];
    }
    return [createElement(tag, { key: index }, children)];
  });
}

export function useRedeemRuleNodes(html: string) {
  return useMemo(() => {
    const template = document.createElement("template");
    template.innerHTML = html;
    return renderNodes(template.content);
  }, [html]);
}
