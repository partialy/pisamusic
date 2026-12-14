<template>
  <section class="kl-account-panel">
    <div class="header">
      <div><strong>KL 账号</strong><p>{{ accounts.length ? '已保存 '+accounts.length+' 个账号' : '未登录' }}</p></div>
      <n-space :size="6">
        <n-button size="small" @click="openLogin()">添加账号</n-button>
        <n-button size="small" @click="importShow=true">从 KLAUTO 导入</n-button>
      </n-space>
    </div>
    <div v-for="account in accounts" :key="account.userid" class="account">
      <div><strong>{{ account.nickname || 'KL 账号' }}</strong><p>UID {{ account.userid }}{{ account.expired ? ' · 已过期' : '' }}</p></div>
      <n-space :size="6">
        <n-button size="small" @click="openLogin(account.userid)">重新登录</n-button>
        <n-popconfirm @positive-click="remove(account.userid)">
          <template #trigger><n-button size="small" type="error" secondary>退出</n-button></template>
          仅删除三方账号副本，不影响 KLAUTO。
        </n-popconfirm>
      </n-space>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <ConceptVipLoginModal :show="loginShow" :target="target" scope="personal" @close="loginShow=false" @completed="loginCompleted" />
    <KlImportModal :show="importShow" scope="personal" @close="importShow=false" @imported="refresh" />
  </section>
</template>
<script setup lang="ts">
import {onActivated,onMounted,ref} from "vue";
import {NButton,NPopconfirm,NSpace} from "naive-ui";
import electronAPI from "@/utils/electron";
import ConceptVipLoginModal from "@/views/conceptVip/ConceptVipLoginModal.vue";
import KlImportModal from "@/views/conceptVip/KlImportModal.vue";
import type {ConceptVipAccountView} from "@/types/conceptVip";
const accounts=ref<ConceptVipAccountView[]>([]),loginShow=ref(false),importShow=ref(false),target=ref<string>(),error=ref("");
async function refresh(){try{accounts.value=await electronAPI.conceptVipList("personal");error.value="";}catch{error.value="无法读取 KL 账号";}}
function openLogin(uid?:string){target.value=uid;loginShow.value=true;}
function loginCompleted(){loginShow.value=false;void refresh();}
async function remove(uid:string){try{accounts.value=await electronAPI.conceptVipRemove(uid,"personal");}catch{error.value="退出失败";}}
onMounted(refresh);onActivated(refresh);
</script>
<style scoped>
.kl-account-panel{padding:12px;border:1px solid var(--border-default);border-radius:var(--radius-control);}
.header,.account{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;}
.account{padding-top:10px;margin-top:10px;border-top:1px solid var(--border-default);}
.kl-account-panel p{font-size:12px;color:var(--text-secondary);margin:4px 0;}
</style>
