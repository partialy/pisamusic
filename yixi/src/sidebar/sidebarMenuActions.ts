import type { Router } from "vue-router";
import type { PublicSidebarMenuItem } from "@/types/sidebarMenu";
import { useSidebarMenuStore } from "@/store/sidebarMenu";
import { parseBinding, selectAction } from "@/action/protocol";
import { executeDesktopAction } from "@/action/desktopDispatcher";

export async function executeSidebarMenuItem(item: PublicSidebarMenuItem, router: Router) {
  const sidebarMenuStore = useSidebarMenuStore();
  sidebarMenuStore.markItemClicked(item);
  try{
    const result=await executeDesktopAction(selectAction(parseBinding(item.action),"desktop"),router,{menuKey:`dynamic:${item.id}`});
    if(!result.success)window.$message?.error("无法执行该操作");
  }catch{window.$message?.error("无法执行该操作");}
}
