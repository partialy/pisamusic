<template>
  <span
    v-if="showSlot"
    class="sidebar-dynamic-icon"
    :style="{ width: `${size}px`, height: `${size}px` }"
    aria-hidden="true"
  >
    <img
      v-if="iconType === 'image' && safeImageUrl"
      :src="safeImageUrl"
      alt=""
      class="icon-img"
      referrerpolicy="no-referrer"
      @error="imageFailed = true"
    />
    <span
      v-else-if="iconType === 'svg' && sanitizedSvg"
      class="icon-svg"
      :style="appliedIconColor ? { color: appliedIconColor } : undefined"
      v-html="sanitizedSvg"
    />
    <n-icon
      v-else-if="presetComponent"
      :component="presetComponent"
      :size="size"
      :style="appliedIconColor ? { color: appliedIconColor } : undefined"
    />
    <span v-else-if="fallbackText" class="icon-fallback">{{ fallbackText.slice(0, 1) }}</span>
  </span>
</template>

<script setup lang="ts">
import { computed, ref, watch, type Component } from "vue";
import { NIcon } from "naive-ui";
import {
  AlarmClock,
  ArrowUpCircle,
  AudioLines,
  Bell,
  Download,
  History,
  Info,
  Library,
  Link2,
  LogIn,
  MessageSquareText,
  Palette,
  Play,
  QrCode,
  Settings,
  Share2,
} from "lucide-vue-next";
import type { SidebarIconType } from "@/types/sidebarMenu";
import { resolveSidebarIconColor } from "@/utils/sidebarIconColor";

defineOptions({ name: "SidebarDynamicIcon" });

const PRESET_ICONS: Record<string, Component> = {
  link: Link2,
  login: LogIn,
  alarm: AlarmClock,
  theme: Palette,
  feedback: MessageSquareText,
  announcement: Bell,
  update: ArrowUpCircle,
  settings: Settings,
  scan: QrCode,
  about: Info,
  share: Share2,
  download: Download,
  audio_quality: AudioLines,
  play: Play,
  library: Library,
  history: History,
};

const props = withDefaults(
  defineProps<{
    iconType: SidebarIconType;
    iconValue: string;
    iconColor?: string;
    size?: number;
    fallbackText?: string;
  }>(),
  {
    iconColor: "",
    size: 18,
    fallbackText: "",
  },
);

const imageFailed = ref(false);

watch(
  () => [props.iconType, props.iconValue],
  () => {
    imageFailed.value = false;
  },
);

const safeImageUrl = computed(() => {
  if (props.iconType !== "image" || imageFailed.value) return "";
  const raw = props.iconValue.trim();
  if (!raw) return "";
  try {
    const parsed = new URL(raw);
    return parsed.protocol === "https:" || parsed.protocol === "http:" ? parsed.toString() : "";
  } catch {
    return "";
  }
});

const sanitizedSvg = computed(() => {
  if (props.iconType !== "svg") return "";
  const trimmed = props.iconValue
    .trim()
    .replace(/^\uFEFF/, "")
    .replace(/<\?xml[\s\S]*?\?>/gi, "")
    .replace(/<!--[\s\S]*?-->/g, "")
    .trim();
  if (!/^<svg\b[\s\S]*<\/svg>$/i.test(trimmed)) return "";
  if (
    /<(script|foreignObject|iframe|object|embed)\b/i.test(trimmed) ||
    /\bon[a-z]+\s*=/i.test(trimmed) ||
    /javascript:/i.test(trimmed) ||
    /\b(?:href|xlink:href|src)\s*=\s*["']\s*https?:/i.test(trimmed)
  ) {
    return "";
  }
  return trimmed;
});

const presetComponent = computed(() => {
  if (props.iconType !== "preset") return null;
  return PRESET_ICONS[props.iconValue.trim()] ?? null;
});

const appliedIconColor = computed(() =>
  resolveSidebarIconColor(props.iconType, props.iconColor, sanitizedSvg.value),
);

const showSlot = computed(() => {
  if (props.iconType === "image" && safeImageUrl.value) return true;
  if (props.iconType === "svg" && sanitizedSvg.value) return true;
  if (props.iconType === "preset" && presetComponent.value) return true;
  return Boolean(props.fallbackText);
});
</script>

<style scoped lang="scss">
.sidebar-dynamic-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: inherit;
}

.icon-img {
  width: 100%;
  height: 100%;
  object-fit: contain;
  border-radius: 4px;
  display: block;
}

.icon-svg {
  width: 100%;
  height: 100%;
  display: inline-flex;
  align-items: center;
  justify-content: center;

  :deep(svg) {
    width: 100%;
    height: 100%;
    display: block;
  }
}

.icon-fallback {
  font-size: 13px;
  font-weight: 600;
  line-height: 1;
}
</style>
