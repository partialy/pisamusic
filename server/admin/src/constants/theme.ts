import { theme as antdTheme, type ThemeConfig } from "antd";

export const colorPresets = [
  "#1677ff", // Ant Design standard blue
  "#0f172a", // Slate dark
  "#0ea5e9", // Sky
  "#10b981", // Emerald
  "#f59e0b", // Amber
  "#f43f5e", // Rose
  "#8b5cf6", // Purple
  "#ec4899", // Pink
];

/** 仅用于 LoginPage 等非 AntD 独立玻璃 div 容器（自带 p-4） */
export const glassCardClasses =
  "min-w-0 bg-white/70 dark:bg-slate-900/75 backdrop-blur-xl rounded-2xl border border-white/80 dark:border-slate-700/60 shadow-[0_8px_30px_rgb(0,0,0,0.04)] dark:shadow-[0_8px_30px_rgb(0,0,0,0.35)] p-4 transition-all duration-300";

/** 用于 AntD <Card> 的统一玻璃态卡片类名（不额外叠加 p-4，避免与 Card body 双层内边距） */
export const adminCardClasses =
  "min-w-0 !bg-white/80 dark:!bg-slate-900/75 backdrop-blur-xl !rounded-2xl border border-white/80 dark:border-slate-700/60 shadow-sm transition-all duration-300";

/** 仅用于 LoginPage 原生输入框，业务表单统一使用 AntD Input */
export const glassInputClasses =
  "w-full min-w-0 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800/80 px-4 py-2.5 text-sm text-slate-800 dark:text-slate-100 placeholder:text-slate-400 dark:placeholder:text-slate-500 focus:bg-white dark:focus:bg-slate-800 focus:outline-none focus:ring-2 focus:ring-blue-400/30 transition-all";

/** 全站 Modal 宽度标准（含三栏内容编辑器宽屏规格） */
export const MODAL_WIDTH = {
  sm: 480,
  md: 640,
  lg: 800,
  xl: 1000,
  wide: "min(1440px, 96vw)",
} as const;

/** 全站长内容 Modal 统一滚动容器类名 */
export const MODAL_BODY_SCROLL_CLASS =
  "space-y-4 pt-2 max-h-[calc(85vh-120px)] overflow-y-auto pr-1";

export function getAdminThemeConfig(
  isDark: boolean,
  colorPrimary?: string,
): ThemeConfig {
  return {
    algorithm: isDark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
    token: {
      ...(colorPrimary ? { colorPrimary } : {}),
      borderRadius: 8,
      controlHeight: 32,
      controlHeightSM: 24,
      controlHeightLG: 40,
    },
    components: {
      Card: {
        borderRadiusLG: 16,
      },
      Modal: {
        borderRadiusLG: 16,
      },
    },
  };
}
