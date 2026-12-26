<template>
  <AppModal v-model:show="visible" :title="scope === 'personal' ? '从 KLAUTO 导入' : '从三方账号导入'" :width="420">
    <p class="hint">
      {{
        scope === "personal"
          ? "导入后将整槽覆盖当前 KL 三方账号（不影响 KLAUTO 原账号）。"
          : "复制完整凭据；同 UID 复用已绑定的 DFID，两处仍独立存储。相同 UID 可覆盖，领取计划和记录不变。"
      }}
    </p>
    <n-spin :show="loading">
      <n-empty v-if="!choices.length && !loading" :description="error || '暂无可导入账号'" />
      <div v-for="item in choices" :key="item.userid" class="choice">
        <div><strong>{{ item.nickname || 'KL 账号' }}</strong><p>UID {{ item.userid }}</p></div>
        <n-button size="small" :disabled="busy" @click="pendingImport=item; importConfirmVisible=true">{{ item.targetRevision ? '覆盖' : '导入' }}</n-button>
      </div>
    </n-spin>
    <p v-if="error && choices.length" role="alert" class="hint">{{ error }}</p>
  </AppModal>
  <AppConfirmDialog
    v-model:show="importConfirmVisible"
    :title="pendingImport?.targetRevision ? '覆盖导入' : '导入账号'"
    :content="pendingImport?.targetRevision ? '确认覆盖当前库同 UID 的完整凭据？' : '确认导入当前账号库？'"
    :confirm-type="pendingImport?.targetRevision ? 'error' : 'primary'"
    @confirm="confirmImport"
  />
</template>
<script setup lang="ts">
import {computed,ref,watch} from "vue";
import {NButton,NEmpty,NSpin} from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import electronAPI from "@/utils/electron";
import type {KlImportChoice} from "@/types/conceptVip";
const props=defineProps<{show:boolean;scope:"auto"|"personal"}>();
const emit=defineEmits<{close:[];imported:[]}>();
const visible=computed({get:()=>props.show,set:v=>{if(!v){importConfirmVisible.value=false;pendingImport.value=null;if(!busy.value)emit("close");}}});
const choices=ref<KlImportChoice[]>([]),loading=ref(false),busy=ref(false),error=ref("");
const importConfirmVisible=ref(false),pendingImport=ref<KlImportChoice|null>(null);
function confirmImport(){
  const item=pendingImport.value;
  pendingImport.value=null;
  if(item)void submit(item);
}
let generation=0;
async function load(){
  const gen=++generation;loading.value=true;error.value="";choices.value=[];
  try{const result=await electronAPI.klImportChoices(props.scope);if(gen===generation)choices.value=result;}
  catch{if(gen===generation)error.value="无法读取可导入账号";}
  finally{if(gen===generation)loading.value=false;}
}
async function submit(item:KlImportChoice){
  if(busy.value)return;
  busy.value=true;error.value="";
  try{
    if(!await electronAPI.klImportAccount(props.scope,item.userid,item.sourceRevision,item.targetRevision)){
      error.value="账号已变化，请重新选择";await load();return;
    }
    window.$message?.success("导入成功");emit("imported");emit("close");
  }catch{error.value="导入失败，请检查设备凭据";}
  finally{busy.value=false;}
}
watch(()=>props.show,show=>{if(show)void load();else{generation++;importConfirmVisible.value=false;pendingImport.value=null;}},{immediate:true});
</script>
<style scoped>
.hint{font-size:13px;color:var(--text-secondary);margin:0 0 12px;}
.choice{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 0;border-bottom:1px solid var(--border-default);}
.choice p{font-size:12px;color:var(--text-secondary);margin:4px 0 0;}
</style>
