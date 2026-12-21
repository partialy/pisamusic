<template>
  <div class="lyric-settings-page">
    <LyricFontManager />
    <n-tabs v-model:value="scene" type="segment" animated class="scene-tabs">
      <n-tab name="player">主播放器</n-tab>
      <n-tab name="desktop">桌面歌词</n-tab>
      <n-tab name="playerbar">底栏歌词</n-tab>
    </n-tabs>
    <MainPlayerSettings v-if="scene === 'player'" />
    <DesktopLyricSettings v-else-if="scene === 'desktop'" />
    <PlayerBarLyricSettings v-else />
  </div>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { NTab, NTabs } from "naive-ui";
import LyricFontManager from "./LyricFontManager.vue";
import MainPlayerSettings from "./MainPlayerSettings.vue";
import DesktopLyricSettings from "./DesktopLyricSettings.vue";
import PlayerBarLyricSettings from "./PlayerBarLyricSettings.vue";

const scene = ref<"player" | "desktop" | "playerbar">("player");
</script>

<style scoped lang="scss">
.lyric-settings-page { display: grid; gap: 16px; min-width: 0; container-type: inline-size; }
</style>
