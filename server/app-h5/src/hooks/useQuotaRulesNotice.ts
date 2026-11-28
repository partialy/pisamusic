import { createElement, Fragment, useEffect, useState, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { fetchDynamicConfig } from "../utils/dynamicConfig";

const CONFIG_ID = "quote_explain";
const PAGE_NAME_PLACEHOLDER = "${pageName}";
const DEFAULT_NOTICE =
  "限额是为了防止短时间批量下载，短时间大量下载极易触发上游三方接口限流，需手动验证，全部请求会失败，目前不知道会不会触发封禁，所以决定设置限额，日常使用用户限额已足够，如需更高限额，请查看${pageName}。";
const TEXT_TAGS = new Set(["span", "p", "div", "strong", "b", "em", "i", "u", "s", "small", "br"]);

export type QuotaRuleFaqItem = {
  id: string;
  question: string;
  answer: string;
};

export const QUOTA_FAQ_ITEMS: QuotaRuleFaqItem[] = [
  {
    id: "deduction",
    question: "「额外次数」和常规下载次数如何扣减？",
    answer:
      "下载时优先扣减当天/本周/本月/总数的常规配额；若常规余量不足，系统会自动使用永久「额外次数」补齐差额。消耗额外次数不会计入日/周/月/总常规已用统计。",
  },
  {
    id: "dedup",
    question: "重复下载同一首歌、或者下载失败会扣次数吗？",
    answer:
      "同一首歌曲同一音质在本地已下载完成或已存在队列中会自动跳过，不发起扣减；此外网络校验未通过或入队前被取消也不会扣减次数。同一首歌曲切换不同音质下载会正常计入。",
  },
  {
    id: "refresh",
    question: "周期配额什么时候刷新？",
    answer:
      "所有周期配额均按北京时间（UTC+8）计算：每日限额于每天 00:00 刷新，每周限额于每周一 00:00 刷新，每月限额于每月 1 日 00:00 刷新。",
  },
  {
    id: "guest-login",
    question: "游客设备配额和注册账号配额互通吗？",
    answer:
      "不互通。未登录游客按当前设备独立计次；登录后按 PisaMusic 账号计次，并在手机端与 PC 桌面端之间跨端共享可用配额。",
  },
];

function renderNoticeText(text: string, linkClassName: string) {
  return text.split(PAGE_NAME_PLACEHOLDER).map((part, index) =>
    createElement(
      Fragment,
      { key: index },
      index > 0
        ? createElement(
            Link,
            { to: "/boost", className: linkClassName },
            "配额提升页面",
          )
        : null,
      part,
    ),
  );
}

function renderNoticeChildren(parent: ParentNode, linkClassName: string): ReactNode[] {
  return Array.from(parent.childNodes).flatMap<ReactNode>((node, index) => {
    if (node.nodeType === Node.TEXT_NODE) {
      return [createElement(Fragment, { key: index }, renderNoticeText(node.textContent ?? "", linkClassName))];
    }
    if (!(node instanceof HTMLElement) || !TEXT_TAGS.has(node.localName)) return [];
    if (node.localName === "br") return [createElement("br", { key: index })];

    const style = {
      color: node.style.color,
      fontSize: node.style.fontSize,
      fontWeight: node.style.fontWeight,
      fontStyle: node.style.fontStyle,
      textDecoration: node.style.textDecoration,
    };
    const children = renderNoticeChildren(node, linkClassName);
    return children.length > 0 ? [createElement(node.localName, { key: index, style }, children)] : [];
  });
}

export function useQuotaRulesNotice(linkClassName: string): ReactNode[] {
  const [notice, setNotice] = useState<ReactNode[]>(() => renderNoticeText(DEFAULT_NOTICE, linkClassName));

  useEffect(() => {
    const controller = new AbortController();
    void fetchDynamicConfig(CONFIG_ID, "html", controller.signal)
      .then((html) => {
        if (!html || controller.signal.aborted) return;
        const template = document.createElement("template");
        template.innerHTML = html;
        const content = renderNoticeChildren(template.content, linkClassName);
        if (content.length > 0) setNotice(content);
      })
      .catch(() => {
        // 配置暂时不可读时保留页面默认文案。
      });
    return () => controller.abort();
  }, [linkClassName]);

  return notice;
}
