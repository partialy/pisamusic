import { createElement, Fragment, useEffect, useState, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { fetchDynamicConfig } from "../utils/dynamicConfig";

const CONFIG_ID = "quote_explain";
const PAGE_NAME_PLACEHOLDER = "${pageName}";
const DEFAULT_NOTICE =
  "限额是为了防止短时间批量下载，短时间大量下载极易触发上游三方接口限流，需手动验证，全部请求会失败，目前不知道会不会触发封禁，所以决定设置限额，日常使用用户限额已足够，如需更高限额，请查看${pageName}。";
const TEXT_TAGS = new Set(["span", "p", "div", "strong", "b", "em", "i", "u", "s", "small", "br"]);

function renderNoticeText(text: string) {
  return text.split(PAGE_NAME_PLACEHOLDER).map((part, index) => (
    <Fragment key={index}>
      {index > 0 && (
        <Link to="/boost" className="font-bold text-accent-soft-foreground underline underline-offset-2">
          配额提升页面
        </Link>
      )}
      {part}
    </Fragment>
  ));
}

function renderNoticeChildren(parent: ParentNode): ReactNode[] {
  return Array.from(parent.childNodes).flatMap((node, index) => {
    if (node.nodeType === Node.TEXT_NODE) {
      return [<Fragment key={index}>{renderNoticeText(node.textContent ?? "")}</Fragment>];
    }
    if (!(node instanceof HTMLElement) || !TEXT_TAGS.has(node.localName)) return [];
    if (node.localName === "br") return [<br key={index} />];

    const style = {
      color: node.style.color,
      fontSize: node.style.fontSize,
      fontWeight: node.style.fontWeight,
      fontStyle: node.style.fontStyle,
      textDecoration: node.style.textDecoration,
    };
    const children = renderNoticeChildren(node);
    return children.length > 0 ? [createElement(node.localName, { key: index, style }, children)] : [];
  });
}

export default function QuotaRulesNotice() {
  const [notice, setNotice] = useState<ReactNode[]>(() => renderNoticeText(DEFAULT_NOTICE));

  useEffect(() => {
    const controller = new AbortController();
    void fetchDynamicConfig(CONFIG_ID, "html", controller.signal)
      .then((html) => {
        if (!html || controller.signal.aborted) return;
        // 用惰性模板解析片段，再按允许的文字标签和 CSS 属性生成 React 节点。
        const template = document.createElement("template");
        template.innerHTML = html;
        const content = renderNoticeChildren(template.content);
        if (content.length > 0) setNotice(content);
      })
      .catch(() => {
        // 配置暂时不可读时保留页面默认文案。
      });
    return () => controller.abort();
  }, []);

  return (
    <div className="m-0 rounded-2xl bg-accent-soft px-3.5 py-3 text-[13px] leading-relaxed text-foreground">
      {notice}
    </div>
  );
}
