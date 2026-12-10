export const STYLE_COLOR_FIELDS = {
  default: ["textColor", "highlightColor"], amlyric: ["textColor"], typewriter: ["textColor", "latestGlowColor"],
  ink: ["unlitColor", "highlightStartColor", "highlightTipColor"], bounce: ["unlitColor", "sungColor", "activeColor"],
  spotlight: ["unlitColor", "sungColor", "activeColor", "glowColor"], neon: ["unlitColor", "colorStart", "colorMid", "colorEnd"],
  ocean: ["unlitColor", "sungColor", "crestColor", "glowColor"], particle: ["unlitColor", "colorStart", "colorEnd"],
} as const;
export type ColorStyle = keyof typeof STYLE_COLOR_FIELDS;
export type ColorPreset = { id: string; name: string; style: ColorStyle | "common"; colors: string[] };
export const PRESET_KEY = "lyric-color-presets-v1";
export const PRESET_LIMIT = 100;
export function validColor(value: unknown): value is string {
  return typeof value === "string" && value.length <= 96 && (/^(?:#[a-f0-9]{3,4}|#[a-f0-9]{6}|#[a-f0-9]{8})$/i.test(value.trim()) || /^(?:rgb|rgba|hsl|hsla)\([\d.,%+\- /\s]+\)$/i.test(value.trim()));
}
export function isColorStyle(value: unknown): value is ColorStyle {
  return typeof value === "string" && Object.prototype.hasOwnProperty.call(STYLE_COLOR_FIELDS, value);
}
export function presetName(value: unknown) { return typeof value === "string" ? value.trim().slice(0, 48) : ""; }
export function captureColors(style: ColorStyle, config: object): string[] {
  const obj = config as Record<string, unknown>;
  return STYLE_COLOR_FIELDS[style].map(field => {
    const color = obj[field];
    if (!validColor(color)) throw new Error("存在无效颜色");
    return color.trim();
  });
}
export function colorPatch(style: ColorStyle, colors: readonly string[]): Record<string, string> {
  const patch: Record<string, string> = {};
  STYLE_COLOR_FIELDS[style].forEach((field, i) => { const color = colors[i]; if (validColor(color)) patch[field] = color.trim(); });
  return patch;
}
export function normalizePresets(value: unknown): ColorPreset[] {
  if (!Array.isArray(value)) return [];
  const result: ColorPreset[] = [], seen = new Set<string>();
  for (const item of value.slice(0, PRESET_LIMIT)) {
    if (!item || typeof item !== "object" || typeof item.id !== "string" || !/^[a-z0-9-]{1,64}$/i.test(item.id) || seen.has(item.id)) continue;
    const name = presetName(item.name), style: unknown = item.style, colors: unknown = item.colors;
    if (!name || !(style === "common" || isColorStyle(style)) || !Array.isArray(colors) || !colors.length || colors.length > 4 || !colors.every(validColor)) continue;
    if (style !== "common" && colors.length !== STYLE_COLOR_FIELDS[style].length) continue;
    seen.add(item.id); result.push({ id: item.id, name, style, colors: colors.map((v: string) => v.trim()) });
  }
  return result;
}
export function createPreset(input: { id: string; name: string; style: ColorStyle; common: boolean; config: object }): ColorPreset {
  const item = { id: input.id, name: presetName(input.name), style: input.common ? "common" : input.style, colors: captureColors(input.style, input.config) };
  const valid = normalizePresets([item])[0]; if (!valid) throw new Error("预设名称或颜色无效"); return valid;
}
export function renamePreset(items: readonly ColorPreset[], id: string, name: string): ColorPreset[] {
  const normalized = presetName(name); if (!normalized) throw new Error("名称不能为空");
  return items.map(item => item.id === id ? { ...item, name: normalized } : item);
}
export function applyPreset(style: ColorStyle, preset: ColorPreset) {
  if (preset.style !== "common" && preset.style !== style) throw new Error("预设不适用于当前样式");
  return colorPatch(style, preset.colors);
}
