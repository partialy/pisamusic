import { useEffect, useState } from "react";
import { NavLink } from "react-router-dom";
import { Avatar } from "antd";
import {
  ApiOutlined,
  AppstoreOutlined,
  CloudUploadOutlined,
  CustomerServiceOutlined,
  DashboardOutlined,
  DatabaseOutlined,
  DesktopOutlined,
  DownloadOutlined,
  FolderOutlined,
  GlobalOutlined,
  MessageOutlined,
  NotificationOutlined,
  RightOutlined,
  RocketOutlined,
  SafetyOutlined,
  ShareAltOutlined,
  StarFilled,
  StarOutlined,
  TeamOutlined,
} from "@ant-design/icons";
import {
  ADMIN_GROUP_KEYS,
  ADMIN_ROUTES,
  ADMIN_SUBGROUP_KEYS,
  GROUP_TITLE_MAP,
  SUBGROUP_TITLE_MAP,
  findAdminRouteByKey,
  type AdminRouteItem,
  type AdminRouteKey,
} from "../router/adminRoutes";

const FAVORITES_KEY = "pisa-admin-favorite-routes";
const sections = ADMIN_GROUP_KEYS.map((group) => ({
  group,
  subgroups: ADMIN_SUBGROUP_KEYS.map((key) => ({
    key,
    routes: ADMIN_ROUTES.filter((route) => route.groupKey === group && route.subGroupKey === key),
  })).filter(({ routes }) => routes.length),
}));
const standalone = ADMIN_ROUTES.filter((route) => !route.groupKey);
const overviewIcons: Partial<Record<AdminRouteKey, typeof DashboardOutlined>> = {
  dashboard: DashboardOutlined,
  apiDocs: ApiOutlined,
  tasks: CloudUploadOutlined,
};
const subgroupIcons = {
  account_identity: TeamOutlined,
  account_permission: SafetyOutlined,
  account_device: DesktopOutlined,
  content_assets: FolderOutlined,
  content_interaction: ShareAltOutlined,
  operation_publish: NotificationOutlined,
  operation_display: AppstoreOutlined,
  operation_growth: RocketOutlined,
  analytics_traffic: GlobalOutlined,
  analytics_download: DownloadOutlined,
  analytics_feedback: MessageOutlined,
  system_app: AppstoreOutlined,
  system_gateway: ApiOutlined,
  system_runtime: DatabaseOutlined,
};

function readFavorites(): AdminRouteKey[] {
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(FAVORITES_KEY) ?? "[]");
    if (Array.isArray(saved)) {
      return [...new Set(saved.flatMap((key) => {
        const route = typeof key === "string" ? findAdminRouteByKey(key) : undefined;
        return route && route.key !== "dashboard" ? [route.key] : [];
      }))];
    }
  } catch {
    // 存储不可用时使用空列表。
  }
  return [];
}

type Props = {
  currentRoute: AdminRouteItem;
  onNavigate: () => void;
};

export default function AdminSidebar({ currentRoute, onNavigate }: Props) {
  const activeSubgroup = currentRoute.subGroupKey;
  const [expanded, setExpanded] = useState(() => new Set(activeSubgroup ? [activeSubgroup] : []));
  const [favorites, setFavorites] = useState(readFavorites);

  useEffect(() => {
    if (activeSubgroup) setExpanded((previous) => previous.has(activeSubgroup) ? previous : new Set([...previous, activeSubgroup]));
  }, [currentRoute.key, activeSubgroup]);

  useEffect(() => {
    try {
      localStorage.setItem(FAVORITES_KEY, JSON.stringify(favorites));
    } catch {
      // 存储不可用时保留当前视图的常用项。
    }
  }, [favorites]);

  function renderRoute(route: AdminRouteItem, favoriteShortcut = false) {
    const Icon = favoriteShortcut ? StarFilled : overviewIcons[route.key];
    const isFavorite = favorites.includes(route.key);
    const favoriteLabel = `${isFavorite ? "移除常用" : "添加常用"} · ${route.title}`;
    return (
      <div key={route.key} className="pisa-shell-menu-row">
        <NavLink end to={route.path} onClick={onNavigate} className="pisa-shell-menu-link">
          {Icon && <Icon aria-hidden="true" />}
          <span>{route.title}</span>
        </NavLink>
        {route.key !== "dashboard" && (
          <button
            type="button"
            className="pisa-shell-pin"
            aria-label={favoriteLabel}
            title={favoriteLabel}
            aria-pressed={isFavorite}
            onClick={() => setFavorites((previous) => previous.includes(route.key)
              ? previous.filter((key) => key !== route.key)
              : [...previous, route.key])}
          >
            {isFavorite ? <StarFilled /> : <StarOutlined />}
          </button>
        )}
      </div>
    );
  }

  return (
    <div className="pisa-shell-sidebar-inner">
      <div className="pisa-shell-brand">
        <Avatar shape="square" size={24} src={`${import.meta.env.BASE_URL}pisamusic_icon_1024.png`} icon={<CustomerServiceOutlined />} />
        <span>PisaAdmin</span>
      </div>
      <nav className="pisa-shell-navigation" aria-label="管理导航">
        {favorites.length > 0 && (
          <section className="pisa-shell-menu-section" aria-label="常用">
            <h2>常用</h2>
            {favorites.map((key) => {
              const route = findAdminRouteByKey(key);
              return route && renderRoute(route, true);
            })}
          </section>
        )}
        <section className="pisa-shell-menu-section" aria-label="概览">
          <h2>概览</h2>
          {standalone.map((route) => renderRoute(route))}
        </section>
        {sections.map(({ group, subgroups }) => (
          <section className="pisa-shell-menu-section" key={group} aria-label={GROUP_TITLE_MAP[group]}>
            <h2>{GROUP_TITLE_MAP[group]}</h2>
            {subgroups.map(({ key, routes }) => {
              const Icon = subgroupIcons[key];
              const open = expanded.has(key);
              return (
                <div key={key}>
                  <button
                    type="button"
                    className="pisa-shell-menu-toggle"
                    data-active={activeSubgroup === key}
                    aria-expanded={open}
                    aria-controls={`pisa-shell-subgroup-${key}`}
                    onClick={() => setExpanded((previous) => {
                      const next = new Set(previous);
                      if (!next.delete(key)) next.add(key);
                      return next;
                    })}
                  >
                    <Icon aria-hidden="true" />
                    <span>{SUBGROUP_TITLE_MAP[key]}</span>
                    <RightOutlined className="pisa-shell-menu-chevron" aria-hidden="true" />
                  </button>
                  <div id={`pisa-shell-subgroup-${key}`} className="pisa-shell-submenu" hidden={!open}>
                    {routes.map((route) => renderRoute(route))}
                  </div>
                </div>
              );
            })}
          </section>
        ))}
      </nav>
    </div>
  );
}
