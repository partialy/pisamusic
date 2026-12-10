<template>
  <div class="settings-stack main-player-settings">
    <SettingSection
      v-if="!section || section === 'theme'"
      title="主播放器主题外观"
      description="独立于业务界面背景，自由切换经典背景或焕新动态主题与光学玻璃控件。"
    >
      <MainPlayerThemeSettingsPanel />
    </SettingSection>
    <PlayerLyricStyleSettings v-if="!section || section === 'style'" />
    <PlayerLyricTextSettings v-if="!section || section === 'common'" />
    <PlayerLyricLayoutSettings v-if="!section || section === 'common'" />
    <PlayerBackgroundSettings v-if="!section || section === 'background'" />
  </div>
</template>

<script setup lang="ts">
import SettingSection from "../SettingSection.vue";
import MainPlayerThemeSettingsPanel from "@/components/theme/MainPlayerThemeSettingsPanel.vue";
import PlayerBackgroundSettings from "./PlayerBackgroundSettings.vue";
import PlayerLyricStyleSettings from "./PlayerLyricStyleSettings.vue";
import PlayerLyricLayoutSettings from "./PlayerLyricLayoutSettings.vue";
import PlayerLyricTextSettings from "./PlayerLyricTextSettings.vue";
import type { PlayerSettingsSection } from "./lyricSettingOptions";

defineProps<{ section?: PlayerSettingsSection }>();
</script>

<style scoped lang="scss">
@use "../settingLayout.scss";
</style>
