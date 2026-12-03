import { Button, Dropdown, Popover, Segmented, Tooltip } from "antd";
import {
  BgColorsOutlined,
  DownOutlined,
  ExportOutlined,
  KeyOutlined,
  LogoutOutlined,
  MenuOutlined,
  ReloadOutlined,
  SearchOutlined,
  UserOutlined,
  WarningOutlined,
} from "@ant-design/icons";
import { colorPresets } from "../constants/theme";
import type { AdminRouteItem } from "../router/adminRoutes";
import type { AdminThemeMode } from "../utils/themeStorage";

type Props = {
  route: AdminRouteItem;
  navOpen: boolean;
  onToggleNav: () => void;
  onOpenSearch: () => void;
  themeMode: AdminThemeMode;
  themeColor: string;
  onThemeModeChange: (mode: AdminThemeMode) => void;
  onThemeColorChange: (color: string) => void;
  configLoadFailed: boolean;
  onRefresh: () => void;
  onExport: () => void;
  onChangePassword: () => void;
  onLogout: () => void;
};

const themeModes: { value: AdminThemeMode; label: string }[] = [
  { value: "system", label: "跟随系统" },
  { value: "light", label: "浅色" },
  { value: "dark", label: "深色" },
];

export default function AdminShellHeader({
  route,
  navOpen,
  onToggleNav,
  onOpenSearch,
  themeMode,
  themeColor,
  onThemeModeChange,
  onThemeColorChange,
  configLoadFailed,
  onRefresh,
  onExport,
  onChangePassword,
  onLogout,
}: Props) {
  const navLabel = navOpen ? "收起侧栏" : "展开侧栏";
  const hexColor = themeColor.length === 4
    ? `#${[...themeColor.slice(1)].map((digit) => digit.repeat(2)).join("")}`
    : themeColor;

  return (
    <header className="pisa-shell-header">
      <div className="pisa-shell-header-leading">
        <Tooltip title={navLabel}>
          <Button
            type="text"
            aria-label={navLabel}
            aria-controls="pisa-admin-sidebar"
            aria-expanded={navOpen}
            icon={<MenuOutlined />}
            className="pisa-shell-icon-button"
            onClick={onToggleNav}
          />
        </Tooltip>
        <nav className="pisa-shell-breadcrumb" aria-label="面包屑">
          <ol>
            {route.groupTitle && <li>{route.groupTitle}</li>}
            {route.subGroupTitle && <li>{route.subGroupTitle}</li>}
            <li aria-current="page">{route.title}</li>
          </ol>
        </nav>
        {configLoadFailed && !route.hideGlobalActions && (
          <Tooltip title="配置加载失败，当前使用本地默认值">
            <span className="pisa-shell-config-warning" role="status" aria-label="配置加载失败，当前使用本地默认值">
              <WarningOutlined />
            </span>
          </Tooltip>
        )}
      </div>
      <div className="pisa-shell-header-actions">
        <Tooltip title="快速查找（Ctrl/⌘ + K）">
          <Button type="text" aria-label="快速查找" aria-keyshortcuts="Control+K Meta+K" className="pisa-shell-icon-button" icon={<SearchOutlined />} onClick={onOpenSearch} />
        </Tooltip>
        {!route.hideGlobalActions && (
          <>
            <Tooltip title="重新拉取">
              <Button type="text" aria-label="重新拉取" className="pisa-shell-icon-button" icon={<ReloadOutlined />} onClick={onRefresh} />
            </Tooltip>
            <Tooltip title="导出 JSON 配置">
              <Button type="text" aria-label="导出 JSON 配置" className="pisa-shell-icon-button" icon={<ExportOutlined />} onClick={onExport} />
            </Tooltip>
          </>
        )}
        <Popover
          trigger="click"
          placement="bottomRight"
          title="外观"
          content={(
            <div className="pisa-shell-appearance">
              <Segmented<AdminThemeMode> options={themeModes} value={themeMode} onChange={onThemeModeChange} />
              <div className="pisa-shell-color-options" role="group" aria-label="主题色">
                {colorPresets.map((color) => (
                  <button
                    className="pisa-shell-color-swatch"
                    key={color}
                    type="button"
                    style={{ backgroundColor: color }}
                    aria-label={`主题色 ${color}`}
                    aria-pressed={themeColor.toLowerCase() === color}
                    onClick={() => onThemeColorChange(color)}
                  />
                ))}
                <input type="color" value={hexColor} onChange={(event) => onThemeColorChange(event.target.value)} aria-label="自定义主题色" />
              </div>
            </div>
          )}
        >
          <Button type="text" aria-label="外观" title="外观" className="pisa-shell-icon-button" icon={<BgColorsOutlined />} />
        </Popover>
        <Dropdown
          trigger={["click"]}
          menu={{ items: [
            { key: "password", label: "修改密码", icon: <KeyOutlined />, onClick: onChangePassword },
            { type: "divider" },
            { key: "logout", label: "退出登录", danger: true, icon: <LogoutOutlined />, onClick: onLogout },
          ] }}
        >
          <button type="button" className="pisa-shell-account" aria-label="管理员菜单" aria-haspopup="menu">
            <span className="pisa-shell-account-avatar"><UserOutlined aria-hidden="true" /></span>
            <span className="pisa-shell-account-label">管理员</span>
            <DownOutlined className="pisa-shell-account-arrow" aria-hidden="true" />
          </button>
        </Dropdown>
      </div>
    </header>
  );
}
