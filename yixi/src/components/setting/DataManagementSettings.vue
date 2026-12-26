<template>
  <SettingSection title="本地音乐库" description="当前账号或游客范围的收藏和自建歌单；备份不包含登录凭据、音频文件或本地路径。">
    <p v-if="counts">收藏歌曲 {{counts.songs}} 首 · 收藏歌单 {{counts.favoritePlaylists}} 个 · 自建歌单 {{counts.playlists}} 个 · 歌单曲目 {{counts.tracks}} 首</p>
    <n-space>
      <n-button :disabled="busy" @click="exportBackup">导出 JSON 备份</n-button>
      <n-button :disabled="busy" @click="previewBackup">选择备份恢复</n-button>
      <n-button :disabled="busy" @click="load">刷新统计</n-button>
    </n-space>
    <p v-if="error" role="alert">{{error}}</p>
    <div v-if="preview" class="preview-box">
      <h4>恢复预览</h4><p>备份时间：{{new Date(preview.createdAt).toLocaleString()}}</p>
      <p>收藏歌曲 {{preview.songs}} 首 · 收藏歌单 {{preview.favoritePlaylists}} 个 · 自建歌单 {{preview.playlists}} 个 · 歌单曲目 {{preview.tracks}} 首</p>
      <p>增量合并：已有收藏、歌单名称及曲目保留，新增内容加入当前库；登录账号新增关系参与正常同步。</p>
      <n-space><n-button type="primary" :disabled="busy" @click="restore">确认合并恢复</n-button><n-button :disabled="busy" @click="preview=null">取消</n-button></n-space>
    </div>
  </SettingSection>
  <SettingSection title="清空本机音乐库" description="不删除已下载文件或云端数据。清理本机独有内容不可撤销，请先备份；已同步内容可能再次拉取。">
    <n-button type="error" secondary :disabled="busy || !counts" @click="clearConfirmVisible=true">清空本机库</n-button>
  </SettingSection>
  <AppConfirmDialog
    v-model:show="clearConfirmVisible"
    content="确定进入二次清空确认？"
    confirm-text="确认"
    confirm-type="error"
    @confirm="clear"
  />
</template>
<script setup lang="ts">
import {ref,onMounted,onUnmounted} from "vue";
import {NButton,NSpace,useMessage} from "naive-ui";
import SettingSection from "./SettingSection.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import type {LibraryBackupPreview,LibraryBackupCounts} from "@/settings/dataManagementTypes";
import electronAPI from "@/utils/electron";
const message=useMessage(),api=electronAPI,busy=ref(false),error=ref(""),preview=ref<LibraryBackupPreview|null>(null),counts=ref<(LibraryBackupCounts&{identityRevision:number})|null>(null),clearConfirmVisible=ref(false);
let generation=0,stop:(()=>void)|undefined;
async function load(){const g=++generation;try{const next=await api.getLibraryBackupCounts();if(g===generation)counts.value=next;}catch{if(g===generation){counts.value=null;error.value="无法读取本地音乐库统计";}}}
async function run(action:()=>Promise<void>){if(busy.value)return;busy.value=true;error.value="";try{await action();}catch{error.value="操作失败：请确认当前账号、备份格式及文件权限；清理前需要完成同步。";message.error(error.value);}finally{busy.value=false;}}
function exportBackup(){return run(async()=>{if(await api.exportLibraryBackup())message.success("备份已导出");});}
function previewBackup(){return run(async()=>{preview.value=null;const next=await api.previewLibraryBackup();if(next?.identityRevision===counts.value?.identityRevision)preview.value=next;});}
function restore(){return run(async()=>{if(!preview.value)return;const id=preview.value.confirmationId;preview.value=null;const r=await api.restoreLibraryBackup(id);message.success("新增 "+r.songs+" 首收藏、"+r.favoritePlaylists+" 个收藏歌单、"+r.playlists+" 个自建歌单、"+r.tracks+" 首歌单曲目");await load();});}
function clear(){return run(async()=>{if(counts.value&&await api.clearLocalBackupLibrary(counts.value.identityRevision)){preview.value=null;message.success("本机库已清空");await load();}});}
onMounted(()=>{stop=api.onAccountIdentityChanged(()=>{preview.value=null;counts.value=null;void load();});void load();});
onUnmounted(()=>{++generation;stop?.();});
</script>
<style scoped>.preview-box{margin-top:16px;padding:12px;border:1px solid var(--border-default);border-radius:var(--radius-control);background:var(--surface-card);color:var(--text-primary);}p{color:var(--text-secondary);line-height:1.6;}</style>
