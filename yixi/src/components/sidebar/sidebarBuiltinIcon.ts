import { defineComponent, h, type Component } from "vue";
import type { PublicSidebarBuiltinItem } from "@/types/sidebarMenu";
import SidebarDynamicIcon from "./SidebarDynamicIcon.vue";

/** 复用动态侧栏的安全图标渲染；默认图标仍由各 PC 入口提供。 */
export function sidebarBuiltinIcon(item: PublicSidebarBuiltinItem | null, fallback: Component, size = 18): Component {
  if (!item || item.iconType === "default") {
    if (!item?.iconColor) return fallback;
    return defineComponent({
      inheritAttrs: false,
      setup(_, { attrs }) {
        return () => h(fallback, { ...attrs, style: [attrs.style, { color: item.iconColor }] });
      },
    });
  }
  const iconType = item.iconType;
  return defineComponent({
    inheritAttrs: false,
    setup(_, { attrs }) {
      return () => iconType === "none" ? null : h(SidebarDynamicIcon, {
        class: attrs.class,
        iconType,
        iconValue: item.iconValue,
        iconColor: item.iconColor,
        size,
      });
    },
  });
}
