import { defineStore } from "pinia";
import { computed, onScopeDispose, ref, shallowRef, watch } from "vue";
import { equalizerService } from "@/utils/equalizerService";
import {
  BAND_COUNT, DEFAULT_DSP_CONFIG, DSP_PRESETS, EQUALIZER_FREQUENCIES,
  copyPeqSlot, createDspSnapshot, loadDspState, migrateLegacyState, normalizeDspConfig,
  normalizeDspState, saveDspState, savePeqSlot, selectDspPreset, switchPeqSlot, updateDspConfig,
  type DspConfig, type DspState, type PeqBand, type PeqSlot,
} from "@/utils/dspConfig";
import type { DspRuntimeStatus } from "@/utils/dspGraph";

export type DspModule="peq"|"tone"|"spatial"|"reverb"|"output";
export const useEqualizerStore=defineStore("equalizer",()=>{
  const initial=typeof localStorage!=="undefined"?loadDspState(localStorage):{state:migrateLegacyState(null),writable:false};
  const state=shallowRef<DspState>(initial.state);
  const config=computed(()=>state.value.config);
  const writable=ref(initial.writable);
  const abBypass=ref(false);
  const showModal=ref(false);
  const runtime=ref<DspRuntimeStatus>("not-attached");
  const presets=computed(()=>[...DSP_PRESETS,...state.value.customPresets]);
  const enabled=computed(()=>config.value.enabled);
  const currentPresetKey=computed(()=>state.value.presetKey);
  const preamp=computed(()=>config.value.output.preampDb);
  const gains=computed(()=>config.value.peq.bands.map(b=>b.gainDb));
  let revision=0;
  let saveTimer:ReturnType<typeof setTimeout>|undefined;
  const unsubscribe=equalizerService.subscribeRuntime(value=>runtime.value=value);
  function publish(){equalizerService.setSnapshot(createDspSnapshot(state.value,++revision,abBypass.value));}
  publish();

  function flush(){
    if(saveTimer)clearTimeout(saveTimer);saveTimer=undefined;
    if(writable.value&&typeof localStorage!=="undefined")writable.value=saveDspState(localStorage,state.value);
  }
  function commit(next:DspState,immediate=false){
    if(JSON.stringify(next)===JSON.stringify(state.value))return;
    state.value=next;publish();
    if(saveTimer)clearTimeout(saveTimer);
    if(immediate)flush();else saveTimer=setTimeout(flush,350);
  }
  function setAbBypass(active:boolean){
    const next=active&&enabled.value;
    if(next===abBypass.value)return;
    abBypass.value=next;publish();
  }
  function setEnabled(value:boolean){
    if(!value)abBypass.value=false;
    commit(normalizeDspState({...state.value,config:{...config.value,enabled:value}}),true);
  }
  function updateModule<K extends DspModule>(module:K,patch:Partial<DspConfig[K]>){
    const next=normalizeDspConfig({...config.value,[module]:{...config.value[module],...patch}});
    commit(updateDspConfig(state.value,next));
  }
  function updateBand(index:number,patch:Partial<PeqBand>){
    if(index<0||index>=BAND_COUNT)return;
    updateModule("peq",{bands:config.value.peq.bands.map((band,i)=>i===index?{...band,...patch}:band)});
  }
  function applyPreset(key:string){commit(selectDspPreset(state.value,key),true);}
  function selectSlot(slot:PeqSlot){commit(switchPeqSlot(state.value,slot),true);}
  function saveSlot(slot:PeqSlot){commit(savePeqSlot(state.value,slot),true);}
  function copySlot(slot:PeqSlot){commit(copyPeqSlot(state.value,slot),true);}
  function saveCustomPreset(name:string){
    const trimmed=name.trim().slice(0,64);
    if(!trimmed||state.value.customPresets.length>=100)return false;
    const key="custom_"+(typeof crypto!=="undefined"&&typeof crypto.randomUUID==="function"?crypto.randomUUID():Date.now()+"_"+Math.random().toString(36).slice(2));
    commit(normalizeDspState({...state.value,presetKey:key,customPresets:[...state.value.customPresets,{key,name:trimmed,config:{...config.value,enabled:false}}]}),true);
    return true;
  }
  function deleteCustomPreset(key:string){
    if(!state.value.customPresets.some(p=>p.key===key))return;
    const selected=state.value.presetKey===key;
    commit(normalizeDspState({...state.value,customPresets:state.value.customPresets.filter(p=>p.key!==key),presetKey:selected?"custom":state.value.presetKey,manualConfig:selected?config.value:state.value.manualConfig}),true);
  }
  function resetModule(module:DspModule){updateModule(module,DEFAULT_DSP_CONFIG[module]);}
  function resetAll(){
    commit(updateDspConfig(state.value,normalizeDspConfig({...DEFAULT_DSP_CONFIG,enabled:enabled.value})),true);
  }
  function openModal(){showModal.value=true;}
  function closeModal(){showModal.value=false;}
  watch(showModal,value=>{if(!value){setAbBypass(false);if(saveTimer)flush();}});
  const onPageHide=()=>{if(saveTimer)flush();};
  if(typeof window!=="undefined")window.addEventListener("pagehide",onPageHide);
  onScopeDispose(()=>{if(saveTimer)flush();unsubscribe();if(typeof window!=="undefined")window.removeEventListener("pagehide",onPageHide);});

  return {state,config,writable,abBypass,runtime,showModal,presets,enabled,currentPresetKey,preamp,gains,frequencies:EQUALIZER_FREQUENCIES,
    setEnabled,toggleEnabled:()=>setEnabled(!enabled.value),setAbBypass,updateModule,updateBand,
    setBandGain:(index:number,gainDb:number)=>updateBand(index,{gainDb}),setPreampGain:(preampDb:number)=>updateModule("output",{preampDb}),
    applyPreset,selectSlot,saveSlot,copySlot,saveCustomPreset,deleteCustomPreset,resetModule,resetAll,reset:resetAll,openModal,closeModal};
});
