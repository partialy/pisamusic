<template>
  <section class="footprint">
    <header><h2>听歌足迹</h2><n-button secondary @click="router.push('/discover')">返回发现</n-button></header>
    <div v-if="!user.isLogin" class="panel">登录后查看个人听歌足迹。 <n-button type="primary" @click="openAccountLogin()">去登录</n-button></div>
    <template v-else>
      <div class="panel overview">
        <div><span>累计听歌</span><strong>{{ summary ? summary.totalMinutes+' 分钟' : "—" }}</strong></div>
        <div><span>听歌等级</span><strong>{{ summary ? 'Lv.'+summary.level.level : "—" }}</strong></div>
        <div><span>累计曲目</span><strong>{{ insights?.overview.trackCount ?? (source === "all" ? total : null) ?? "—" }} 首</strong></div>
        <div><span>偏爱歌手</span><strong>{{ insights?.overview.topArtist || "—" }}</strong></div>
      </div>
      <header><strong>听歌洞察</strong><div class="controls"><n-button v-for="range in ranges" :key="range" size="small" :type="days===range?'primary':'default'" @click="days=range">{{ range }} 天</n-button><n-button size="small" secondary @click="refresh">刷新</n-button></div></header>
      <div v-if="insightsLoading" class="panel">正在加载洞察…</div>
      <div v-else-if="insightsError" class="panel">{{ insightsError }} <n-button size="small" @click="loadInsights">重试</n-button></div>
      <ListeningInsightsPanel v-else-if="insights" :data="insights" />
      <div v-else class="panel">当前服务端暂不支持洞察统计，仍可查看基础摘要与常听曲目。</div>
      <div class="panel">
        <header><strong>常听曲目 <small v-if="total!=null">共 {{ total }} 首</small></strong>
          <div class="controls">
            <n-select v-model:value="source" size="small" :options="sourceOptions" class="filter" />
            <n-select v-model:value="sort" size="small" :options="sortOptions" class="filter" />
          </div>
        </header>
        <div v-if="trackLoading && !tracks.length" class="empty">正在加载曲目…</div>
        <div v-else-if="!tracks.length && !trackError" class="empty">暂无曲目</div>
        <div v-for="track in tracks" :key="track.source+':'+track.songId" class="track-row">
          <ListeningTrackCover :track="track" />
          <div class="track-name"><strong>{{ track.title || "未知歌曲" }} <span class="source-tag" :title="listeningSourceLabel(track.source)" :style="{ color: getSourceTagColor(track.source) }">{{ getSourceTagLabel(track.source) }}</span></strong><small>{{ track.artist || "未知歌手" }}</small></div>
          <div class="track-meta"><strong>{{ Math.floor(track.listenedMs/60000) }} 分钟</strong><small>{{ track.playCount }} 次播放</small></div>
        </div>
        <div v-if="trackError" class="empty">{{ trackError }} <n-button size="small" @click="loadTracks">重试</n-button></div>
        <n-button v-else-if="hasMore" block secondary :loading="trackLoading" @click="loadTracks">加载更多</n-button>
        <div v-else-if="tracks.length" class="empty">已展示全部曲目</div>
      </div>
    </template>
  </section>
</template>
<script setup lang="ts">
import {ref,watch,onBeforeUnmount} from "vue";
import {NButton,NSelect} from "naive-ui";
import {useRouter} from "vue-router";
import {useUserStore} from "@/store";
import {useAccountLoginDialog} from "@/composables/useAccountLoginDialog";
import { getSourceTagColor, getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";
import {LISTENING_SOURCE_LABELS,listeningSourceLabel,type ListeningInsights,type ListeningSummary,type ListeningTrackStat,type ListeningTrackQuery,type ListeningSource} from "@/types/listening";
import ListeningInsightsPanel from "@/components/discover/ListeningInsightsPanel.vue";
import ListeningTrackCover from "@/components/discover/ListeningTrackCover.vue";
import electronAPI from "@/utils/electron";
defineOptions({name:"ListeningFootprintView"});
const user=useUserStore(), router=useRouter();
const {openAccountLogin}=useAccountLoginDialog();
const ranges=[7,30] as const;
const days=ref<7|30>(7), source=ref<ListeningSource|"all">("all"), sort=ref<NonNullable<ListeningTrackQuery["sort"]>>("listenedMs");
const sourceOptions=[{label:"全部音源",value:"all"},...Object.entries(LISTENING_SOURCE_LABELS).map(([value,label])=>({value,label}))];
const sortOptions=[{label:"听歌时长",value:"listenedMs"},{label:"播放次数",value:"playCount"},{label:"最近播放",value:"lastListenedAt"}];
const insights=ref<ListeningInsights|null>(null), summary=ref<ListeningSummary|null>(null), tracks=ref<ListeningTrackStat[]>([]);
const total=ref<number|null>(null), hasMore=ref(false), insightsLoading=ref(false), trackLoading=ref(false);
const insightsError=ref(""),trackError=ref("");
let insightGeneration=0,trackGeneration=0,offset=0;
async function loadInsights(){
  const ticket=++insightGeneration;
  insights.value=null; summary.value=null; insightsError.value=""; insightsLoading.value=user.isLogin;
  if(!user.isLogin)return;
  try{
    const result=await electronAPI.getListeningInsights(days.value);
    if(ticket!==insightGeneration)return;
    if(result){insights.value=result;summary.value=result.summary;}
    else{
      const basic=await electronAPI.getListeningSummary({forceRefresh:true});
      if(ticket===insightGeneration)summary.value=basic;
    }
  }catch{if(ticket===insightGeneration)insightsError.value="听歌洞察加载失败";}
  finally{if(ticket===insightGeneration)insightsLoading.value=false;}
}
function resetTracks(){
  trackGeneration++; offset=0; tracks.value=[]; total.value=null; hasMore.value=false;trackLoading.value=false;trackError.value="";
}
async function loadTracks(){
  if(!user.isLogin||trackLoading.value)return;
  const ticket=++trackGeneration;
  trackLoading.value=true;trackError.value="";
  try{
    const page=await electronAPI.getListeningTracks({offset,limit:20,source:source.value==="all"?undefined:source.value,sort:sort.value});
    if(ticket!==trackGeneration)return;
    tracks.value.push(...page.list);offset+=page.list.length;total.value=page.total;hasMore.value=page.hasMore&&page.list.length>0;
  }catch{if(ticket===trackGeneration)trackError.value="常听曲目加载失败";}
  finally{if(ticket===trackGeneration)trackLoading.value=false;}
}
function refresh(){void loadInsights();resetTracks();void loadTracks();}
watch(()=>[user.isLogin,user.userInfo?.id],refresh,{immediate:true,flush:"sync"});
watch(days,()=>void loadInsights(),{flush:"sync"});
watch([source,sort],()=>{resetTracks();void loadTracks();},{flush:"sync"});
onBeforeUnmount(()=>{insightGeneration++;trackGeneration++;});
</script>
<style scoped>
.footprint{flex:1;min-width:0;overflow:auto;display:flex;flex-direction:column;gap:14px;padding:20px 24px;max-width:1180px;width:100%;box-sizing:border-box;margin:0 auto;color:var(--text-primary)}
header,.controls{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
h2{margin:0}
.panel{padding:14px;background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:var(--radius-control)}
.overview{display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:12px}
.overview div,.track-name,.track-meta{display:flex;flex-direction:column;gap:4px;min-width:0}
.overview span,small,.empty{font-size:12px;color:var(--text-secondary)}
.overview strong{font-size:18px;overflow-wrap:anywhere}
.filter{width:125px}
.track-row{display:flex;justify-content:space-between;gap:12px;align-items:center;padding:12px 0;border-bottom:1px solid var(--border-subtle)}
.track-name{flex:1}.source-tag{font-size:10px;color:var(--text-accent);background:var(--surface-input);border:1px solid var(--border-subtle);padding:1px 4px;border-radius:var(--radius-control);white-space:nowrap}.track-name strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.track-meta{text-align:right;flex-shrink:0}
.empty{padding:18px;text-align:center}
@media(max-width:650px){.footprint{padding:12px}}
</style>
