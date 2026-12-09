<template>
  <section class="peq-panel">
    <div class="slot-row">
      <span>PEQ 存档</span>
      <n-radio-group :value="store.state.activeSlot" size="small" @update:value="changeSlot">
        <n-radio-button v-for="slot in PEQ_SLOTS" :key="slot" :value="slot">{{ slot }}</n-radio-button>
      </n-radio-group>
      <n-select size="small" v-model:value="copyTarget" :options="copyOptions" placeholder="复制到" class="copy-select" />
      <n-button size="small" :disabled="!copyTarget" @click="copy">复制</n-button>
    </div>
    <div class="response-box">
      <div class="response-label"><span>静态滤波频响</span><span>±24 dB · 20 Hz–20 kHz</span></div>
      <svg viewBox="0 0 600 124" role="img" aria-label="均衡器频率响应曲线">
        <g stroke="var(--border-subtle)" stroke-width="1">
          <line v-for="y in [12,37,62,87,112]" :key="y" x1="0" :y1="y" x2="600" :y2="y" />
          <line v-for="x in [0,100,200,300,400,500,600]" :key="x" :x1="x" y1="12" :x2="x" y2="112" />
        </g>
        <polyline :points="response" stroke="var(--text-accent)" stroke-width="2.5" fill="none" stroke-linejoin="round" />
      </svg>
      <div class="response-label"><span>20 Hz</span><span>200 Hz</span><span>2 kHz</span><span>20 kHz</span></div>
    </div>
    <div class="fader-scroll">
      <div class="faders">
        <div v-for="(band,i) in store.config.peq.bands" :key="i" class="fader">
          <span class="gain-value">{{ band.gainDb.toFixed(1) }} dB</span>
          <n-slider vertical class="fader-slider" :value="band.gainDb" :min="-12" :max="12" :step=".1" :disabled="!band.enabled || band.type==='notch' || band.type==='bandpass'" :aria-label="formatHz(band.frequencyHz)+'增益'" @update:value="store.updateBand(i,{gainDb:$event})" />
          <n-button size="tiny" :type="selected===i?'primary':'default'" :secondary="selected===i" @click="selected=i">{{ formatHz(band.frequencyHz) }}</n-button>
        </div>
      </div>
    </div>
    <div class="band-detail">
      <div class="slot-row">
        <strong>第 {{ selected+1 }} 段 · {{ formatHz(band.frequencyHz) }}</strong>
        <n-switch :value="band.enabled" aria-label="当前频段启用" @update:value="store.updateBand(selected,{enabled:$event})" />
      </div>
      <n-select :value="band.type" :options="filterOptions" @update:value="setType" />
      <DspSlider label="中心频率" :value="band.frequencyHz" :min="Math.max(20,Math.round(base*.55))" :max="Math.min(20000,Math.round(base*1.8))" unit=" Hz" @change="store.updateBand(selected,{frequencyHz:$event})" />
      <DspSlider v-if="band.type!=='lowshelf' && band.type!=='highshelf'" label="Q 值" :value="band.q" :min=".3" :max="8" :step=".05" @change="store.updateBand(selected,{q:$event})" />
      <span v-else class="hint">Web Audio shelf 使用固定斜率，不应用 Q 值。</span>
      <span class="hint">点击任意频段可单独调节中心频率、滤波类型与 Q 值。图表仅预览线性 PEQ/高低通，不包含动态保护及混响。</span>
    </div>
  </section>
</template>
<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NButton, NRadioButton, NRadioGroup, NSelect, NSlider, NSwitch } from "naive-ui";
import { useEqualizerStore } from "@/store/equalizerStore";
import { BAND_TYPES, EQUALIZER_FREQUENCIES, PEQ_SLOTS, type BandType, type PeqSlot } from "@/utils/dspConfig";
import DspSlider from "./DspSlider.vue";
const store=useEqualizerStore(),selected=ref(0),copyTarget=ref<PeqSlot|null>(null);
const band=computed(()=>store.config.peq.bands[selected.value]);
const base=computed(()=>EQUALIZER_FREQUENCIES[selected.value]);
const copyOptions=computed(()=>PEQ_SLOTS.filter(s=>s!==store.state.activeSlot).map(value=>({label:value,value})));
const changeSlot=(value:string|number)=>{if(PEQ_SLOTS.includes(value as PeqSlot))store.selectSlot(value as PeqSlot);};
watch(()=>store.state.activeSlot,()=>copyTarget.value=null);
const copy=()=>{if(copyTarget.value){store.copySlot(copyTarget.value);copyTarget.value=null;}};
const setType=(value:string)=>{if(BAND_TYPES.includes(value as BandType))store.updateBand(selected.value,{type:value as BandType});};
const filterOptions=[{label:"峰值 Peak",value:"peaking"},{label:"低架 Low shelf",value:"lowshelf"},{label:"高架 High shelf",value:"highshelf"},{label:"陷波 Notch",value:"notch"},{label:"带通 Band pass",value:"bandpass"}];
const formatHz=(hz:number)=>hz>=1000?Number((hz/1000).toFixed(1))+"k":Math.round(hz)+"";
let previewContext:OfflineAudioContext|undefined;
const response=computed(()=>{
  const c=store.config.peq;
  const count=180;
  const frequencies=Float32Array.from({length:count},(_,i)=>20*1000**(i/(count-1)));
  const sum=new Float32Array(count),mag=new Float32Array(count),phase=new Float32Array(count);
  try{
    previewContext??=new OfflineAudioContext(1,128,48000);
    const apply=(type:BiquadFilterType,frequency:number,q:number,gain:number)=>{
      const node=previewContext!.createBiquadFilter();node.type=type;node.frequency.value=frequency;node.Q.value=q;node.gain.value=gain;
      node.getFrequencyResponse(frequencies,mag,phase);
      for(let i=0;i<count;i++)sum[i]+=20*Math.log10(Math.max(1e-8,mag[i]));
    };
    if(c.hpfEnabled)apply("highpass",c.hpfHz,-3.0103,0);
    if(c.lpfEnabled)apply("lowpass",c.lpfHz,-3.0103,0);
    c.bands.forEach(b=>{if(b.enabled)apply(b.type,b.frequencyHz,b.q,b.gainDb);});
  }catch{/* 无 Web Audio 预览时保留基线，不影响实际配置。 */}
  return Array.from(sum,(db,i)=>((i/(count-1))*600).toFixed(2)+","+(62-Math.max(-24,Math.min(24,db))*50/24).toFixed(2)).join(" ");
});
</script>
<style scoped>
.peq-panel { display:grid; gap:16px; min-width:0; }
.slot-row { display:flex; align-items:center; flex-wrap:wrap; gap:10px; }
.slot-row strong { flex:1; color:var(--text-primary); }
.copy-select { width:100px; }
.response-box,.band-detail { border:1px solid var(--border-subtle); border-radius:var(--radius-control); padding:12px; display:grid; gap:10px; background:var(--surface-card); }
.response-box svg { display:block; width:100%; height:124px; }
.response-label { display:flex; justify-content:space-between; gap:8px; font-size:11px; color:var(--text-secondary); }
.fader-scroll { overflow-x:auto; padding-bottom:8px; }
.faders { display:grid; grid-template-columns:repeat(10,minmax(48px,1fr)); min-width:530px; gap:5px; }
.fader { display:grid; justify-items:center; gap:8px; }
.fader-slider { height:120px; }
.gain-value,.hint { font-size:12px; color:var(--text-secondary); }
</style>
