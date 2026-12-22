import type { Router } from "vue-router";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { SETTING_PROTOCOL_MAP } from "../settings/registry";
import { ProtocolError } from "./protocol";

export function supportsSettingTarget(section?: string, item?: string): boolean {
  if (!section || !item) return false;
  return Object.prototype.hasOwnProperty.call(SETTING_PROTOCOL_MAP, `${section}:${item}`);
}

export async function executeSettingAction(
  _router: Router,
  params: { section: string; item: string },
): Promise<void> {
  const target = SETTING_PROTOCOL_MAP[`${params.section}:${params.item}`];
  if (!target) {
    throw new ProtocolError("UNSUPPORTED_PLATFORM", "当前平台不支持该设置项");
  }
  useSettingsDialog().openSettingsDialog({
    group: target.group,
    anchor: target.anchor,
    ...(target.scene ? { scene: target.scene } : {}),
    ...(target.appearanceTab ? { appearanceTab: target.appearanceTab } : {}),
  });
}
