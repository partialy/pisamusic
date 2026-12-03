import type { ReactNode } from "react";
import { Tabs } from "antd";
import { useSearchParams } from "react-router-dom";
import type { AdminRouteKey } from "../../router/adminRoutes";
import { ADMIN_PAGE_TABS, resolveAdminPageTab } from "../../router/adminPageTabs";

type Props = { route: AdminRouteKey; title: string; description: string; content: Record<string, ReactNode> };

export default function AdminTabbedPage({ route, title, description, content }: Props) {
  const [params, setParams] = useSearchParams();
  const tabs = ADMIN_PAGE_TABS[route] ?? [];
  const active = resolveAdminPageTab(route, params);
  function changeTab(value: string) {
    const next = new URLSearchParams(params);
    next.set("tab", value);
    next.delete("section");
    setParams(next);
  }

  return <div className="pisa-page">
    <header className="pisa-page-header">
      <div><h1 className="pisa-page-title">{title}</h1><p className="pisa-page-desc">{description}</p></div>
    </header>
    <Tabs activeKey={active?.value} onChange={changeTab}
      items={tabs.map(tab => ({ key: tab.value, label: tab.label,
        // 只挂载当前子页，复用原工作区内存和当前页刷新动作。
        children: tab.value === active?.value ? content[tab.value] : undefined }))} />
  </div>;
}
