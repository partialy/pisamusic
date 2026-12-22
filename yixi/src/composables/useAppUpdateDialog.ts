import { ref } from "vue";

export type AppUpdaterModalState = Awaited<ReturnType<ElectronIpc["getUpdaterState"]>>;

const visible = ref(false);
const currentState = ref<AppUpdaterModalState | null>(null);

export function useAppUpdateDialog() {
  function openUpdateModal(nextState: AppUpdaterModalState) {
    currentState.value = nextState;
    visible.value = true;
  }

  function syncUpdateModalState(nextState: AppUpdaterModalState) {
    if (visible.value || currentState.value) {
      currentState.value = nextState;
    }
  }

  function closeUpdateModal(force = false) {
    if (!force && currentState.value?.forceUpdate) return;
    visible.value = false;
  }

  return {
    updateModalVisible: visible,
    updateModalState: currentState,
    openUpdateModal,
    syncUpdateModalState,
    closeUpdateModal,
  };
}
