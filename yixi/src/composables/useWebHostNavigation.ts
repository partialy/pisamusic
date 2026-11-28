import { readonly, ref } from "vue";

type WebHostBackHandler = () => Promise<boolean> | boolean;

const webHostCanGoBack = ref(false);
let activeBackHandler: WebHostBackHandler | null = null;

export function setWebHostCanGoBack(canGoBack: boolean) {
  webHostCanGoBack.value = Boolean(canGoBack);
}

export function registerWebHostBackHandler(handler: WebHostBackHandler): () => void {
  activeBackHandler = handler;
  return () => {
    if (activeBackHandler === handler) {
      activeBackHandler = null;
    }
    webHostCanGoBack.value = false;
  };
}

export async function tryWebHostNavigateBack(): Promise<boolean> {
  if (!activeBackHandler) return false;
  try {
    return Boolean(await activeBackHandler());
  } catch {
    return false;
  }
}

export function useWebHostCanGoBack() {
  return readonly(webHostCanGoBack);
}
