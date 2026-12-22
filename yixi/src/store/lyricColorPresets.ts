import { defineStore } from "pinia";
import { normalizePresets, PRESET_KEY, PRESET_LIMIT, type ColorPreset } from "@/settings/lyricColorPresets";
import electronAPI from "@/utils/electron";
let loading: Promise<void> | undefined;
export const useLyricColorPresetsStore = defineStore("lyricColorPresets", {
  state: () => ({ items: [] as ColorPreset[], loaded: false, saving: false }),
  actions: {
    async loadPresets() {
      if (this.loaded) return;
      if (!loading) loading = (async () => {
        const record = await electronAPI.getSetting<unknown>(PRESET_KEY);
        if (record && record.version !== 1) throw new Error("不支持的预设版本");
        this.items = normalizePresets(record?.value); this.loaded = true;
      })().finally(() => { loading = undefined; });
      await loading;
    },
    async save(items: ColorPreset[]) {
      if (!this.loaded || this.saving) throw new Error("预设正在读取或保存");
      if (items.length > PRESET_LIMIT) throw new Error("最多保存 100 套预设");
      const next = normalizePresets(items);
      if (next.length !== items.length) throw new Error("预设数据无效");
      this.saving = true;
      try {
        const saved = await electronAPI.setSetting(PRESET_KEY, next, 1);
        if (!saved) throw new Error("保存配色预设失败");
        this.items = next;
      } finally { this.saving = false; }
    },
  },
});
