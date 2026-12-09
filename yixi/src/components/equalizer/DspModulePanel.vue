<template>
  <div class="module-panel">
    <template v-if="module==='tone'">
      <div class="dsp-card">
        <strong>高低通滤波</strong>
        <div class="switch-row"><span>高通 HPF</span><n-switch :value="store.config.peq.hpfEnabled" @update:value="store.updateModule('peq',{hpfEnabled:$event})" /></div>
        <DspSlider label="高通截止频率" :value="store.config.peq.hpfHz" :min="20" :max="120" unit=" Hz" @change="store.updateModule('peq',{hpfHz:$event})" />
        <div class="switch-row"><span>低通 LPF</span><n-switch :value="store.config.peq.lpfEnabled" @update:value="store.updateModule('peq',{lpfEnabled:$event})" /></div>
        <DspSlider label="低通截止频率" :value="store.config.peq.lpfHz" :min="8000" :max="20000" :step="100" unit=" Hz" @change="store.updateModule('peq',{lpfHz:$event})" />
      </div>
      <div class="dsp-card">
        <strong>音色增强</strong>
        <DspSlider v-for="item in toneFields" :key="item.key" :label="item.label" :value="store.config.tone[item.key]" :min="item.min" :max="item.max" :step="item.step" :unit="item.unit" :scale="item.scale" @change="store.updateModule('tone',{[item.key]:$event})" />
      </div>
    </template>
    <div v-else-if="module==='spatial'" class="dsp-card">
      <strong>空间声场与平衡</strong>
      <DspSlider v-for="item in spatialFields" :key="item.key" :label="item.label" :value="store.config.spatial[item.key]" :min="item.min" :max="item.max" :step="item.step" :unit="item.unit" :scale="item.scale" @change="store.updateModule('spatial',{[item.key]:$event})" />
    </div>
    <div v-else-if="module==='reverb'" class="dsp-card">
      <strong>环境混响</strong>
      <n-select :value="store.config.reverb.mode" :options="roomOptions" @update:value="setRoom" />
      <DspSlider label="湿声强度" :value="store.config.reverb.wet" :min="0" :max="1000" :step="10" :scale=".1" unit="%" @change="store.updateModule('reverb',{wet:$event})" />
      <DspSlider label="预延迟" :value="store.config.reverb.preDelayMs" :min="0" :max="80" unit=" ms" @change="store.updateModule('reverb',{preDelayMs:$event})" />
      <DspSlider label="阻尼" :value="store.config.reverb.damping" :min="50" :max="900" :step="10" :scale=".1" unit="%" @change="store.updateModule('reverb',{damping:$event})" />
      <span class="hint">湿度为 0 或选择关闭时旁路混响。切歌和跳转会清理旧尾音。</span>
    </div>
    <div v-else class="dsp-card">
      <strong>输出与防削波保护</strong>
      <DspSlider label="前级增益" :value="store.preamp" :min="-12" :max="12" :step=".1" unit=" dB" @change="store.setPreampGain" />
      <DspSlider label="响度补偿" :value="store.config.output.loudnessGainDb" :min="0" :max="15" :step=".1" unit=" dB" @change="store.updateModule('output',{loudnessGainDb:$event})" />
      <div class="switch-row"><span>等响度补偿</span><n-switch :value="store.config.output.equalLoudnessEnabled" @update:value="store.updateModule('output',{equalLoudnessEnabled:$event})" /></div>
      <div class="switch-row"><span>动态响度调整（RMS）</span><n-switch :value="store.config.output.normalizationEnabled" @update:value="store.updateModule('output',{normalizationEnabled:$event})" /></div>
      <div class="switch-row"><span>防削波 Limiter</span><n-switch :value="store.config.output.limiterEnabled" @update:value="store.updateModule('output',{limiterEnabled:$event})" /></div>
      <span class="hint">软件压缩器与采样峰值保护，不等同于 True Peak 限幅或 LUFS 标准化。</span>
    </div>
  </div>
</template>
<script setup lang="ts">
import { NSelect, NSwitch } from "naive-ui";
import { useEqualizerStore } from "@/store/equalizerStore";
import { REVERB_MODES,type ReverbMode,type ToneConfig,type SpatialConfig } from "@/utils/dspConfig";
import DspSlider from "./DspSlider.vue";
defineProps<{module:"tone"|"spatial"|"reverb"|"output"}>();
const store=useEqualizerStore();
type Field<K>={key:K;label:string;min:number;max:number;step:number;unit:string;scale:number};
const percent=<K extends string>(key:K,label:string):Field<K>=>({key,label,min:0,max:1000,step:10,unit:"%",scale:.1});
const toneFields:Field<keyof ToneConfig>[]=[
  percent("bassBoost","低音增强"),percent("bassPunch","低音冲击"),
  {key:"bassFrequencyHz",label:"低音中心",min:40,max:110,step:5,unit:" Hz",scale:1},
  percent("vocalClarity","人声清晰度"),percent("trebleAir","高频明亮度"),
  percent("analogWarmth","模拟暖度"),percent("deEsser","齿音抑制"),percent("transientAttack","瞬态感（静态 EQ）")
];
const spatialFields:Field<keyof SpatialConfig>[]=[
  percent("width","立体声宽度"),
  {key:"balance",label:"左右平衡（左 − / 右 +）",min:-1,max:1,step:.01,unit:"",scale:1},
  {key:"centerRetention",label:"中心保留",min:70,max:100,step:1,unit:"%",scale:1},
  percent("crossfeed","耳机交叉馈送"),percent("depth","纵深"),
  {key:"bassProtectHz",label:"低频保护",min:0,max:250,step:10,unit:" Hz",scale:1},
  {key:"spatialDelayUs",label:"侧声道延迟",min:0,max:1200,step:50,unit:" μs",scale:1},
  {key:"rotation",label:"声场旋转",min:0,max:100,step:1,unit:"%",scale:1},
];
const roomOptions=[{label:"关闭",value:"none"},{label:"大厅",value:"hall"},{label:"房间",value:"room"},{label:"教堂",value:"church"},{label:"舞台",value:"stage"},{label:"演播室",value:"studio"},{label:"车厢",value:"car"}];
const setRoom=(mode:string)=>{if(REVERB_MODES.includes(mode as ReverbMode))store.updateModule("reverb",{mode:mode as ReverbMode});};
</script>
<style scoped>
.module-panel { display:grid; gap:12px; }
.dsp-card { display:grid; gap:16px; padding:14px; border:1px solid var(--border-subtle); border-radius:var(--radius-control); background:var(--surface-card); }
.dsp-card strong { color:var(--text-primary); }
.switch-row { display:flex; align-items:center; justify-content:space-between; gap:12px; color:var(--text-primary); }
.hint { color:var(--text-secondary); font-size:12px; }
</style>
