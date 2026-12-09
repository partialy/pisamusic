<template>
  <AppModal v-model:show="visible" title="变速变调" :width="460">
    <div class="tuning-row">
      <div><strong>启用变速变调</strong><div class="tuning-caption">独立调整播放速度与音高</div></div>
      <n-switch :value="config.enabled && !room" :disabled="room" @update:value="enabled=>commit({enabled})"/>
    </div>
    <div class="tuning-section">
      <div class="tuning-row"><strong>速度</strong><span class="tuning-value">{{ (speed/10).toFixed(1) }}x</span></div>
      <input v-model.number="speed" aria-label="播放速度" type="range" min="5" max="15" step="1" :disabled="!adjustable" @change="commit({speedStep:speed})" />
      <div class="tuning-scale"><span>0.5x</span><button type="button" :disabled="!adjustable" @click="commit({speedStep:10})">1.0x 复位</button><span>1.5x</span></div>
    </div>
    <div class="tuning-section">
      <div class="tuning-row"><strong>音高</strong><span class="tuning-value">{{ pitch > 0 ? '+' : '' }}{{ pitch }} 半音</span></div>
      <input v-model.number="pitch" aria-label="音高（半音）" type="range" min="-5" max="5" step="1" :disabled="!adjustable" @change="commit({pitchSemitones:pitch})" />
      <div class="tuning-scale"><span>-5</span><button type="button" :disabled="!adjustable" @click="commit({pitchSemitones:0})">0 复位</button><span>+5</span></div>
    </div>
    <p v-if="room" class="tuning-notice">一起听期间以 1.0x、原音高播放，退出房间后恢复已保存设置。</p>
    <p v-else-if="config.enabled && audio.tuningError" class="tuning-notice">当前音频处理链路无法应用全部参数，已保留原设置。</p>
    <p v-else-if="config.enabled && !audio.player" class="tuning-notice">设置将在播放歌曲时生效。</p>
    <p v-else class="tuning-caption">拖动时预览档位，松手生效；变速不改变原音高。</p>
  </AppModal>
</template>
<script setup lang="ts">
import {computed,ref,watch} from "vue";
import {NSwitch} from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import {useAudioStore} from "@/store/audio";
import {useSettingStore} from "@/store/settingStore";
import {useListenTogetherStore} from "@/store/listenTogether";
import {usePlaybackCommands} from "@/listenTogether/playbackCommands";
import type {PlaybackTuningConfig} from "@/player/playbackTuning";
const visible=defineModel<boolean>("show",{default:false});
const audio=useAudioStore(),settings=useSettingStore(),listenTogether=useListenTogetherStore();
const commands=usePlaybackCommands();
const config=computed(()=>settings.playbackTuning);
const room=computed(()=>listenTogether.enabled);
const adjustable=computed(()=>config.value.enabled&&!room.value);
const speed=ref(10),pitch=ref(0);
function syncDraft(){
  speed.value=room.value?10:config.value.speedStep;
  pitch.value=room.value?0:config.value.pitchSemitones;
}
watch([visible,config,room],syncDraft,{immediate:true,deep:true});
async function commit(patch:Partial<PlaybackTuningConfig>){
  if(room.value||(!adjustable.value&&patch.enabled===undefined)){syncDraft();return;}
  try{await commands.updatePlaybackTuning(patch);}
  catch{window.$message?.warning?.("保存变速变调设置失败，请重试");}
  finally{syncDraft();}
}
</script>
<style scoped>
.tuning-row{display:flex;align-items:center;justify-content:space-between;gap:12px;color:var(--text-primary);}
.tuning-caption{color:var(--text-secondary);font-size:12px;margin-top:6px;}
.tuning-section{margin-top:18px;padding:12px;background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:var(--radius-control);}
.tuning-value{color:var(--text-accent);font-variant-numeric:tabular-nums;}
.tuning-section input{width:100%;margin:16px 0 5px;accent-color:var(--text-accent);}
.tuning-scale{display:flex;justify-content:space-between;align-items:center;color:var(--text-secondary);font-size:12px;}
.tuning-scale button{border:1px solid var(--border-subtle);background:var(--surface-control-hover);color:var(--text-primary);border-radius:var(--radius-pill);padding:4px 10px;cursor:pointer;}
.tuning-scale button:disabled{opacity:.45;cursor:default;}
.tuning-notice{padding:10px;margin-top:12px;background:var(--surface-input);color:var(--text-secondary);border-radius:var(--radius-control);font-size:13px;}
</style>
