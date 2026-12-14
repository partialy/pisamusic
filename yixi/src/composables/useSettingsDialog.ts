import { ref } from "vue";
import { useActionDialogs } from "@/action/actionDialogs";
import { resolveSettingGroup, type LyricScene, type SettingGroup } from "@/settings/registry";
import { useCommonStore } from "@/store/commonStore";

export type OpenSettingsOptions = {
  group?: SettingGroup;
  anchor?: string;
  scene?: LyricScene;
  autoCheckUpdate?: string;
  feedback?: string;
};

export function createSettingsDialogState() {
  const { settingsVisible } = useActionDialogs();
  const activeGroup = ref<SettingGroup>("account");
  const pendingAnchor = ref<string | null>(null);
  const pendingScene = ref<LyricScene | null>(null);
  const pendingAutoCheckUpdate = ref<string | null>(null);
  const pendingFeedback = ref<string | null>(null);
  const generation = ref(0);

  function openSettingsDialog(options: OpenSettingsOptions = {}) {
    useCommonStore().hidePlayer();
    if (options.group) {
      activeGroup.value = resolveSettingGroup(options.group, "account");
    } else if (!settingsVisible.value) {
      activeGroup.value = "account";
    }
    pendingAnchor.value = options.anchor?.trim() ? options.anchor.trim() : null;
    pendingScene.value = options.scene ?? null;
    pendingAutoCheckUpdate.value = options.autoCheckUpdate?.trim() ? options.autoCheckUpdate.trim() : null;
    pendingFeedback.value = options.feedback?.trim() ? options.feedback.trim() : null;
    generation.value++;
    settingsVisible.value = true;
  }

  function closeSettingsDialog() {
    settingsVisible.value = false;
  }

  function consumePendingNavigation() {
    const payload = {
      anchor: pendingAnchor.value,
      scene: pendingScene.value,
    };
    pendingAnchor.value = null;
    pendingScene.value = null;
    return payload;
  }

  function consumePendingAutoCheckUpdate(): string | null {
    const value = pendingAutoCheckUpdate.value;
    pendingAutoCheckUpdate.value = null;
    return value;
  }

  function consumePendingFeedback(): string | null {
    const value = pendingFeedback.value;
    pendingFeedback.value = null;
    return value;
  }

  return {
    settingsVisible,
    activeGroup,
    pendingAnchor,
    pendingScene,
    pendingAutoCheckUpdate,
    pendingFeedback,
    generation,
    openSettingsDialog,
    closeSettingsDialog,
    consumePendingNavigation,
    consumePendingAutoCheckUpdate,
    consumePendingFeedback,
  };
}

const sharedSettingsDialog = createSettingsDialogState();

export function useSettingsDialog() {
  return sharedSettingsDialog;
}
