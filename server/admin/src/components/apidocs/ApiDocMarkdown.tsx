import { Children, isValidElement, useState, type ReactNode } from "react";
import Markdown, { type Components } from "react-markdown";
import remarkGfm from "remark-gfm";
import { Button, message } from "antd";
import {
  BulbOutlined,
  CheckOutlined,
  CopyOutlined,
  ExclamationCircleOutlined,
  InfoCircleOutlined,
  WarningOutlined,
} from "@ant-design/icons";
import { resolveDocLink, slugifyHeading } from "../../utils/apidocParser";
import "./apidocs.css";

type ApiDocMarkdownProps = {
  content: string;
  currentDocPath: string;
  onNavigateDoc: (docPath: string, hash?: string) => void;
};

type AlertType = "NOTE" | "TIP" | "IMPORTANT" | "WARNING" | "CAUTION";

const ALERT_META: Record<AlertType, { label: string; icon: ReactNode }> = {
  NOTE: { label: "说明", icon: <InfoCircleOutlined /> },
  TIP: { label: "提示", icon: <BulbOutlined /> },
  IMPORTANT: { label: "重要", icon: <ExclamationCircleOutlined /> },
  WARNING: { label: "注意", icon: <WarningOutlined /> },
  CAUTION: { label: "警告", icon: <WarningOutlined /> },
};

function extractPlainText(node: ReactNode): string {
  if (typeof node === "string" || typeof node === "number") {
    return String(node);
  }
  if (Array.isArray(node)) {
    return node.map(extractPlainText).join("");
  }
  if (isValidElement(node)) {
    const props = node.props as { children?: ReactNode };
    return extractPlainText(props.children);
  }
  return "";
}

function CodeBlockCard({ language, codeText }: { language: string; codeText: string }) {
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(codeText);
      setCopied(true);
      void message.success("代码已复制");
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      void message.error("复制失败，请手动复制");
    }
  };

  return (
    <div className="pisa-apidoc-codeblock">
      <div className="pisa-apidoc-codeblock-head">
        <span className="pisa-apidoc-codeblock-lang">{language || "text"}</span>
        <Button
          type="text"
          size="small"
          icon={copied ? <CheckOutlined style={{ color: "#52c41a" }} /> : <CopyOutlined />}
          onClick={handleCopy}
          style={{ color: "#c9d1d9", fontSize: 12, height: 22 }}
        >
          {copied ? "已复制" : "复制"}
        </Button>
      </div>
      <pre className="pisa-apidoc-codeblock-pre">
        <code>{codeText}</code>
      </pre>
    </div>
  );
}

export default function ApiDocMarkdown({
  content,
  currentDocPath,
  onNavigateDoc,
}: ApiDocMarkdownProps) {
  const usedIds = new Map<string, number>();

  const allocateHeadingId = (children: ReactNode, countDuplicate: boolean): string | undefined => {
    const text = extractPlainText(children).trim();
    const baseId = slugifyHeading(text);
    if (!baseId) return undefined;
    if (!countDuplicate) return baseId;
    const count = usedIds.get(baseId) ?? 0;
    usedIds.set(baseId, count + 1);
    return count === 0 ? baseId : `${baseId}-${count}`;
  };

  const components: Components = {
    h1({ children }) {
      const id = allocateHeadingId(children, false);
      return <h1 id={id}>{children}</h1>;
    },
    h2({ children }) {
      const id = allocateHeadingId(children, true);
      return (
        <h2 id={id}>
          <span>{children}</span>
          {id ? (
            <a
              href={`#${id}`}
              onClick={(e) => {
                e.preventDefault();
                onNavigateDoc(currentDocPath, id);
              }}
              className="pisa-apidoc-md-anchor"
              aria-label="定位到此小节"
            >
              #
            </a>
          ) : null}
        </h2>
      );
    },
    h3({ children }) {
      const id = allocateHeadingId(children, true);
      return (
        <h3 id={id}>
          <span>{children}</span>
          {id ? (
            <a
              href={`#${id}`}
              onClick={(e) => {
                e.preventDefault();
                onNavigateDoc(currentDocPath, id);
              }}
              className="pisa-apidoc-md-anchor"
              aria-label="定位到此小节"
            >
              #
            </a>
          ) : null}
        </h3>
      );
    },
    h4({ children }) {
      const id = allocateHeadingId(children, false);
      return <h4 id={id}>{children}</h4>;
    },
    blockquote({ children }) {
      const text = extractPlainText(children).trim();
      const alertMatch = /^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*/i.exec(text);
      if (alertMatch) {
        const alertType = alertMatch[1].toUpperCase() as AlertType;
        const meta = ALERT_META[alertType];
        const strippedChildren = Children.map(children, (child, idx) => {
          if (idx === 0 && isValidElement(child)) {
            const childProps = child.props as { children?: ReactNode };
            const innerArray = Children.toArray(childProps.children);
            if (typeof innerArray[0] === "string") {
              innerArray[0] = innerArray[0].replace(/^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*/i, "");
              return <p style={{ margin: 0 }}>{innerArray}</p>;
            }
          }
          return child;
        });

        return (
          <div className={`pisa-apidoc-alert pisa-apidoc-alert--${alertType}`}>
            <div className="pisa-apidoc-alert-title">
              {meta.icon}
              <span>{meta.label}</span>
            </div>
            <div>{strippedChildren}</div>
          </div>
        );
      }

      return <blockquote className="pisa-apidoc-quote">{children}</blockquote>;
    },
    table({ children }) {
      return (
        <div className="pisa-apidoc-table-wrap">
          <table className="pisa-apidoc-table">{children}</table>
        </div>
      );
    },
    pre({ children }) {
      const childArray = Children.toArray(children);
      const codeChild = childArray[0];
      if (isValidElement(codeChild)) {
        const props = codeChild.props as { className?: string; children?: ReactNode };
        const match = /language-([^\s]+)/.exec(props.className ?? "");
        const language = match ? match[1] : "";
        const codeText = extractPlainText(props.children).replace(/\n$/, "");
        return <CodeBlockCard language={language} codeText={codeText} />;
      }
      return (
        <div className="pisa-apidoc-codeblock">
          <pre className="pisa-apidoc-codeblock-pre">{children}</pre>
        </div>
      );
    },
    code({ className, children }) {
      const hasLang = Boolean(className && /language-/.test(className));
      if (hasLang) {
        return <code className={className}>{children}</code>;
      }
      return <code className="pisa-apidoc-inline-code">{children}</code>;
    },
    a({ href = "", children }) {
      const internalTarget = resolveDocLink(currentDocPath, href);
      if (internalTarget) {
        return (
          <a
            href={`#/api-docs?doc=${encodeURIComponent(internalTarget.docPath)}`}
            onClick={(e) => {
              e.preventDefault();
              onNavigateDoc(internalTarget.docPath, internalTarget.hash);
            }}
          >
            {children}
          </a>
        );
      }
      return (
        <a href={href} target="_blank" rel="noopener noreferrer">
          {children}
        </a>
      );
    },
  };

  return (
    <div className="pisa-apidoc-md">
      <Markdown remarkPlugins={[remarkGfm]} components={components}>
        {content}
      </Markdown>
    </div>
  );
}
