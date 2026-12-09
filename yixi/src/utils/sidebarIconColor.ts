import type { SidebarIconType } from "@/types/sidebarMenu";

const HEX_COLOR_PATTERN = /^#[0-9a-fA-F]{6}$/;
const EXPLICIT_SVG_COLOR_PROP_PATTERN = /(?<![\w-])color\s*(?:=|:)/i;
const CURRENT_COLOR_PATTERN = /currentColor/i;
const EXPLICIT_SVG_PAINT_ATTR_PATTERN = /\b(?:fill|stroke)\s*=\s*["']\s*([^"']+)\s*["']/gi;
const EXPLICIT_SVG_PAINT_STYLE_PATTERN = /\b(?:fill|stroke)\s*:\s*([^;"']+)/gi;
const NON_EXPLICIT_PAINT_VALUES = new Set(["none", "currentcolor", "inherit", "transparent"]);

export function isValidSidebarIconColor(value: unknown): boolean {
  return typeof value === "string" && HEX_COLOR_PATTERN.test(value.trim());
}

/**
 * 校验并归一化侧栏/宫格图标颜色（仅接受标准 #RRGGBB 六位十六进制色值）。
 * 无色值或非法值返回 null，交由组件回退现有语义 CSS 变量色。
 */
export function normalizeSidebarIconColor(value: unknown): string | null {
  if (typeof value !== "string") return null;
  const trimmed = value.trim();
  if (!HEX_COLOR_PATTERN.test(trimmed)) return null;
  return trimmed.toUpperCase();
}

/**
 * 判断 SVG 源码是否显式指定了自有颜色：
 * - 含显式 color 属性/CSS 属性（如 color="#..." / style="color: ..."）时保留原色；
 * - 仅使用显式 fill/stroke 色值且不包含 currentColor 时保留原色；
 * - 使用 currentColor 且未显式覆盖 color 时允许应用 iconColor。
 */
export function hasExplicitSvgColor(svg: string): boolean {
  if (!svg) return false;
  if (EXPLICIT_SVG_COLOR_PROP_PATTERN.test(svg)) return true;
  if (CURRENT_COLOR_PATTERN.test(svg)) return false;

  EXPLICIT_SVG_PAINT_ATTR_PATTERN.lastIndex = 0;
  let match: RegExpExecArray | null;
  while ((match = EXPLICIT_SVG_PAINT_ATTR_PATTERN.exec(svg)) !== null) {
    const paint = match[1].trim().toLowerCase();
    if (paint && !NON_EXPLICIT_PAINT_VALUES.has(paint)) return true;
  }

  EXPLICIT_SVG_PAINT_STYLE_PATTERN.lastIndex = 0;
  while ((match = EXPLICIT_SVG_PAINT_STYLE_PATTERN.exec(svg)) !== null) {
    const paint = match[1].trim().toLowerCase();
    if (paint && !NON_EXPLICIT_PAINT_VALUES.has(paint)) return true;
  }

  return false;
}

/**
 * 按 getSidebarMenu.md 规范解析最终应应用的图标颜色：
 * - 仅对 preset / svg 生效；image 保留原色，none 不着色；
 * - svg 含显式自有颜色时返回 null 以保留原色；
 * - iconColor 缺失或非法时返回 null，回退现有语义 CSS 变量色。
 */
export function resolveSidebarIconColor(
  iconType: SidebarIconType,
  iconColor: unknown,
  svgMarkup = "",
): string | null {
  if (iconType !== "preset" && iconType !== "svg") return null;
  const normalized = normalizeSidebarIconColor(iconColor);
  if (!normalized) return null;
  if (iconType === "svg" && hasExplicitSvgColor(svgMarkup)) return null;
  return normalized;
}
