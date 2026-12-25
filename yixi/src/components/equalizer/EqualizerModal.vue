<template>
  <AppModal v-model:show="store.showModal" title="音效 · DSP V2" :icon="Sliders" :width="660">
    <div class="dsp-modal">
      <div class="top-row">
        <div class="status"><strong>软件音效</strong><span>{{ runtimeLabel }}</span></div>
        <n-button size="small" :type="store.abBypass?'primary':'default'" :secondary="store.abBypass" :disabled="!store.enabled" @click="store.setAbBypass(!store.abBypass)">{{ store.abBypass?'A · 原声':'B · 音效' }}</n-button>
        <n-switch :value="store.enabled" aria-label="音效总开关" @update:value="store.setEnabled" />
      </div>
      <div v-if="!store.writable" class="hint">配置版本未知或存储不可写：本次调整仅临时生效，不覆盖原始配置。</div>
      <div class="preset-row">
        <n-select :value="store.currentPresetKey" :options="presetOptions" @update:value="store.applyPreset" />
        <n-button size="small" @click="saving=!saving">保存预设</n-button>
        <n-button v-if="store.currentPresetKey.startsWith('custom_')" size="small" tertiary @click="deletePresetConfirmVisible=true">删除</n-button>
      </div>
      <div v-if="saving" class="preset-row">
        <n-input v-model:value="presetName" placeholder="自定义预设名称" :maxlength="64" @keyup.enter="save" />
        <n-button type="primary" :disabled="!presetName.trim()" @click="save">保存</n-button>
        <n-button @click="saving=false">取消</n-button>
      </div>
      <div class="modules">
        <n-button v-for="item in tabs" :key="item.key" size="small" :type="module===item.key?'primary':'default'" :secondary="module===item.key" @click="module=item.key">
          {{ item.label }}<span v-if="activeModules.includes(item.key)" class="active-dot" aria-label="已配置"></span>
        </n-button>
      </div>
      <div class="module-scroll">
        <DspPeqPanel v-if="module==='peq'" />
        <DspModulePanel v-else :module="module" />
      </div>
    </div>
    <template #footer>
      <n-button secondary @click="resetCurrent">重置当前模块</n-button>
      <n-button secondary @click="resetAllConfirmVisible=true">全部重置</n-button>
      <n-button @click="store.closeModal">关闭</n-button>
    </template>
  </AppModal>
  <AppConfirmDialog
    v-model:show="deletePresetConfirmVisible"
    title="删除自定义预设"
    content="删除当前自定义预设？当前参数保留。"
    confirm-text="确认"
    confirm-type="error"
    @confirm="deleteCurrentPreset"
  />
  <AppConfirmDialog
    v-model:show="resetAllConfirmVisible"
    title="全部重置"
    content="恢复全部音效参数？自定义预设和其他槽位将保留。"
    confirm-text="确认"
    confirm-type="error"
    @confirm="store.resetAll"
  />
</template>
<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NButton, NInput, NSelect, NSwitch } from "naive-ui";
import { Sliders } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import { useEqualizerStore,type DspModule } from "@/store/equalizerStore";
import { DEFAULT_DSP_CONFIG,normalizePeq } from "@/utils/dspConfig";
import DspPeqPanel from "./DspPeqPanel.vue";
import DspModulePanel from "./DspModulePanel.vue";
const store=useEqualizerStore();
const module=ref<DspModule>("peq"),saving=ref(false),presetName=ref("");
const deletePresetConfirmVisible=ref(false),resetAllConfirmVisible=ref(false);
const deleteCurrentPreset=()=>{if(store.currentPresetKey.startsWith("custom_"))store.deleteCustomPreset(store.currentPresetKey);};
const tabs:{key:DspModule;label:string}[]=[{key:"peq",label:"基础 PEQ"},{key:"tone",label:"高低通与音色"},{key:"spatial",label:"空间声场"},{key:"reverb",label:"环境混响"},{key:"output",label:"输出保护"}];
const runtimeLabel=computed(()=>({active:"音效链已接入",disabled:"已关闭 · 干声直通","ab-bypass":"临时原声旁路","not-attached":"等待音频接入",error:"音效不可用 · 原声回退"})[store.runtime]);
const presetOptions=computed(()=>[{label:"手动调音",value:"custom"},...store.presets.map(p=>({label:p.name,value:p.key}))]);
const activeModules=computed(()=>{
  if(store.runtime!=="active")return [];
  const c=store.config,active:DspModule[]=[];
  if(c.peq.bands.some(b=>b.enabled&&(b.gainDb!==0||b.type==="notch"||b.type==="bandpass")))active.push("peq");
  if(c.peq.hpfEnabled||c.peq.lpfEnabled||JSON.stringify(c.tone)!==JSON.stringify(DEFAULT_DSP_CONFIG.tone))active.push("tone");
  if(JSON.stringify(c.spatial)!==JSON.stringify(DEFAULT_DSP_CONFIG.spatial))active.push("spatial");
  if(c.reverb.mode!=="none"&&c.reverb.wet>0)active.push("reverb");
  if(c.output.limiterEnabled||c.output.preampDb!==0||c.output.loudnessGainDb>0||c.output.equalLoudnessEnabled||c.output.normalizationEnabled)active.push("output");
  return active;
});
const save=()=>{if(store.saveCustomPreset(presetName.value)){presetName.value="";saving.value=false;}};
const resetCurrent=()=>{
  if(module.value==="tone"){
    store.resetModule("tone");
    store.updateModule("peq",{hpfEnabled:false,hpfHz:20,lpfEnabled:false,lpfHz:20000});
  }else if(module.value==="peq"){
    store.updateModule("peq",{bands:normalizePeq({}).bands});
  }else store.resetModule(module.value);
};
watch(()=>store.showModal,show=>{if(!show){saving.value=false;presetName.value="";deletePresetConfirmVisible.value=false;resetAllConfirmVisible.value=false;}});
</script>
<style scoped>
.dsp-modal { display:grid; gap:16px; min-width:0; }
.top-row { display:flex; align-items:center; gap:12px; }
.status { flex:1; display:grid; gap:4px; min-width:0; color:var(--text-primary); }
.status span,.hint { font-size:12px; color:var(--text-secondary); }
.preset-row { display:flex; align-items:center; gap:8px; }
.preset-row :deep(.n-select),.preset-row :deep(.n-input) { flex:1; min-width:0; }
.modules { display:flex; flex-wrap:wrap; gap:6px; }
.active-dot { margin-left:5px; width:6px; height:6px; border-radius:50%; background:var(--text-accent); }
.module-scroll { max-height:min(54vh,510px); min-height:120px; overflow:auto; padding-right:4px; }
</style>
