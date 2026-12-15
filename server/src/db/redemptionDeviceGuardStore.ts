import { configManager } from "../config/configManager";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import type { DbTransaction } from "./core/types";

export async function assertRedemptionDeviceAllowedInTx(
  tx: DbTransaction,
  params: {
    codeId: string;
    maxUses: number;
    userId: string;
    deviceIdentity?: DeviceMessageIdentity | null;
  },
): Promise<void> {
  if (params.maxUses <= 1 || !configManager.get("auth.redemptionSameDeviceOnce", true)) {
    return;
  }

  const instanceMatch = params.deviceIdentity?.instanceId
    ? await tx.queryOne<{ id: string }>(
        `SELECT rl.id
         FROM redemption_logs rl
         INNER JOIN device_instance_accounts dia ON dia.user_id = rl.user_id
         WHERE rl.code_id = ? AND rl.user_id <> ?
           AND (
             dia.instance_id = ?
             OR dia.instance_id IN (SELECT instance_id FROM device_instance_accounts WHERE user_id = ?)
           )
         LIMIT 1`,
        [params.codeId, params.userId, params.deviceIdentity.instanceId, params.userId],
      )
    : await tx.queryOne<{ id: string }>(
        `SELECT rl.id
         FROM redemption_logs rl
         INNER JOIN device_instance_accounts other_dia ON other_dia.user_id = rl.user_id
         INNER JOIN device_instance_accounts cur_dia ON cur_dia.instance_id = other_dia.instance_id
         WHERE rl.code_id = ? AND rl.user_id <> ? AND cur_dia.user_id = ?
         LIMIT 1`,
        [params.codeId, params.userId, params.userId],
      );

  if (instanceMatch) {
    throw new Error("当前设备已有其他账号兑换过该兑换码");
  }

  const relationByRequest = params.deviceIdentity
    ? await tx.queryOne<{ id: string }>(
        `SELECT rl.id
         FROM redemption_logs rl
         INNER JOIN user_device_relations other_rel ON other_rel.user_id = rl.user_id
         LEFT JOIN device_group_reviews dgr
           ON dgr.device_kind = other_rel.device_kind AND dgr.fingerprint = other_rel.fingerprint
         LEFT JOIN device_info di
           ON other_rel.device_kind = 'android' AND di.fingerprint = other_rel.fingerprint
         WHERE rl.code_id = ? AND rl.user_id <> ?
           AND other_rel.device_kind = ? AND other_rel.fingerprint = ?
           AND COALESCE(dgr.requires_review, 0) = 0
           AND (di.extra_info IS NULL OR di.extra_info NOT LIKE '%"legacy_placeholder"%')
         LIMIT 1`,
        [params.codeId, params.userId, params.deviceIdentity.kind, params.deviceIdentity.fingerprint],
      )
    : null;

  if (relationByRequest) {
    throw new Error("当前设备已有其他账号兑换过该兑换码");
  }

  const relationByHistory = await tx.queryOne<{ id: string }>(
    `SELECT rl.id
     FROM redemption_logs rl
     INNER JOIN user_device_relations other_rel ON other_rel.user_id = rl.user_id
     INNER JOIN user_device_relations cur_rel
       ON cur_rel.device_kind = other_rel.device_kind AND cur_rel.fingerprint = other_rel.fingerprint
     LEFT JOIN device_group_reviews dgr
       ON dgr.device_kind = other_rel.device_kind AND dgr.fingerprint = other_rel.fingerprint
     LEFT JOIN device_info di
       ON other_rel.device_kind = 'android' AND di.fingerprint = other_rel.fingerprint
     WHERE rl.code_id = ? AND rl.user_id <> ? AND cur_rel.user_id = ?
       AND COALESCE(dgr.requires_review, 0) = 0
       AND (di.extra_info IS NULL OR di.extra_info NOT LIKE '%"legacy_placeholder"%')
     LIMIT 1`,
    [params.codeId, params.userId, params.userId],
  );

  if (relationByHistory) {
    throw new Error("当前设备已有其他账号兑换过该兑换码");
  }
}
