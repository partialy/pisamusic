<template>
  <div class="insights">
    <section class="panel">
      <header><strong>近 {{ data.days }} 天听歌趋势</strong><span>日均 {{ data.overview.dailyAvgMinutes }} 分钟 · 合计 {{ duration(data.overview.periodTotalMs) }}</span></header>
      <div class="trend" :style="{gridTemplateColumns: 'repeat('+data.dailyTrend.length+', minmax(0,1fr))'}">
        <button v-for="(point,index) in data.dailyTrend" :key="point.dayKey" :title="point.dayKey+' · '+duration(point.listenedMs)" class="point" :class="{selected:selected===index}" @click="selected=index">
          <span class="track"><span class="bar" :style="{height: point.listenedMs > 0 ? Math.max(3,point.listenedMs/maxMs*100)+'%' : '0%'}"></span></span>
          <small v-if="data.days===7 || index%5===0 || index===data.dailyTrend.length-1">{{ point.dayKey.slice(5) }}</small>
        </button>
      </div>
      <p v-if="data.dailyTrend[selected]">{{ data.dailyTrend[selected].dayKey }} · {{ duration(data.dailyTrend[selected].listenedMs) }}</p>
      <p v-else>点击日期查看时长（北京时间，双端去重）</p>
    </section>
    <section v-if="data.overview.topTrack" class="panel top-track"><ListeningTrackCover :track="data.overview.topTrack" /><div><strong>最常听歌曲 · {{ data.overview.topTrack.title || '未知歌曲' }}</strong><p>{{ data.overview.topTrack.artist || '未知歌手' }} · {{ listeningSourceLabel(data.overview.topTrack.source) }}</p></div></section>
    <div class="metrics">
      <section class="panel"><strong>听歌时段（近 90 天）</strong>
        <p v-if="data.timeSlots.peakHour != null">活跃高峰 {{ data.timeSlots.peakHour }}:00</p>
        <div v-for="slot in data.timeSlots.slots" :key="slot.key" class="stat">
          <span>{{ slotLabels[slot.key] ?? "其他" }}</span><progress :value="slot.ratio" max="1"></progress><span>{{ percent(slot.ratio) }}</span>
        </div>
      </section>
      <section class="panel"><strong>设备占比（近 90 天）</strong>
        <div class="stat"><span>手机</span><progress :value="data.platforms.androidRatio" max="1"></progress><span>{{ percent(data.platforms.androidRatio) }}</span></div>
        <div class="stat"><span>桌面</span><progress :value="data.platforms.desktopRatio" max="1"></progress><span>{{ percent(data.platforms.desktopRatio) }}</span></div>
        <p>手机 {{ duration(data.platforms.androidMs) }} · 桌面 {{ duration(data.platforms.desktopMs) }}</p>
      </section>
      <section class="panel"><strong>音源分布（累计）</strong>
        <p v-if="!data.sources.length">暂无音源统计</p>
        <div v-for="source in data.sources" :key="source.source" class="stat"><span>{{ listeningSourceLabel(source.source) }}</span><progress :value="source.ratio" max="1"></progress><span>{{ percent(source.ratio) }}</span></div>
      </section>
    </div>
  </div>
</template>
<script setup lang="ts">
import {computed,ref,watch} from "vue";
import ListeningTrackCover from "./ListeningTrackCover.vue";
import {listeningSourceLabel,type ListeningInsights} from "@/types/listening";
const props=defineProps<{data:ListeningInsights}>();
const selected=ref(-1);
watch(()=>props.data,()=>{selected.value=-1;});
const maxMs=computed(()=>Math.max(1,...props.data.dailyTrend.map(p=>p.listenedMs)));
const slotLabels:Record<string,string>={morning:"清晨 05–11",afternoon:"午后 11–17",evening:"夜晚 17–22",late_night:"深夜 22–05"};
function percent(r:number){return Math.round(r*100)+"%";}
function duration(ms:number){const m=Math.floor(ms/60000);return m>=60?Math.floor(m/60)+" 小时 "+m%60+" 分钟":m+" 分钟";}
</script>
<style scoped>
.insights{display:flex;flex-direction:column;gap:12px}
.panel{padding:14px;border:1px solid var(--border-subtle);border-radius:var(--radius-control);background:var(--surface-card);min-width:0;color:var(--text-primary)}
header{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px}
header span,p,small{color:var(--text-secondary);font-size:12px}
p{margin:10px 0 0}
.trend{display:grid;gap:3px;margin-top:16px;height:150px}
.point{border:0;background:none;color:var(--text-primary);min-width:0;padding:0;display:flex;flex-direction:column;align-items:center;cursor:pointer;gap:4px}
.track{height:125px;width:100%;max-width:34px;background:var(--surface-input);border-radius:var(--radius-control);display:flex;align-items:flex-end;overflow:hidden}
.bar{background:var(--text-accent);width:100%;border-radius:var(--radius-control)}
.selected .track{outline:1px solid var(--text-accent)}
.point small{white-space:nowrap;font-size:10px}
 .top-track{display:flex;align-items:center;gap:12px}.top-track p{margin:4px 0 0}.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,230px),1fr));gap:12px}
.stat{display:grid;grid-template-columns:minmax(70px,auto) minmax(40px,1fr) 36px;align-items:center;gap:6px;margin-top:12px;font-size:12px}
progress{width:100%;height:8px;accent-color:var(--text-accent)}
@media(max-width:650px){.point small{font-size:9px}.trend{gap:1px}}
</style>
