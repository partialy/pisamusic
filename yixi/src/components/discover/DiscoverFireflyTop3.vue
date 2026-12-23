<template>
  <section v-if="board?.enabled !== false" class="firefly">
    <header><strong>萤火贡献榜 · 前三名</strong><n-button size="small" secondary @click="router.push('/credential-contribution')">萤火中心 ›</n-button></header>
    <p v-if="loading">正在加载贡献榜…</p>
    <p v-else-if="error">贡献榜加载失败 <n-button size="small" @click="load">重试</n-button></p>
    <p v-else-if="!board">当前服务端暂不支持公开贡献榜，可进入萤火中心查看。</p>
    <p v-else-if="!board.list.length">暂无贡献榜记录</p>
    <div v-else class="top">
      <div v-for="row in board.list.filter(row => row.rank <= 3)" :key="row.rank" class="rank">
        <span class="number">#{{ row.rank }}</span>
        <div class="rank-avatar"><FireflyRankAvatar :src="row.avatarUrl" /></div>
        <div class="name"><strong>{{ row.displayName }}{{ row.isSelf ? "（我）" : "" }}</strong><small v-if="row.levelName">{{ row.levelName }}</small></div>
        <span>{{ row.rewardDisplay }} 次</span>
      </div>
    </div>
    <div v-if="user.isLogin && board?.selfSummary" class="self">
      <span>我的排名：{{ board.selfSummary.rank ?? "未上榜" }}</span>
      <span>已获得 {{ board.selfSummary.totalDownloadsEarned }} 次</span>
      <span v-if="board.selfSummary.gapToTop3 != null">距前三还差 {{ board.selfSummary.gapToTop3 }} 次</span>
    </div>
    <p v-else-if="!user.isLogin && board">登录后查看本人贡献与排名。</p>
  </section>
</template>
<script setup lang="ts">
import {ref,watch,onBeforeUnmount} from "vue";
import {NButton} from "naive-ui";
import FireflyRankAvatar from "@/components/user/FireflyRankAvatar.vue";
import {useRouter} from "vue-router";
import {useUserStore} from "@/store";
import type {ContributionLeaderboard} from "@/types/credentialContribution";
import electronAPI from "@/utils/electron";
const props = defineProps<{refreshKey:number}>();
const router=useRouter(), user=useUserStore();
const board=ref<ContributionLeaderboard|null>(null), loading=ref(false), error=ref(false);
let generation=0;
async function load(){
  const ticket=++generation;
  board.value=null; loading.value=true; error.value=false;
  try {
    const data=await electronAPI.discoverContributionLeaderboard();
    if(ticket===generation) board.value=data;
  } catch {if(ticket===generation) error.value=true;}
  finally {if(ticket===generation) loading.value=false;}
}
watch(()=>[user.isLogin,user.userInfo?.id,props.refreshKey],()=>void load(),{immediate:true,flush:"sync"});
onBeforeUnmount(()=>{generation++;});
</script>
<style scoped>
.firefly{display:flex;flex-direction:column;gap:12px;padding:16px;border:1px solid var(--border-subtle);border-radius:var(--radius-control);background:var(--surface-card);color:var(--text-primary)}
header,.rank,.self{display:flex;align-items:center;gap:10px;justify-content:space-between}
.top{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,220px),1fr));gap:8px}
.rank{padding:8px;border:1px solid var(--border-subtle);border-radius:var(--radius-control)}
.rank-avatar{width:32px;height:32px;flex:none}
.number{font-weight:700;color:var(--text-accent)}
.name{min-width:0;flex:1;display:flex;flex-direction:column}
.name strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.self{flex-wrap:wrap;padding-top:10px;border-top:1px solid var(--border-subtle)}
p,small{margin:0;color:var(--text-secondary);font-size:12px}
</style>
