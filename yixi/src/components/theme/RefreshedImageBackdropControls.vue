<template>
  <div class="refreshed-image-controls">
    <div class="setting-item single-column">
      <div class="control-header">
        <div class="setting-info">
          <div class="setting-title">背景图片</div>
          <div class="setting-desc">{{ description }}</div>
        </div>
        <div class="action-row">
          <n-button secondary size="small" :loading="importing" @click="handleSelectLocalImage">
            本地选图
          </n-button>
          <n-button secondary size="small" @click="showImageCenter = true">
            图片库
          </n-button>
        </div>
      </div>

      <div class="thumb-row">
        <div v-if="imageUrl" class="thumb-card current-thumb" title="当前背景">
          <img :src="imageUrl" alt="当前背景" />
        </div>
        <button
          v-for="item in latestThreeImages"
          :key="item.id"
          type="button"
          class="thumb-card quick-thumb"
          :class="{ active: imageUrl === item.url }"
          :title="item.name"
          @click="emit('select-image', item.url)"
        >
          <img :src="item.url" :alt="item.name" />
        </button>
      </div>
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div class="setting-title">背景模糊度</div>
        <div class="setting-desc">调节底图模糊程度（0-100）。</div>
      </div>
      <SettingAdjustment
        :value="blur"
        label="背景模糊度"
        @update:value="(v) => emit('update:blur', v)"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div class="setting-title">背景亮度</div>
        <div class="setting-desc">调节底图明暗程度（0-100%）。</div>
      </div>
      <SettingAdjustment
        :value="brightness"
        label="背景亮度"
        @update:value="(v) => emit('update:brightness', v)"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div class="setting-title">深色遮罩强度</div>
        <div class="setting-desc">保护暗色通透文字与雨雪/星尘粒子清晰度（0-{{ maskMax }}%）。</div>
      </div>
      <SettingAdjustment
        :value="mask"
        :max="maskMax"
        label="深色遮罩强度"
        @update:value="(v) => emit('update:mask', v)"
      />
    </div>

    <AppImageCenterModal
      v-model:show="showImageCenter"
      :current-url="imageUrl"
      @confirm="(url) => emit('select-image', url)"
    />
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from "vue";
import { NButton } from "naive-ui";
import AppImageCenterModal from "@/components/common/AppImageCenterModal.vue";
import { pickAndEditImages } from "@/components/imageEditor/useImageEditor";
import SettingAdjustment from "@/components/setting/SettingAdjustment.vue";
import { useImageManager } from "@/composables/useImageManager";
import electronAPI from "@/utils/electron";

withDefaults(
  defineProps<{
    imageUrl: string;
    blur: number;
    brightness: number;
    mask: number;
    maskMax?: number;
    description?: string;
  }>(),
  {
    maskMax: 80,
    description: "复用现有壁纸图片库与预制背景，仅替换底层画面并保留全部特效。",
  }
);

const emit = defineEmits<{
  (e: "select-image", url: string): void;
  (e: "update:blur", value: number): void;
  (e: "update:brightness", value: number): void;
  (e: "update:mask", value: number): void;
}>();

const imageManager = useImageManager();
const { latestThreeImages } = imageManager;
const showImageCenter = ref(false);
const importing = ref(false);

onMounted(() => {
  void imageManager.loadImages();
});

async function handleSelectLocalImage(): Promise<void> {
  if (importing.value) return;
  importing.value = true;
  try {
    if (electronAPI?.importBackgroundImage) {
      const edited = await pickAndEditImages({
        maxCount: 1,
        allowAdd: false,
        allowOriginalToggle: false,
        confirmText: "设为背景",
        accept: "image/*",
      });
      const file = edited?.items[0]?.file;
      if (!file) return;
      if (!file.size || file.size > 32 * 1024 * 1024) {
        throw new Error("图片无效或超过安全上限");
      }
      const url = await electronAPI.importBackgroundImage(await file.arrayBuffer());
      await imageManager.addImage(url, file.name);
      emit("select-image", url);
      window.$message?.success("背景图片已更新");
      return;
    }
    if (electronAPI?.selectBackgroundImage) {
      const filePath = await electronAPI.selectBackgroundImage();
      if (filePath) {
        await imageManager.addImage(filePath);
        emit("select-image", filePath);
        window.$message?.success("背景图片已更新");
      }
    }
  } catch (error) {
    window.$message?.error(error instanceof Error ? error.message : "背景图片导入失败");
  } finally {
    importing.value = false;
  }
}
</script>

<style scoped lang="scss">
.refreshed-image-controls {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.setting-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.setting-item.single-column {
  flex-direction: column;
  align-items: stretch;
  gap: 10px;
}

.control-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.setting-info {
  min-width: 0;
  flex: 1;
}

.setting-title {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-primary);
}

.setting-desc {
  margin-top: 2px;
  font-size: 12px;
  color: var(--text-secondary);
}

.action-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.thumb-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.thumb-card {
  padding: 0;
  border: 2px solid transparent;
  background: var(--surface-input);
  border-radius: var(--radius-control);
  overflow: hidden;
}

.thumb-card img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.current-thumb {
  width: 78px;
  height: 48px;
  border-color: var(--border-subtle);
}

.quick-thumb {
  width: 56px;
  height: 40px;
  cursor: pointer;
}

.quick-thumb.active,
.quick-thumb:hover {
  border-color: var(--text-accent);
}

.quick-thumb:focus-visible {
  outline: 2px solid var(--text-accent);
  outline-offset: 2px;
}
</style>
