import { ref } from "vue";

const sleepTimerVisible=ref(false);
const linkImportVisible=ref(false);
const themeVisible=ref(false);

/** Existing mounted Header/SleepTimerEntry own the dialogs. */
export function useActionDialogs(){
  return {sleepTimerVisible,linkImportVisible,themeVisible,
    openSleepTimer:()=>{sleepTimerVisible.value=true;},
    openLinkImport:()=>{linkImportVisible.value=true;},
    openTheme:()=>{themeVisible.value=true;}
  };
}
