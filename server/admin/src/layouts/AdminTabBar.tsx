import { useEffect, useRef } from "react";
import { Button, Dropdown, Tooltip, type MenuProps } from "antd";
import {
  CloseOutlined,
  DownOutlined,
  ReloadOutlined,
} from "@ant-design/icons";
import type { AdminRouteKey } from "../router/adminRoutes";
import type { WorkspaceTab } from "../utils/workspaceTabs";

type Props = {
  tabs: WorkspaceTab[];
  activeKey: AdminRouteKey;
  dirtyKeys: ReadonlySet<AdminRouteKey>;
  onSelectTab: (tab: WorkspaceTab) => void;
  onCloseTab: (key: AdminRouteKey) => void;
  onRefreshCurrent: () => void;
  onCloseOthers: () => void;
  onCloseRight: () => void;
  onCloseAll: () => void;
};

export default function AdminTabBar({
  tabs,
  activeKey,
  dirtyKeys,
  onSelectTab,
  onCloseTab,
  onRefreshCurrent,
  onCloseOthers,
  onCloseRight,
  onCloseAll,
}: Props) {
  const scrollRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const container = scrollRef.current;
    if (!container) return;
    const activeEl = container.querySelector<HTMLElement>(`[data-tab-key="${activeKey}"]`);
    if (activeEl) {
      activeEl.scrollIntoView({ behavior: "smooth", block: "nearest", inline: "nearest" });
    }
  }, [activeKey, tabs.length]);

  const activeIndex = tabs.findIndex((tab) => tab.key === activeKey);
  const activeTab = activeIndex >= 0 ? tabs[activeIndex] : undefined;
  const hasClosableOthers = tabs.some((tab) => tab.closable && tab.key !== activeKey);
  const hasClosableRight =
    activeIndex >= 0 && tabs.slice(activeIndex + 1).some((tab) => tab.closable);
  const hasAnyClosable = tabs.some((tab) => tab.closable);

  const menuItems: MenuProps["items"] = [
    {
      key: "refresh",
      label: "刷新当前页",
      icon: <ReloadOutlined />,
      onClick: onRefreshCurrent,
    },
    { type: "divider" },
    {
      key: "closeCurrent",
      label: "关闭当前标签",
      disabled: !activeTab?.closable,
      onClick: () => {
        if (activeTab?.closable) onCloseTab(activeTab.key);
      },
    },
    {
      key: "closeOthers",
      label: "关闭其他标签",
      disabled: !hasClosableOthers,
      onClick: onCloseOthers,
    },
    {
      key: "closeRight",
      label: "关闭右侧标签",
      disabled: !hasClosableRight,
      onClick: onCloseRight,
    },
    {
      key: "closeAll",
      label: "关闭全部标签",
      disabled: !hasAnyClosable,
      onClick: onCloseAll,
    },
  ];

  return (
    <div className="pisa-shell-tab-strip">
      <div
        ref={scrollRef}
        className="pisa-shell-tabs-scroll"
        role="tablist"
        aria-label="已打开页面标签"
        onWheel={(event) => {
          const el = scrollRef.current;
          if (!el || el.scrollWidth <= el.clientWidth) return;
          if (Math.abs(event.deltaY) > Math.abs(event.deltaX)) {
            el.scrollLeft += event.deltaY;
          }
        }}
      >
        {tabs.map((tab) => {
          const isActive = tab.key === activeKey;
          const isDirty = dirtyKeys.has(tab.key);
          return (
            <div
              key={tab.key}
              data-tab-key={tab.key}
              role="tab"
              aria-selected={isActive}
              tabIndex={isActive ? 0 : -1}
              className={`pisa-shell-tab ${isActive ? "pisa-shell-tab--active" : ""}`}
              onClick={() => onSelectTab(tab)}
              onKeyDown={(event) => {
                if (event.key === "Enter" || event.key === " ") {
                  event.preventDefault();
                  onSelectTab(tab);
                }
              }}
              onAuxClick={(event) => {
                if (event.button === 1 && tab.closable) {
                  event.preventDefault();
                  onCloseTab(tab.key);
                }
              }}
            >
              {isDirty ? (
                <Tooltip title="有未保存修改">
                  <span className="pisa-shell-tab-dirty" aria-label="有未保存修改" />
                </Tooltip>
              ) : isActive ? (
                <span className="pisa-shell-tab-dot" aria-hidden="true" />
              ) : null}
              <span className="pisa-shell-tab-label">{tab.title}</span>
              {tab.closable ? (
                <button
                  type="button"
                  className="pisa-shell-tab-close"
                  aria-label={`关闭 ${tab.title}`}
                  title="关闭标签"
                  onClick={(event) => {
                    event.stopPropagation();
                    onCloseTab(tab.key);
                  }}
                >
                  <CloseOutlined />
                </button>
              ) : null}
            </div>
          );
        })}
      </div>

      <div className="pisa-shell-tab-actions">
        <Dropdown trigger={["click"]} placement="bottomRight" menu={{ items: menuItems }}>
          <Button
            type="text"
            size="small"
            className="pisa-shell-tab-menu-btn"
            aria-label="标签页操作"
            title="标签页操作"
            icon={<DownOutlined />}
          />
        </Dropdown>
      </div>
    </div>
  );
}
