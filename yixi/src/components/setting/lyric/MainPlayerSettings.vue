<template>
  <div class="settings-stack main-player-settings">
    <MainPlayerThemeSettingsPanel v-if="!section || section === 'theme'" />
    <PlayerLyricStyleSettings v-if="!section || section === 'style'" />
    <PlayerLyricTextSettings v-if="!section || section === 'common'" />
    <PlayerLyricLayoutSettings v-if="!section || section === 'common'" />
  </div>
</template>

<script setup lang="ts">
import MainPlayerThemeSettingsPanel from "@/components/theme/MainPlayerThemeSettingsPanel.vue";
import PlayerLyricStyleSettings from "./PlayerLyricStyleSettings.vue";
import PlayerLyricLayoutSettings from "./PlayerLyricLayoutSettings.vue";
import PlayerLyricTextSettings from "./PlayerLyricTextSettings.vue";
import type { PlayerSettingsSection } from "./lyricSettingOptions";

defineProps<{ section?: PlayerSettingsSection }>();
</script>

<style scoped lang="scss">
@use "../settingLayout.scss";
</style>
