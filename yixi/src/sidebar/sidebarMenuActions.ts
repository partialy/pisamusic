import type { Router } from "vue-router";
import type { PublicSidebarMenuItem } from "@/types/sidebarMenu";
import { useSidebarMenuStore } from "@/store/sidebarMenu";
import { parseBinding, selectAction } from "@/action/protocol";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

export async function executeSidebarMenuItem(item: PublicSidebarMenuItem, router: Router) {
  const sidebarMenuStore = useSidebarMenuStore();
  sidebarMenuStore.markItemClicked(item);
  try{
    const result=await executeDesktopAction(selectAction(parseBinding(item.action),"desktop"),router,{menuKey:`dynamic:${item.id}`});
    if (!result.success) window.$message?.error(getUserErrorMessage(result));
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  }
}
