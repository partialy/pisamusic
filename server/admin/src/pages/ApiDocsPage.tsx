import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { useSearchParams } from "react-router-dom";
import { Button, Drawer, Empty, Tag, message, theme, type InputRef } from "antd";
import {
  CopyOutlined,
  HomeOutlined,
  MenuUnfoldOutlined,
  SafetyCertificateOutlined,
} from "@ant-design/icons";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { APIDOC_FILES } from "../utils/apidocRegistry";
import {
  API_METHOD_META,
  extractMarkdownToc,
  getApiDocCatalog,
  searchApiDocs,
  slugifyHeading,
  type ApiDocEntry,
  type ApiHttpMethod,
} from "../utils/apidocParser";
import ApiDocSidebar from "../components/apidocs/ApiDocSidebar";
import ApiDocMarkdown from "../components/apidocs/ApiDocMarkdown";
import "../components/apidocs/apidocs.css";

const DEFAULT_DOC = "common/overview.md";

type ApiDocsTabState = {
  docPath: string;
  section: string;
  keyword: string;
  methodFilter: ApiHttpMethod | "ALL";
  selectedEntryId: string;
  collapsedKeys: Record<string, boolean>;
  scrollTop: number;
};

export default function ApiDocsPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { token } = theme.useToken();
  const { getTabState, setTabState } = useAdminLayout();
  const catalog = useMemo(() => getApiDocCatalog(), []);

  const initialTabStateRef = useRef<ApiDocsTabState | undefined>(getTabState<ApiDocsTabState>("apiDocs"));
  const initialTabState = initialTabStateRef.current;

  const urlDocParam = searchParams.get("doc");
  const urlSectionParam = searchParams.get("section") || "";

  const currentDocPath = useMemo(() => {
    if (urlDocParam) {
      return urlDocParam in APIDOC_FILES ? urlDocParam : "index.md";
    }
    if (initialTabState?.docPath && initialTabState.docPath in APIDOC_FILES) {
      return initialTabState.docPath;
    }
    return DEFAULT_DOC;
  }, [initialTabState?.docPath, urlDocParam]);

  const currentHash = urlDocParam ? urlSectionParam : (urlSectionParam || initialTabState?.section || "");

  const [keyword, setKeyword] = useState<string>(() => initialTabState?.keyword ?? "");
  const [methodFilter, setMethodFilter] = useState<ApiHttpMethod | "ALL">(
    () => initialTabState?.methodFilter ?? "ALL",
  );
  const [collapsedKeys, setCollapsedKeys] = useState<Record<string, boolean>>(
    () => initialTabState?.collapsedKeys ?? {},
  );
  const [selectedEntryId, setSelectedEntryId] = useState<string>(() => {
    if (initialTabState?.selectedEntryId) {
      const matched = catalog.entries.find((item) => item.id === initialTabState.selectedEntryId);
      if (matched && matched.docPath === currentDocPath) {
        return matched.id;
      }
    }
    return catalog.docPrimaryEntryMap.get(currentDocPath)?.id ?? currentDocPath;
  });
  const [mobileDrawerOpen, setMobileDrawerOpen] = useState(false);

  const searchInputRef = useRef<InputRef>(null);
  const contentScrollRef = useRef<HTMLDivElement>(null);
  const scrollTopRef = useRef<number>(initialTabState?.scrollTop ?? 0);
  const restoredInitialScrollRef = useRef(false);

  // 从侧栏重新切回且未携带 ?doc= 时，恢复上次阅读位置到 URL
  useEffect(() => {
    if (!urlDocParam && initialTabState?.docPath && initialTabState.docPath in APIDOC_FILES) {
      const nextParams = new URLSearchParams();
      nextParams.set("doc", initialTabState.docPath);
      if (initialTabState.section) {
        nextParams.set("section", initialTabState.section);
      }
      setSearchParams(nextParams, { replace: true });
    }
  }, [initialTabState, setSearchParams, urlDocParam]);

  // 当通过链接或前进/后退切换到不同文档时，同步高亮条目
  useEffect(() => {
    setSelectedEntryId((previous) => {
      const current = catalog.entries.find((item) => item.id === previous);
      if (current && current.docPath === currentDocPath) {
        return previous;
      }
      return catalog.docPrimaryEntryMap.get(currentDocPath)?.id ?? currentDocPath;
    });
  }, [catalog.docPrimaryEntryMap, catalog.entries, currentDocPath]);

  const persistTabState = useCallback(
    (overrides?: Partial<ApiDocsTabState>) => {
      setTabState<ApiDocsTabState>("apiDocs", {
        docPath: overrides?.docPath ?? currentDocPath,
        section: overrides?.section ?? currentHash,
        keyword: overrides?.keyword ?? keyword,
        methodFilter: overrides?.methodFilter ?? methodFilter,
        selectedEntryId: overrides?.selectedEntryId ?? selectedEntryId,
        collapsedKeys: overrides?.collapsedKeys ?? collapsedKeys,
        scrollTop: overrides?.scrollTop ?? scrollTopRef.current,
      });
    },
    [collapsedKeys, currentDocPath, currentHash, keyword, methodFilter, selectedEntryId, setTabState],
  );

  useEffect(() => {
    persistTabState();
  }, [persistTabState]);

  const hits = useMemo(
    () => searchApiDocs(catalog.entries, keyword, methodFilter),
    [catalog.entries, keyword, methodFilter],
  );

  const activeEntry = useMemo(() => {
    return (
      catalog.entries.find((entry) => entry.id === selectedEntryId) ??
      catalog.docPrimaryEntryMap.get(currentDocPath)
    );
  }, [catalog.entries, catalog.docPrimaryEntryMap, selectedEntryId, currentDocPath]);

  const markdownContent = APIDOC_FILES[currentDocPath] ?? "";
  const tocItems = useMemo(() => extractMarkdownToc(markdownContent), [markdownContent]);

  const scrollToSection = useCallback((sectionId: string) => {
    if (!sectionId) {
      contentScrollRef.current?.scrollTo({ top: 0, behavior: "smooth" });
      return;
    }
    const target =
      document.getElementById(sectionId) ??
      document.getElementById(slugifyHeading(sectionId));
    if (target) {
      target.scrollIntoView({ behavior: "smooth", block: "start" });
    }
  }, []);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      if (
        !restoredInitialScrollRef.current &&
        !currentHash &&
        initialTabState &&
        initialTabState.docPath === currentDocPath &&
        initialTabState.scrollTop > 0
      ) {
        restoredInitialScrollRef.current = true;
        contentScrollRef.current?.scrollTo({ top: initialTabState.scrollTop });
        return;
      }
      restoredInitialScrollRef.current = true;
      scrollToSection(currentHash);
    }, 30);
    return () => window.clearTimeout(timer);
  }, [currentDocPath, currentHash, initialTabState, scrollToSection]);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      const isInput =
        target &&
        (target.tagName === "INPUT" ||
          target.tagName === "TEXTAREA" ||
          target.isContentEditable);
      if (e.key === "/" && !isInput) {
        e.preventDefault();
        searchInputRef.current?.focus();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  const navigateDoc = useCallback(
    (docPath: string, hash?: string, entry?: ApiDocEntry) => {
      const nextEntryId = entry
        ? entry.id
        : (catalog.docPrimaryEntryMap.get(docPath)?.id ?? docPath);
      setSelectedEntryId(nextEntryId);

      let resolvedHash = hash || "";
      if (!resolvedHash && entry?.anchorHint && entry.anchorHint.startsWith("/")) {
        const docToc = extractMarkdownToc(APIDOC_FILES[docPath] ?? "");
        const hintLower = entry.anchorHint.toLowerCase();
        const hintSlug = hintLower.split("/").pop() ?? "";
        const matchedHeading =
          docToc.find((item) => item.text.toLowerCase().includes(hintLower)) ??
          (hintSlug ? docToc.find((item) => item.text.toLowerCase().includes(hintSlug)) : undefined);
        if (matchedHeading) {
          resolvedHash = matchedHeading.id;
        }
      }

      scrollTopRef.current = 0;
      const nextParams = new URLSearchParams();
      nextParams.set("doc", docPath);
      if (resolvedHash) {
        nextParams.set("section", resolvedHash);
      }
      setSearchParams(nextParams);
      setMobileDrawerOpen(false);
    },
    [catalog.docPrimaryEntryMap, setSearchParams],
  );

  const handleCopyPath = async (text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      void message.success(`已复制：${text}`);
    } catch {
      void message.error("复制失败");
    }
  };

  const methodMeta = activeEntry ? API_METHOD_META[activeEntry.method] : API_METHOD_META.DOC;
  const activeMethod = activeEntry?.method ?? "DOC";
  const drawerAccentVars = useMemo(
    () =>
      ({
        "--pisa-apidoc-accent": token.colorPrimary,
        "--pisa-apidoc-accent-bg": token.colorPrimaryBg,
        "--pisa-apidoc-accent-text": token.colorPrimaryText,
      }) as CSSProperties,
    [token.colorPrimary, token.colorPrimaryBg, token.colorPrimaryText],
  );

  const sidebarContent = (
    <ApiDocSidebar
      groups={catalog.groups}
      hits={hits}
      keyword={keyword}
      onKeywordChange={setKeyword}
      methodFilter={methodFilter}
      onMethodFilterChange={setMethodFilter}
      selectedEntryId={selectedEntryId}
      selectedDocPath={currentDocPath}
      collapsedKeys={collapsedKeys}
      onCollapsedKeysChange={setCollapsedKeys}
      onSelectEntry={(entry) => navigateDoc(entry.docPath, undefined, entry)}
      searchInputRef={searchInputRef}
    />
  );

  return (
    <div className="pisa-apidoc-shell">
      {/* Desktop Left Directory */}
      <aside className="pisa-apidoc-sider" aria-label="接口文档目录">
        {sidebarContent}
      </aside>

      {/* Mobile Directory Drawer */}
      <Drawer
        title="接口文档目录"
        placement="left"
        width="min(312px, 92vw)"
        open={mobileDrawerOpen}
        onClose={() => setMobileDrawerOpen(false)}
        styles={{ body: { padding: 0 } }}
      >
        <div className="pisa-apidoc-drawer-body" style={drawerAccentVars}>
          <ApiDocSidebar
            groups={catalog.groups}
            hits={hits}
            keyword={keyword}
            onKeywordChange={setKeyword}
            methodFilter={methodFilter}
            onMethodFilterChange={setMethodFilter}
            selectedEntryId={selectedEntryId}
            selectedDocPath={currentDocPath}
            collapsedKeys={collapsedKeys}
            onCollapsedKeysChange={setCollapsedKeys}
            onSelectEntry={(entry) => navigateDoc(entry.docPath, undefined, entry)}
          />
        </div>
      </Drawer>

      {/* Main Content Panel */}
      <section className="pisa-apidoc-main" aria-label="接口文档正文">
        {/* Top Metadata Bar */}
        <div className="pisa-apidoc-topbar">
          <div className="pisa-apidoc-topbar-left">
            <Button
              size="small"
              icon={<MenuUnfoldOutlined />}
              onClick={() => setMobileDrawerOpen(true)}
              className="lg:hidden"
            >
              目录
            </Button>

            <span className={`pisa-apidoc-badge pisa-apidoc-badge--${activeMethod}`}>
              {methodMeta.label}
            </span>

            {activeEntry?.path && activeEntry.path.startsWith("/") ? (
              <button
                type="button"
                onClick={() => void handleCopyPath(activeEntry.path)}
                title="点击复制接口路径"
                className="pisa-apidoc-path-btn"
              >
                <span className="pisa-apidoc-path-text">{activeEntry.path}</span>
                <CopyOutlined style={{ fontSize: 11, color: "var(--pisa-apidoc-tertiary)" }} />
              </button>
            ) : null}

            {activeEntry?.auth ? (
              <Tag icon={<SafetyCertificateOutlined />} style={{ marginInlineEnd: 0 }}>
                {activeEntry.auth}
              </Tag>
            ) : null}

            <span className="pisa-apidoc-filepath" title={`server/apidoc/${currentDocPath}`}>
              server/apidoc/{currentDocPath}
            </span>
          </div>

          <div className="pisa-apidoc-topbar-right">
            {currentDocPath !== "index.md" ? (
              <Button
                size="small"
                icon={<HomeOutlined />}
                onClick={() => navigateDoc("index.md")}
              >
                文档索引
              </Button>
            ) : null}
          </div>
        </div>

        {/* Content & Right TOC */}
        <div className="pisa-apidoc-body">
          <div
            ref={contentScrollRef}
            className="pisa-apidoc-content"
            onScroll={(event) => {
              scrollTopRef.current = event.currentTarget.scrollTop;
              persistTabState({ scrollTop: event.currentTarget.scrollTop });
            }}
          >
            {markdownContent ? (
              <article className="pisa-apidoc-article">
                <ApiDocMarkdown
                  content={markdownContent}
                  currentDocPath={currentDocPath}
                  onNavigateDoc={(docPath, hash) => navigateDoc(docPath, hash)}
                />
              </article>
            ) : (
              <div className="py-20">
                <Empty description="未找到对应接口文档文件" />
              </div>
            )}
          </div>

          {/* Right TOC Outline */}
          {tocItems.length > 0 ? (
            <aside className="pisa-apidoc-toc" aria-label="本页大纲">
              <div className="pisa-apidoc-toc-title">本页大纲</div>
              <nav className="pisa-apidoc-toc-nav">
                {tocItems.map((item) => {
                  const active = currentHash === item.id;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      onClick={() => navigateDoc(currentDocPath, item.id)}
                      className={`pisa-apidoc-toc-item ${
                        item.level === 3 ? "pisa-apidoc-toc-item--sub" : ""
                      } ${active ? "pisa-apidoc-toc-item--active" : ""}`}
                      title={item.text}
                    >
                      {item.text}
                    </button>
                  );
                })}
              </nav>
            </aside>
          ) : null}
        </div>
      </section>
    </div>
  );
}
