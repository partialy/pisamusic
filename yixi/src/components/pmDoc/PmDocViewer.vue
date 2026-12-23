<template>
  <div class="pmdoc-viewer">
    <template v-for="(block, idx) in displayDoc.blocks" :key="`${block.type}-${idx}`">
      <!-- 段落 -->
      <p v-if="block.type === 'paragraph'" class="pmd-p">
        <template v-for="(inline, iIdx) in block.inlines" :key="iIdx">
          <span
            v-if="inline.type === 'text'"
            class="pmd-text"
            :class="{ bold: inline.bold, italic: inline.italic }"
            :style="inline.tone ? { color: resolvePmDocToneColor(inline.tone) } : undefined">{{ inline.text }}</span>

          <button
            v-else-if="inline.target.kind === 'external'"
            type="button"
            class="pmd-link is-underline"
            :class="{ bold: inline.bold !== false }"
            :disabled="disabled"
            :style="{ color: resolvePmDocToneColor(inline.tone) || 'var(--color-primary)' }"
            :title="inline.target.url"
            @click="handleExternalLink(inline.target.url)">
            {{ inline.text }}
          </button>

          <template v-else>
            <button
              v-if="resolveDesktopPmDocAction(inline.target.binding)"
              type="button"
              class="pmd-link"
              :class="{
                bold: inline.bold !== false,
                'is-underline': resolveDesktopPmDocAction(inline.target.binding)?.underline,
              }"
              :disabled="disabled"
              :style="{ color: resolvePmDocToneColor(inline.tone) || 'var(--color-primary)' }"
              @click="emit('action', inline.target.binding)">
              <span>{{ inline.text }}</span>
              <Copy v-if="resolveDesktopPmDocAction(inline.target.binding)?.isCopy" :size="13" class="pmd-copy-ico" />
            </button>
            <span
              v-else
              class="pmd-text bold"
              :style="{ color: resolvePmDocToneColor(inline.tone) || 'var(--color-primary)' }">
              {{ inline.text }}
            </span>
          </template>
        </template>
      </p>

      <!-- 小标题 -->
      <component
        :is="block.level === 2 ? 'h3' : 'h4'"
        v-else-if="block.type === 'heading'"
        class="pmd-heading"
        :class="`level-${block.level}`">
        {{ block.text }}
      </component>

      <!-- 列表 -->
      <component :is="block.ordered ? 'ol' : 'ul'" v-else-if="block.type === 'list'" class="pmd-list">
        <li v-for="(itemInlines, liIdx) in block.items" :key="liIdx">
          <template v-for="(inline, iIdx) in itemInlines" :key="iIdx">
            <span
              v-if="inline.type === 'text'"
              class="pmd-text"
              :class="{ bold: inline.bold, italic: inline.italic }"
              :style="inline.tone ? { color: resolvePmDocToneColor(inline.tone) } : undefined">{{ inline.text }}</span>
            <button
              v-else-if="inline.target.kind === 'external'"
              type="button"
              class="pmd-link is-underline bold"
              :disabled="disabled"
              :style="{ color: resolvePmDocToneColor(inline.tone) || 'var(--color-primary)' }"
              @click="handleExternalLink(inline.target.url)">
              {{ inline.text }}
            </button>
            <button
              v-else-if="resolveDesktopPmDocAction(inline.target.binding)"
              type="button"
              class="pmd-link bold"
              :class="{ 'is-underline': resolveDesktopPmDocAction(inline.target.binding)?.underline }"
              :disabled="disabled"
              :style="{ color: resolvePmDocToneColor(inline.tone) || 'var(--color-primary)' }"
              @click="emit('action', inline.target.binding)">
              <span>{{ inline.text }}</span>
              <Copy v-if="resolveDesktopPmDocAction(inline.target.binding)?.isCopy" :size="13" class="pmd-copy-ico" />
            </button>
            <span v-else class="pmd-text bold" :style="{ color: resolvePmDocToneColor(inline.tone) || 'var(--color-primary)' }">
              {{ inline.text }}
            </span>
          </template>
        </li>
      </component>

      <!-- 图片 -->
      <div v-else-if="block.type === 'image'" class="pmd-image-wrap">
        <div v-if="block.url" class="pmd-image-box" @click="openImage(block.url, block.alt)">
          <img :src="block.url" :alt="block.alt || '图片'" class="pmd-image" />
        </div>
        <div v-else class="pmd-image-fallback">
          图片暂不可用{{ block.alt ? `（${block.alt}）` : "" }}
        </div>
        <div v-if="block.alt" class="pmd-image-alt">{{ block.alt }}</div>
      </div>

      <!-- 提示卡片 -->
      <div v-else-if="block.type === 'callout'" class="pmd-card pmd-callout" :data-tone="block.tone">
        <div class="pmd-callout-text">{{ block.text }}</div>
        <button
          v-if="block.action && resolveDesktopPmDocAction(block.action.binding)"
          type="button"
          class="pmd-callout-btn"
          :class="{ 'is-disabled': resolveBindingState(block.action.binding, block.action.label).disabled }"
          :disabled="disabled || resolveBindingState(block.action.binding, block.action.label).disabled"
          @click="emit('action', block.action.binding)">
          {{
            resolveBindingState(block.action.binding, block.action.label).disabled
              ? resolveBindingState(block.action.binding, block.action.label).label
              : `${resolveBindingState(block.action.binding, block.action.label).label} ›`
          }}
        </button>
      </div>

      <!-- 摘要信息卡 -->
      <div v-else-if="block.type === 'kv_card'" class="pmd-card pmd-kv" :data-tone="block.tone">
        <div v-for="(item, kIdx) in block.items" :key="kIdx" class="pmd-kv-row">
          <span class="pmd-kv-label">{{ item.label }}</span>
          <span
            class="pmd-kv-value"
            :style="item.accent ? { color: resolvePmDocToneColor(block.tone) } : undefined">
            {{ item.value }}
          </span>
        </div>
      </div>

      <!-- 跳转按钮组 -->
      <div v-else-if="block.type === 'action_bar'" class="pmd-action-bar">
        <template v-for="(act, aIdx) in block.actions" :key="aIdx">
          <n-button
            v-if="resolveDesktopPmDocAction(act.binding)"
            :type="resolveBindingState(act.binding, act.label).disabled ? 'default' : 'primary'"
            block
            :disabled="disabled || resolveBindingState(act.binding, act.label).disabled"
            @click="emit('action', act.binding)">
            {{ resolveBindingState(act.binding, act.label).label }}
          </n-button>
        </template>
      </div>

      <!-- 分割线 -->
      <hr v-else-if="block.type === 'divider'" class="pmd-divider" />
    </template>
  </div>

  <Teleport to="body">
    <div
      v-if="lightboxUrl"
      class="pmd-lightbox"
      role="dialog"
      aria-modal="true"
      @click.self="closeLightbox">
      <img :src="lightboxUrl" :alt="lightboxAlt || '图片预览'" class="pmd-lightbox-img" />
      <n-button secondary size="small" class="pmd-lightbox-close" @click="closeLightbox">关闭</n-button>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { NButton } from "naive-ui";
import { Copy } from "lucide-vue-next";
import { selectAction, type ActionBinding } from "@/action/protocol";
import { resolveActionUiState, type ActionUiState } from "@/action/actionUiState";
import type { PmDoc } from "@/shared/pmDoc/protocol";
import type { NotificationActionState } from "@/types/notification";
import { normalizePmDocImageCaptions, resolveDesktopPmDocAction, resolvePmDocToneColor } from "@/utils/pmDoc";

defineOptions({ name: "PmDocViewer" });

const props = withDefaults(
  defineProps<{
    doc: PmDoc;
    disabled?: boolean;
    enableLightbox?: boolean;
    actionStates?: Record<string, NotificationActionState>;
    actionStatus?: "enabled" | "completed";
    actionLabel?: string | null;
  }>(),
  {
    disabled: false,
    enableLightbox: true,
    actionStates: undefined,
    actionStatus: undefined,
    actionLabel: undefined,
  },
);

function resolveBindingState(binding: ActionBinding, defaultLabel: string): ActionUiState {
  let uri = "";
  try {
    uri = selectAction(binding, "desktop");
  } catch {
    uri = binding?.default ?? "";
  }
  return resolveActionUiState(
    uri,
    defaultLabel,
    props.actionStates,
    props.actionStatus,
    props.actionLabel,
  );
}

const emit = defineEmits<{
  action: [binding: ActionBinding];
  external: [url: string];
  imageClick: [payload: { url: string; alt: string }];
}>();

const displayDoc = computed(() => normalizePmDocImageCaptions(props.doc));

const lightboxUrl = ref("");
const lightboxAlt = ref("");

function openImage(url: string, alt: string) {
  emit("imageClick", { url, alt });
  if (props.enableLightbox) {
    lightboxUrl.value = url;
    lightboxAlt.value = alt;
  }
}

function closeLightbox() {
  lightboxUrl.value = "";
  lightboxAlt.value = "";
}

function handleExternalLink(url: string) {
  emit("external", url);
  window.open(url, "_blank", "noopener,noreferrer");
}

function handleKeydown(event: KeyboardEvent) {
  if (event.key === "Escape" && lightboxUrl.value) {
    event.stopPropagation();
    closeLightbox();
  }
}

onMounted(() => window.addEventListener("keydown", handleKeydown, true));
onBeforeUnmount(() => window.removeEventListener("keydown", handleKeydown, true));
</script>

<style scoped>
.pmdoc-viewer {
  display: flex;
  flex-direction: column;
  gap: 11px;
  color: var(--text-primary);
  font-size: 14px;
  line-height: 1.78;
  word-break: break-word;
  user-select: text;
}

.pmd-p {
  margin: 0;
  white-space: pre-wrap;
}

.pmd-text.bold,
.pmd-link.bold {
  font-weight: 700;
}

.pmd-text.italic {
  font-style: italic;
}

.pmd-link {
  display: inline;
  padding: 0;
  border: none;
  background: transparent;
  font: inherit;
  cursor: pointer;
  vertical-align: baseline;
  white-space: inherit;
}

.pmd-link:hover:not(:disabled) {
  opacity: 0.82;
}

.pmd-link.is-underline {
  text-decoration: underline;
  text-decoration-thickness: 1px;
  text-underline-offset: 3px;
}

.pmd-copy-ico {
  display: inline-block;
  vertical-align: -2px;
  margin-left: 3px;
}

.pmd-heading {
  margin: 4px 0 0;
  font-weight: 800;
  line-height: 1.4;
  color: var(--text-primary);
}

.pmd-heading.level-2 {
  font-size: 16.5px;
}

.pmd-heading.level-3 {
  font-size: 15px;
}

.pmd-list {
  margin: 0;
  padding-left: 20px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.pmd-image-wrap {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.pmd-image-box {
  border-radius: 12px;
  overflow: hidden;
  border: 1px solid var(--border-subtle);
  background: var(--surface-muted, var(--surface-input));
  cursor: zoom-in;
}

.pmd-image {
  display: block;
  width: 100%;
  max-height: 400px;
  object-fit: contain;
  margin: 0 auto;
}

.pmd-image-fallback {
  padding: 20px 14px;
  border-radius: 10px;
  border: 1px dashed var(--border-subtle);
  text-align: center;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.pmd-image-alt {
  text-align: center;
  font-size: 12px;
  color: var(--text-secondary);
}

.pmd-card {
  border-radius: 12px;
  padding: 12px 14px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.pmd-card[data-tone="brand"] {
  background: color-mix(in srgb, #0ea5e9 10%, var(--surface-card));
  border-color: color-mix(in srgb, #0ea5e9 26%, var(--border-subtle));
}

.pmd-card[data-tone="emerald"] {
  background: color-mix(in srgb, #10b981 10%, var(--surface-card));
  border-color: color-mix(in srgb, #10b981 26%, var(--border-subtle));
}

.pmd-card[data-tone="amber"] {
  background: color-mix(in srgb, #f59e0b 11%, var(--surface-card));
  border-color: color-mix(in srgb, #f59e0b 28%, var(--border-subtle));
}

.pmd-card[data-tone="violet"] {
  background: color-mix(in srgb, #8b5cf6 10%, var(--surface-card));
  border-color: color-mix(in srgb, #8b5cf6 26%, var(--border-subtle));
}

.pmd-card[data-tone="rose"] {
  background: color-mix(in srgb, #f43f5e 10%, var(--surface-card));
  border-color: color-mix(in srgb, #f43f5e 26%, var(--border-subtle));
}

.pmd-callout-text {
  white-space: pre-wrap;
  font-size: 13.5px;
  line-height: 1.65;
}

.pmd-callout-btn {
  margin-top: 7px;
  padding: 0;
  border: none;
  background: transparent;
  color: var(--color-primary);
  font: inherit;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
}

.pmd-callout-btn.is-disabled,
.pmd-callout-btn:disabled {
  color: var(--text-secondary);
  opacity: 0.65;
  cursor: default;
}

.pmd-kv {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.pmd-kv-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 13px;
}

.pmd-kv-row + .pmd-kv-row {
  border-top: 1px dashed var(--border-subtle);
  padding-top: 8px;
}

.pmd-kv-label {
  color: var(--text-secondary);
}

.pmd-kv-value {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.pmd-action-bar {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 2px;
}

.pmd-divider {
  border: none;
  border-top: 1px solid var(--border-subtle);
  margin: 4px 0;
}

.pmd-lightbox {
  position: fixed;
  inset: 0;
  z-index: 9999;
  background: rgba(8, 11, 18, 0.86);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  padding: 24px;
}

.pmd-lightbox-img {
  width: auto;
  height: auto;
  max-width: min(920px, calc(100vw - 48px));
  max-height: calc(100vh - 110px);
  border-radius: 12px;
  object-fit: contain;
}

.pmd-lightbox-close {
  min-width: 88px;
}
</style>
