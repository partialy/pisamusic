<template>
  <AppModal :show="show" title="播放页设置" :icon="Settings2" :width="720"
    @update:show="updateShow" @after-leave="activeSection = 'style'">
    <div class="lyric-settings">
      <n-tabs v-model:value="activeSection" type="segment" animated class="setting-tabs">
        <n-tab v-for="section in PLAYER_SETTINGS_SECTIONS" :key="section.value" :name="section.value">
          {{ section.label }}
        </n-tab>
      </n-tabs>
      <div class="settings-panels">
        <MainPlayerSettings :section="activeSection" />
      </div>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { ref, watch } from "vue";
import { NTab, NTabs } from "naive-ui";
import { Settings2 } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import MainPlayerSettings from "@/components/setting/lyric/MainPlayerSettings.vue";
import { PLAYER_SETTINGS_SECTIONS, type PlayerSettingsSection } from "@/components/setting/lyric/lyricSettingOptions";

const props = withDefaults(defineProps<{ show?: boolean; initialSection?: PlayerSettingsSection }>(), {
  show: false,
  initialSection: "style",
});
const emit = defineEmits<{ "update:show": [value: boolean]; close: [] }>();
const activeSection = ref<PlayerSettingsSection>(props.initialSection);

watch(
  () => [props.show, props.initialSection] as const,
  ([show, section]) => {
    if (show && section) activeSection.value = section;
  },
  { immediate: true },
);

function updateShow(value: boolean) {
  emit("update:show", value);
  if (!value) emit("close");
}
</script>

<style scoped lang="scss">
.lyric-settings { display: grid; gap: 16px; min-width: 0; }
.settings-panels { height: min(460px, calc(100vh - 260px)); min-height: 100px; overflow-y: auto; padding-right: 4px; container-type: inline-size; }
</style>
