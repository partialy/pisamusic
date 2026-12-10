import fs from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import { createDatabase, readDatabaseConfig } from "../db/core/createDatabase";
import { getAppDb } from "../db/appDb";
import type { DbClient } from "../db/core/types";
import { prepareDatabaseSchema } from "../db/schema/runner";
import { markTransferReady, readInstallation } from "../db/installationStore";
import { enterMaintenance, exitMaintenance, readOperationState } from "./maintenance";
import { activeTask, getTask, newTask, saveTask, type MigrationTask } from "./migrationTasks";
import { safeError } from "./mysqlTarget";
import { createSnapshot, getSnapshot, hashFile, inspectSqlite, sourcePath, type Source, type SourceTable } from "./sqliteSnapshots";
import { resourcePath } from "./stateStore";
import { snapshotDatabase } from "./databaseSnapshot";
import { standbyConfig, configIdentity, inspectTarget, redactedTarget, targetExists } from "./databaseTarget";
import { archiveLegacyTables, ensureSqliteArchives, replaceFromSnapshot, validateCopySource } from "./databaseCopy";

export interface Preflight { passed:boolean; checks:Array<{name:string;ok:boolean;detail:string}>; tables:SourceTable[]; totalRows:number; target?:ReturnType<typeof redactedTarget> }
export interface MigrationOptions { mode?:"sync"|"switch"; confirmOverwrite?:boolean }
export async function preflight(source:Source,_retryTaskId?:string):Promise<Preflight>{
  const checks:Preflight["checks"]=[];let tables:SourceTable[]=[];let target:DbClient|undefined;let targetInfo:Preflight["target"];
  try{
    if(source.sourceType==="server"&&readDatabaseConfig().type==="MYSQL"){
      const {catalog}=await import("./databaseSnapshot.js");
      tables=(await catalog(getAppDb())).map(t=>({name:t.name,count:t.count,columns:t.columns,primaryKey:t.primaryKey}));
    }else tables=inspectSqlite(sourcePath(source));
    validateCopySource(tables);checks.push({name:"源库结构",ok:true,detail:`${tables.length} 张表，未识别非空数据禁止静默丢弃`});
    if(source.sourceType!=="server"||readDatabaseConfig().type==="SQLITE"){
      const db=new DatabaseSync(sourcePath(source),{readOnly:true});
      try{
        if(tables.some(t=>t.name==="app_installation")){
          const marker=db.prepare("SELECT transfer_status FROM app_installation WHERE id=1").get();
          if(marker?.transfer_status!=="ready")throw new Error("来源含未完成复制标记，禁止使用半成品");
        }
      }finally{db.close();}
    }else if((await readInstallation())?.transfer_status!=="ready")throw new Error("当前源库有未完成复制标记");
  }catch(error){checks.push({name:"源库检查",ok:false,detail:safeError(error)});}
  try{
    const config=standbyConfig();targetInfo=redactedTarget(config);
    if(source.sourceType!=="server"&&config.type==="SQLITE")throw new Error("外部 SQLite 文件只能导入 MySQL，禁止覆盖当前运行库");
    if(targetExists(config)){target=await createDatabase(config);await inspectTarget(target);}
    checks.push({name:"目标库",ok:true,detail:"目标已有数据将先备份再完整替换，目标须停止其他服务写入"});
  }catch(error){checks.push({name:"目标库检查",ok:false,detail:safeError(error)});}
  finally{await target?.close();}
  return {passed:checks.every(c=>c.ok),checks,tables,totalRows:tables.filter(t=>t.name!=="schema_migrations").reduce((n,t)=>n+t.count,0),target:targetInfo};
}
export function startMigration(source:Source,_retryTaskId?:string,options:MigrationOptions={}):MigrationTask{
  if(activeTask())throw new Error("已有复制任务正在运行");
  if(options.confirmOverwrite!==true)throw new Error("需明确确认目标已停止写入并允许完整覆盖");
  if(options.mode!=="sync"&&options.mode!=="switch")throw new Error("请选择同步副本或准备切库");
  const identity=configIdentity(standbyConfig());
  const task=newTask(source);task.mode=options.mode;task.sourceDialect=readDatabaseConfig().type==="MYSQL"?"mysql":"sqlite";
  task.targetDialect=task.sourceDialect==="mysql"?"sqlite":"mysql";task.targetFingerprint=identity;
  saveTask(task);
  void runMigration(task).catch(error=>{task.targetUsable=false;task.error=safeError(error);saveTask(task,"FAILED","复制失败，保留源库、目标备份与维护状态；确认任务停止后可恢复源库");});
  return task;
}
async function runMigration(task:MigrationTask):Promise<void>{
  const check=await preflight(task.source);if(!check.passed)throw new Error("预检查未通过："+check.checks.filter(c=>!c.ok).map(c=>c.detail).join("；"));
  saveTask(task,"QUIESCING","进入维护并排空业务写入");await enterMaintenance(task.id);
  saveTask(task,"SNAPSHOTTING","备份源库与目标库，备份失败不覆盖");
  const snapshot=await createSnapshot(task.source);task.snapshotId=snapshot.id;task.sourceSha256=snapshot.sha256;saveTask(task);
  const work=resourcePath("working",task.id,".db");fs.mkdirSync(path.dirname(work),{recursive:true});
  let source:DatabaseSync|undefined,target:DbClient|undefined;
  try{
    const config=standbyConfig();if(configIdentity(config)!==task.targetFingerprint)throw new Error("任务执行期间目标配置已改变");
    target=await createDatabase(config);await inspectTarget(target);
    const backup=await snapshotDatabase(target);task.targetBackupId=backup.id;saveTask(task);
    fs.copyFileSync(sourcePath({sourceType:"snapshot",sourceId:snapshot.id}),work);
    source=new DatabaseSync(work);archiveLegacyTables(source);
    saveTask(task,"INITIALIZING","准备目标表结构与复制中断标记");
    await prepareDatabaseSchema(target,task.id);await ensureSqliteArchives(target);
    saveTask(task,"IMPORTING","以源库为准完整替换目标业务数据");
    await replaceFromSnapshot(source,target,task);
    if(await hashFile(sourcePath({sourceType:"snapshot",sourceId:snapshot.id}))!==snapshot.sha256)throw new Error("源备份摘要变化，保持目标不可切换");
    await markTransferReady(target);task.targetUsable=true;
    if(task.mode==="switch")saveTask(task,"READY_TO_SWITCH","目标全量校验通过，保持维护；修改 DB_TYPE 后重启");
    else{await exitMaintenance();saveTask(task,"COMPLETED","副本同步完成，源库恢复；源库后续写入会使副本过时");}
  }finally{source?.close();await target?.close();if(fs.existsSync(work))fs.unlinkSync(work);}
}
export async function cancelMaintenance():Promise<void>{
  if(activeTask())throw new Error("复制任务仍在运行，不能退出维护");
  await getAppDb().queryOne("SELECT 1 AS readable");
  if((await readInstallation())?.transfer_status!=="ready")throw new Error("当前库是未完成复制的目标，不能恢复业务");
  const state=readOperationState();await exitMaintenance();
  if(state.taskId){const task=getTask(state.taskId);saveTask(task,task.status,"管理员确认复制已停止，恢复源库业务；切库前必须重新同步");}
}

/** 离线恢复：先停止目标服务，不要求本机旧迁移完成记录。 */
export async function restoreTargetBackup(snapshotId:string,confirm:boolean):Promise<void>{
  if(!confirm||activeTask())throw new Error("请确认停止目标服务且无复制任务运行");
  const backup=getSnapshot(snapshotId),file=sourcePath({sourceType:"snapshot",sourceId:snapshotId});
  if(await hashFile(file)!==backup.sha256)throw new Error("备份摘要不匹配，禁止恢复");
  const source=new DatabaseSync(file,{readOnly:true});let target:DbClient|undefined;
  try{
    // 先独立确认备份可恢复，再连接目标；备份里的半成品绝不能因恢复操作升级为 ready。
    const { MYSQL_TABLES, SCHEMA_VERSION } = await import("../db/schema/runner.js");
    const { fileMigrationTableNames } = await import("../db/schema/fileMigrations.js");
    const { contributionTableNames } = await import("../db/schema/contributionSchema.js");
    const { clientLogTableNames } = await import("../db/schema/clientLogsSchema.js");
    const { playerThemeTables } = await import("../db/schema/playerThemeSchema.js");
    const playerThemeTableNames = playerThemeTables.map(table => table.name);
    const { BACKUP_MANIFEST } = await import("./databaseSnapshot.js");
    const tables = inspectSqlite(file).filter(table=>table.name!==BACKUP_MANIFEST);
    validateCopySource(tables);
    const names = new Set(tables.map(table=>table.name));
    if (tables.length) {
      const missing = MYSQL_TABLES.filter(table=>![...fileMigrationTableNames,...contributionTableNames,...clientLogTableNames,...playerThemeTableNames,"download_source_match_cache","user_device_audit_logs","device_account_history","device_download_identities","device_verified_instances","device_proof_consumed","device_instance_batches","device_instance_accounts","device_legacy_batch_assignments","device_legacy_batch_operations","device_group_reviews","device_group_operations","user_benefit_grant_batches","user_benefit_grant_records","song_download_extra_log_meta","playback_source_traces","storage_upload_sessions","cloud_music_deletions","music_link_logs","user_device_relations","device_registration_history","verification_rate_limit_events","auth_guard_locks","auth_verification_challenges","faq_items","song_playback_usage","song_playback_reservations","scheduled_tasks","scheduled_task_runs","link_probe_sessions","music_source_credentials","music_source_credential_logs","site_page_view_records","playlist_cover_resources","playlist_cover_refs","song_download_quota_states","song_download_batches","song_download_records","song_download_vip_tiers","song_download_extra_logs","redemption_codes","redemption_logs","sidebar_menu_config","sidebar_menu_icon_uploads","discover_native_config","discover_image_uploads","user_permissions","user_checkin_states","user_checkin_logs","music_link_cache","music_link_cache_stats","music_download_plans","music_link_cache_stats_hourly"].includes(table.name)&&!names.has(table.name));
      if (missing.length) throw new Error(`备份业务结构不完整，禁止恢复：${missing.map(table=>table.name).join(",")}`);
      let version: number | undefined;
      if (names.has("schema_migrations")) {
        const ledger = source.prepare("SELECT version,status FROM schema_migrations ORDER BY version DESC LIMIT 1").get();
        version = Number(ledger?.version);
        if (!ledger || ledger.status!=="applied" || ![1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version)) throw new Error("备份 Schema 账本未完成或版本不支持，禁止恢复");
      }
      if (names.has("app_installation")) {
        const markers = source.prepare("SELECT id,transfer_status FROM app_installation").all();
        if (markers.length!==1 || Number(markers[0]?.id)!==1 || markers[0]?.transfer_status!=="ready") throw new Error("备份包含未完成复制或缺失安装标记，禁止恢复");
        if (![2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!)) throw new Error("带安装标记的备份缺少当前完整 Schema 账本，禁止恢复");
      } else if ((version ?? 0)>=20) throw new Error("v20 及以上版本备份缺失安装标记，禁止恢复");
      if ([3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!) && !names.has("site_page_view_records")) throw new Error("v3 及以上备份缺少 PV 事件表，禁止恢复");
      if ([5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!) && (!names.has("playlist_cover_resources") || !names.has("playlist_cover_refs"))) throw new Error("v5 及以上备份缺少封面资源表，禁止恢复");
      if ([6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!) && (!names.has("song_download_quota_states") || !names.has("song_download_batches") || !names.has("song_download_records"))) throw new Error("v6 及以上备份缺少歌曲下载统计与配额表，禁止恢复");
      if ([8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!) && (!names.has("sidebar_menu_config") || !names.has("sidebar_menu_icon_uploads"))) throw new Error("v8 及以上备份缺少侧栏菜单配置表，禁止恢复");
      if ([9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!)) {
        const announcementColumns = tables.find((table) => table.name === "announcements")?.columns ?? [];
        if (!["announcement_version", "delivery_json"].every((column) => announcementColumns.includes(column))) {
          throw new Error("v9 及以上备份缺少公告投放字段，禁止恢复");
        }
      }
      if ([10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!) && (!names.has("song_download_vip_tiers") || !names.has("song_download_extra_logs") || !names.has("redemption_codes") || !names.has("redemption_logs"))) {
        throw new Error("v10 及以上备份缺少下载等级、额外次数或兑换码表，禁止恢复");
      }
      if ([11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,SCHEMA_VERSION].includes(version!) && !names.has("user_permissions")) {
        throw new Error("v11 及以上备份缺少用户权限表，禁止恢复");
      }
      if ((version ?? 0) >= 12 && (!names.has("user_checkin_states") || !names.has("user_checkin_logs"))) {
        throw new Error("v12 备份缺少签到状态或记录表，禁止恢复");
      }
      if ((version ?? 0) >= 13 && !names.has("music_link_cache")) throw new Error("v13 备份缺少取链缓存表，禁止恢复");
      if ((version ?? 0) >= 14 && !names.has("music_link_cache_stats")) throw new Error("v14 备份缺少取链缓存统计表，禁止恢复");
      if ((version ?? 0) >= 15 && !names.has("music_download_plans")) throw new Error("v15 备份缺少下载授权表，禁止恢复");
      if ((version ?? 0) >= 17 && !names.has("music_link_cache_stats_hourly")) throw new Error("v17 备份缺少取链缓存小时统计表，禁止恢复");
      if ((version ?? 0) >= 18 && (!names.has("music_source_credentials") || !names.has("music_source_credential_logs"))) throw new Error("v18 备份缺少音源凭据表，禁止恢复");
      if ((version ?? 0) >= 19 && (!names.has("scheduled_tasks") || !names.has("scheduled_task_runs") || !names.has("link_probe_sessions"))) throw new Error("v19 备份缺少定时任务结构，禁止恢复");
      if ((version ?? 0) >= 20 && (!names.has("song_playback_usage") || !names.has("song_playback_reservations"))) throw new Error("v20 备份缺少游客播放配额表，禁止恢复");
      if ((version ?? 0) >= 21 && !names.has("faq_items")) throw new Error("v21 备份缺少常见问题表，禁止恢复");
      if ((version ?? 0) >= 25 && (!names.has("storage_upload_sessions") || !names.has("cloud_music_deletions"))) throw new Error("v25 备份缺少对象存储会话或删除账本，禁止恢复");
      if ((version ?? 0) >= 23 && !names.has("music_link_logs")) throw new Error("v23 备份缺少取链日志表，禁止恢复");
      if ((version ?? 0) >= 22 && !["user_device_relations","device_registration_history","verification_rate_limit_events","auth_guard_locks","auth_verification_challenges"].every(name=>names.has(name))) throw new Error("v22 备份缺少账号防刷表，禁止恢复");
      if ((version ?? 0) >= 26 && !fileMigrationTableNames.every(name => names.has(name))) throw new Error("v26 备份缺少文件迁移账本，禁止恢复");
      if ((version ?? 0) >= 27 && !["source_deleted_at", "source_deleted_by"].every(name => tables.find(table => table.name === "file_migration_items")?.columns.includes(name))) throw new Error("v27 备份缺少文件迁移审计字段，禁止恢复");
      if ((version ?? 0) >= 28 && !["display_name", "account_status"].every(name => tables.find(table => table.name === "users")?.columns.includes(name))) throw new Error("v28 备份缺少用户资料字段，禁止恢复");
      if ((version ?? 0) >= 29 && !["username_change_day", "username_change_count"].every(name => tables.find(table => table.name === "users")?.columns.includes(name))) throw new Error("v29 备份缺少登录名修改计数字段，禁止恢复");
      if ((version ?? 0) >= 30 && (!names.has("discover_native_config") || !names.has("discover_image_uploads"))) throw new Error("v30 备份缺少发现页原生配置表，禁止恢复");
      if ((version ?? 0) >= 31 && !contributionTableNames.every(name => names.has(name))) {
        throw new Error("v31 备份缺少投稿与贡献奖励表，禁止恢复");
      }
      if ((version ?? 0) >= 32 && !names.has("playback_source_traces")) {
        throw new Error("v32 备份缺少换源流程追踪表，禁止恢复");
      }
      if ((version ?? 0) >= 33 && !clientLogTableNames.every(name => names.has(name))) {
        throw new Error("v33 备份缺少客户端诊断日志表，禁止恢复");
      }
      if ((version ?? 0) >= 34 && !playerThemeTableNames.every(name => names.has(name))) {
        throw new Error("v34 备份缺少播放器在线主题表，禁止恢复");
      }
      if ((version ?? 0) >= 35 && !names.has("song_download_extra_log_meta")) throw new Error("v35 备份缺少永久次数流水元数据，禁止恢复");
      if ((version ?? 0) >= 36 && (!names.has("user_benefit_grant_batches") || !names.has("user_benefit_grant_records"))) throw new Error("v36 备份缺少权益发放账本，禁止恢复");
      if ((version ?? 0) >= 38 && (!names.has("user_device_audit_logs")||!names.has("device_account_history")||!names.has("device_download_identities")||!names.has("device_verified_instances")||!names.has("device_proof_consumed")||!names.has("device_instance_batches")||!names.has("device_instance_accounts")||!names.has("device_legacy_batch_assignments")||!names.has("device_legacy_batch_operations")||!names.has("device_group_reviews")||!names.has("device_group_operations"))) throw new Error("v38 备份缺少设备审计日志，禁止恢复");
      // 无标记的旧备份仅兼容完整业务结构，账本可缺省或为已应用 v1；归档容器允许补空。
    }
    target=await createDatabase(standbyConfig());await inspectTarget(target);await prepareDatabaseSchema(target,"backup-restore");await ensureSqliteArchives(target);
    const task=newTask({sourceType:"snapshot",sourceId:snapshotId});
    try{await replaceFromSnapshot(source,target,task);await markTransferReady(target);task.targetUsable=true;saveTask(task,"COMPLETED","目标备份恢复并校验成功");}
    catch(error){task.error=safeError(error);saveTask(task,"FAILED","恢复失败，目标保持不可切换");throw error;}
  }finally{source.close();await target?.close();}
}
