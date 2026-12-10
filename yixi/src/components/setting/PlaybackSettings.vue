<template>
  <SettingSection title="播放与音源">
    <SettingRow data-setting-id="search-origin" title="默认搜索音源" description="新搜索默认使用的音源。"><n-select :value="settings.basic.defaultSearchOrigin" :options="origins" @update:value="settings.updateDefaultSearchOrigin" /></SettingRow>
    <SettingRow data-setting-id="tuning" title="变速变调" description="复用播放命令层，保持一起听约束。"><n-button @click="showTuning=true">调整</n-button></SettingRow>
    <SettingRow data-setting-id="source-policy" title="换源策略" description="自动换源由服务端下发的策略统一控制。"><div v-if="runtime.playbackSourceFallback?.rules" class="fallback-rules"><div v-for="(rule, source) in runtime.playbackSourceFallback.rules" :key="source">{{ source }}：{{ rule.enabled === false ? "关闭" : (rule.sources?.join(" → ") || rule.mode || "默认") }}</div></div><span v-else>使用客户端默认策略</span></SettingRow>
    <PlaybackTuningModal v-model:show="showTuning" />
  </SettingSection>
</template>
<script setup lang="ts">
import {computed,ref,onMounted} from "vue";
import {NButton,NSelect} from "naive-ui";
import {useSettingStore} from "@/store/settingStore";
import {useRuntimeConfigStore} from "@/store/runtimeConfig";
import PlaybackTuningModal from "@/components/player/PlaybackTuningModal.vue";
import SettingSection from "./SettingSection.vue";
import SettingRow from "./SettingRow.vue";
const settings=useSettingStore(),runtime=useRuntimeConfigStore(),showTuning=ref(false);
const origins=computed(()=>[{label:"酷狗",value:"kg"},{label:"网易云",value:"wy"},{label:"酷我",value:"kw"},{label:"QQ 音乐",value:"qq"}].filter(item=>runtime.can(item.value,"search") || settings.basic.defaultSearchOrigin===item.value));
onMounted(()=>{void settings.initBasicSetting();});
</script>
