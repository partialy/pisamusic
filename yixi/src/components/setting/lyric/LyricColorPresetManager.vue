<template>
  <div class="preset-manager" v-bind="$attrs">
    <SettingRow title="歌词配色预设" description="仅保存颜色，不改变字号、动画与其他样式参数。">
      <n-button size="small" @click="restoreDefault">恢复内置配色</n-button>
    </SettingRow>
    <div class="preset-editor">
      <n-input v-model:value="name" placeholder="新预设名称" :maxlength="48" />
      <n-checkbox v-model:checked="common">通用</n-checkbox>
      <n-button size="small" :disabled="!store.loaded || !name.trim() || store.saving" @click="save">保存当前配色</n-button>
    </div>
    <div v-if="error" class="preset-error">{{ error }} <n-button text @click="load">重试</n-button></div>
    <div v-else-if="!store.loaded" class="preset-empty">读取预设中…</div>
    <div v-else-if="!available.length" class="preset-empty">暂无适用预设，保存当前配色即可创建。</div>
    <div v-for="preset in available" :key="preset.id" class="preset-item">
      <div class="preset-colors">
        <span v-for="(color, index) in preset.colors" :key="index" class="swatch" :style="{ backgroundColor: color }" />
      </div>
      <n-input v-if="editing === preset.id" v-model:value="rename" size="small" :maxlength="48" />
      <span v-else class="preset-name">{{ preset.name }} <small>{{ preset.style === "common" ? "通用" : "当前样式" }}</small></span>
      <template v-if="editing === preset.id">
        <n-button size="tiny" :disabled="!rename.trim() || store.saving" @click="renameOne(preset.id)">确定</n-button>
        <n-button size="tiny" @click="editing = ''">取消</n-button>
      </template>
      <template v-else>
        <n-button size="tiny" @click="emit('apply', applyPreset(styleId, preset))">应用</n-button>
        <n-button size="tiny" @click="editing = preset.id; rename = preset.name">重命名</n-button>
        <n-button size="tiny" :disabled="store.saving" @click="askRemove(preset.id)">删除</n-button>
      </template>
    </div>
  </div>
  <AppConfirmDialog
    v-model:show="removeConfirmVisible"
    title="删除配色预设"
    content="确定删除此配色预设？"
    confirm-text="删除"
    cancel-text="取消"
    confirm-type="error"
    @confirm="handleConfirmRemove"
  />
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { NButton, NCheckbox, NInput } from "naive-ui";
import SettingRow from "@/components/setting/SettingRow.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import { useLyricColorPresetsStore } from "@/store/lyricColorPresets";
import { applyPreset, captureColors, colorPatch, createPreset, renamePreset, type ColorStyle } from "@/settings/lyricColorPresets";
defineOptions({ inheritAttrs: false });
const props = defineProps<{ styleId: ColorStyle; config: object; defaults: object }>();
const emit = defineEmits<{ apply: [patch: Record<string, string>] }>();
const store = useLyricColorPresetsStore();
const name = ref(""), common = ref(false), error = ref(""), editing = ref(""), rename = ref("");
const removeConfirmVisible = ref(false), pendingRemoveId = ref("");
const available = computed(() => store.items.filter(item => item.style === "common" || item.style === props.styleId));
const report = (e: unknown) => { error.value = e instanceof Error ? e.message : String(e); };
async function load() { error.value = ""; try { await store.loadPresets(); } catch (e) { report(e); } }
async function save() {
  error.value = "";
  try {
    const preset = createPreset({ id: crypto.randomUUID(), name: name.value, common: common.value, style: props.styleId, config: props.config });
    await store.save([...store.items, preset]); name.value = "";
  } catch (e) { report(e); }
}
async function renameOne(id: string) {
  error.value = "";
  try { await store.save(renamePreset(store.items, id, rename.value)); editing.value = ""; } catch (e) { report(e); }
}
function askRemove(id: string) { pendingRemoveId.value = id; removeConfirmVisible.value = true; }
function handleConfirmRemove() { const id = pendingRemoveId.value; pendingRemoveId.value = ""; if (id) void remove(id); }
async function remove(id: string) { error.value = ""; try { await store.save(store.items.filter(item => item.id !== id)); } catch (e) { report(e); } }
function restoreDefault() { try { emit("apply", colorPatch(props.styleId, captureColors(props.styleId, props.defaults))); } catch (e) { report(e); } }
onMounted(load);
</script>
<style scoped>
.preset-manager { display: grid; gap: 10px; padding: 4px 0 12px; }
.preset-editor, .preset-item { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.preset-editor > :first-child { flex: 1; min-width: 120px; }
.preset-item { padding: 8px 0; border-top: 1px solid var(--border-color, #8883); }
.preset-name { flex: 1; min-width: 90px; overflow-wrap: anywhere; }
.preset-name small, .preset-empty { opacity: .65; font-size: 12px; }
.preset-colors { display: flex; gap: 3px; }
.swatch { width: 16px; height: 16px; border-radius: 4px; border: 1px solid #8885; }
.preset-error { font-size: 12px; color: var(--error-color, #e66); }
</style>
