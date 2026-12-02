import { useMemo, useState, type RefObject } from "react";
import { Empty, Input, type InputRef } from "antd";
import {
  CaretDownOutlined,
  CaretRightOutlined,
  FileTextOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import {
  API_METHOD_META,
  type ApiDocEntry,
  type ApiDocGroup,
  type ApiDocSearchHit,
  type ApiHttpMethod,
} from "../../utils/apidocParser";
import "./apidocs.css";

type ApiDocSidebarProps = {
  groups: ApiDocGroup[];
  hits: ApiDocSearchHit[];
  keyword: string;
  onKeywordChange: (value: string) => void;
  methodFilter: ApiHttpMethod | "ALL";
  onMethodFilterChange: (value: ApiHttpMethod | "ALL") => void;
  selectedEntryId: string;
  selectedDocPath: string;
  onSelectEntry: (entry: ApiDocEntry) => void;
  collapsedKeys?: Record<string, boolean>;
  onCollapsedKeysChange?: (next: Record<string, boolean>) => void;
  searchInputRef?: RefObject<InputRef>;
};

const METHOD_FILTERS: Array<{ value: ApiHttpMethod | "ALL"; label: string }> = [
  { value: "ALL", label: "全部" },
  { value: "GET", label: "GET" },
  { value: "POST", label: "POST" },
  { value: "PUT", label: "PUT" },
  { value: "PATCH", label: "PATCH" },
  { value: "DELETE", label: "DELETE" },
];

export default function ApiDocSidebar({
  groups,
  hits,
  keyword,
  onKeywordChange,
  methodFilter,
  onMethodFilterChange,
  selectedEntryId,
  selectedDocPath,
  onSelectEntry,
  collapsedKeys: controlledCollapsedKeys,
  onCollapsedKeysChange,
  searchInputRef,
}: ApiDocSidebarProps) {
  const [internalCollapsedKeys, setInternalCollapsedKeys] = useState<Record<string, boolean>>({});
  const collapsedKeys = controlledCollapsedKeys ?? internalCollapsedKeys;
  const setCollapsedKeys = onCollapsedKeysChange ?? setInternalCollapsedKeys;

  const isFiltering = keyword.trim().length > 0 || methodFilter !== "ALL";

  const groupedHits = useMemo(() => {
    if (!isFiltering) return null;
    const map = new Map<string, { title: string; items: ApiDocSearchHit[] }>();
    for (const hit of hits) {
      const existing = map.get(hit.entry.groupKey);
      if (existing) {
        existing.items.push(hit);
      } else {
        map.set(hit.entry.groupKey, {
          title: hit.entry.groupTitle,
          items: [hit],
        });
      }
    }
    return Array.from(map.entries()).map(([key, val]) => ({ key, ...val }));
  }, [hits, isFiltering]);

  const toggleGroup = (key: string) => {
    setCollapsedKeys({ ...collapsedKeys, [key]: !collapsedKeys[key] });
  };

  const hasExpandedGroup = groups.some((group) => !collapsedKeys[group.key]);

  const renderEntryRow = (entry: ApiDocEntry, snippet?: string) => {
    const isActive =
      entry.id === selectedEntryId ||
      (!selectedEntryId && entry.docPath === selectedDocPath);
    const meta = API_METHOD_META[entry.method];

    return (
      <button
        key={entry.id}
        type="button"
        onClick={() => onSelectEntry(entry)}
        className={`pisa-apidoc-entry ${isActive ? "pisa-apidoc-entry--active" : ""}`}
        aria-current={isActive ? "page" : undefined}
      >
        <span className={`pisa-apidoc-badge pisa-apidoc-badge--${entry.method}`}>
          {meta.label}
        </span>
        <div className="pisa-apidoc-entry-body">
          <div className="pisa-apidoc-entry-title" title={entry.title}>
            {entry.title}
          </div>
          <div className="pisa-apidoc-entry-path" title={entry.path}>
            {entry.path}
          </div>
          {snippet ? <div className="pisa-apidoc-entry-snippet">{snippet}</div> : null}
        </div>
      </button>
    );
  };

  return (
    <div className="pisa-apidoc-sidebar-inner">
      <div className="pisa-apidoc-sidebar-head">
        <Input
          ref={searchInputRef}
          allowClear
          value={keyword}
          onChange={(e) => onKeywordChange(e.target.value)}
          prefix={<SearchOutlined style={{ color: "var(--pisa-apidoc-tertiary)" }} />}
          placeholder="搜索接口名、路径、正文… (/)"
          size="middle"
        />

        <div className="pisa-apidoc-method-bar" role="group" aria-label="按请求方法筛选">
          {METHOD_FILTERS.map((item) => {
            const active = methodFilter === item.value;
            return (
              <button
                key={item.value}
                type="button"
                aria-pressed={active}
                onClick={() => onMethodFilterChange(item.value)}
                className={`pisa-apidoc-method-btn ${active ? "pisa-apidoc-method-btn--active" : ""}`}
              >
                {item.label}
              </button>
            );
          })}
        </div>

        <div className="pisa-apidoc-sidebar-meta">
          <span>{isFiltering ? `匹配 ${hits.length} 项` : `共 ${hits.length} 项接口/文档`}</span>
          {!isFiltering ? (
            <button
              type="button"
              className="pisa-apidoc-toggle-all"
              onClick={() => {
                const next: Record<string, boolean> = {};
                if (hasExpandedGroup) {
                  groups.forEach((group) => {
                    next[group.key] = true;
                  });
                }
                setCollapsedKeys(next);
              }}
            >
              {hasExpandedGroup ? "全部收起" : "全部展开"}
            </button>
          ) : null}
        </div>
      </div>

      <div className="pisa-apidoc-tree">
        {isFiltering ? (
          groupedHits && groupedHits.length > 0 ? (
            groupedHits.map((group) => (
              <div key={group.key}>
                <div className="pisa-apidoc-group-btn" style={{ cursor: "default" }}>
                  <span className="pisa-apidoc-group-label">
                    <span>{group.title}</span>
                  </span>
                  <span className="pisa-apidoc-group-count">{group.items.length}</span>
                </div>
                <div className="pisa-apidoc-group-items">
                  {group.items.map((hit) => renderEntryRow(hit.entry, hit.snippet))}
                </div>
              </div>
            ))
          ) : (
            <div className="py-12">
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description="未找到匹配的接口或文档"
              />
            </div>
          )
        ) : (
          groups.map((group) => {
            const isCollapsed = Boolean(collapsedKeys[group.key]);
            return (
              <div key={group.key}>
                <button
                  type="button"
                  aria-expanded={!isCollapsed}
                  onClick={() => toggleGroup(group.key)}
                  className="pisa-apidoc-group-btn"
                >
                  <span className="pisa-apidoc-group-label">
                    {isCollapsed ? (
                      <CaretRightOutlined style={{ fontSize: 10, color: "var(--pisa-apidoc-tertiary)", flexShrink: 0 }} />
                    ) : (
                      <CaretDownOutlined style={{ fontSize: 10, color: "var(--pisa-apidoc-tertiary)", flexShrink: 0 }} />
                    )}
                    <FileTextOutlined style={{ fontSize: 12, color: "var(--pisa-apidoc-tertiary)", flexShrink: 0 }} />
                    <span>{group.title}</span>
                  </span>
                  <span className="pisa-apidoc-group-count">{group.entries.length}</span>
                </button>
                {!isCollapsed ? (
                  <div className="pisa-apidoc-group-items">
                    {group.entries.map((entry) => renderEntryRow(entry))}
                  </div>
                ) : null}
              </div>
            );
          })
        )}
      </div>
    </div>
  );
}
