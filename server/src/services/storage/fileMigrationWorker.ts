import {
  claimFileMigration, findReadyMigration, finishFileMigration, releaseFileMigration, renewFileMigration,
  settleFailedMigrationGroup, type FileMigrationItem,
} from "../../db/files/fileMigrationStore";
import { isMaintenanceMode, trackBusinessRequest } from "../../operations/maintenance";
import { autoSwitchMigrationGroup, FileMigrationError, migrationLocation, removeMigrationSource } from "./fileMigrationService";
import { copyMigrationObject, readMigrationStat, removeOldMigrationTemps, sameMigrationStat } from "./storageMigrationTransfer";

let timer: ReturnType<typeof setInterval> | undefined;
let active: Promise<void> | undefined;
let activeController: AbortController | undefined;

async function copyItem(item: FileMigrationItem, controller: AbortController) {
  const heartbeat = setInterval(() => {
    void renewFileMigration(item).then(renewed => {
      if (!renewed) controller.abort();
    }).catch(() => controller.abort());
  }, 25_000);
  const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(60 * 60_000)]);
  try {
    const source = migrationLocation(item, "source");
    const target = migrationLocation(item, "target");
    const stat = await readMigrationStat(source);
    if (!stat || !sameMigrationStat(stat, Number(item.file_size), item.mime_type, item.source_hash)) {
      throw new Error("源对象已变化或不可访问");
    }
    const result = await copyMigrationObject(source, target, stat, signal);
    signal.throwIfAborted();
    await finishFileMigration(item, result);
  } catch (error) {
    if (controller.signal.aborted) {
      await releaseFileMigration(item);
      return;
    }
    const reason = error instanceof Error && !/https?:\/\//i.test(error.message)
      ? error.message : "复制失败，请检查源仓、目标仓权限和网络";
    await finishFileMigration(item, { error: reason });
    return;
  } finally {
    clearInterval(heartbeat);
  }
  if (!controller.signal.aborted) await autoSwitchMigrationGroup(item);
}

async function nextMigrationWork(controller: AbortController) {
  const deleting = await claimFileMigration("delete-source");
  if (deleting) {
    try {
      await removeMigrationSource(deleting, controller.signal);
    } catch (error) {
      const message = controller.signal.aborted ? undefined : error instanceof FileMigrationError
        ? error.message : "删除原仓失败，请核对存储后重试";
      await releaseFileMigration(deleting, message);
    }
    return;
  }
  const ready = await findReadyMigration();
  if (ready) {
    if (!controller.signal.aborted) await autoSwitchMigrationGroup(ready);
    return;
  }
  await settleFailedMigrationGroup();
  const item = await claimFileMigration();
  if (item) await copyItem(item, controller);
}

function tick() {
  if (active || !timer || isMaintenanceMode()) return;
  const release = trackBusinessRequest();
  const controller = new AbortController();
  activeController = controller;
  active = nextMigrationWork(controller)
    .catch(() => console.error("[file-migration] 处理任务失败"))
    .finally(() => { active = undefined; activeController = undefined; release(); });
}

export function startFileMigrationWorker() {
  if (timer) return;
  void removeOldMigrationTemps().catch(() => console.warn("[file-migration] 临时文件回收失败"));
  timer = setInterval(tick, 2000);
  timer.unref();
  tick();
}

export async function stopFileMigrationWorker() {
  clearInterval(timer);
  timer = undefined;
  activeController?.abort();
  await active;
}
