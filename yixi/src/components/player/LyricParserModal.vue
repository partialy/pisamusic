<template>
  <AppModal v-model:show="show" title="解析器" :icon="Wrench" :width="360">
    <n-radio-group
      class="parser-options"
      :value="lyrics.playbackLyricParser"
      aria-label="解析器"
      @update:value="selectParser"
    >
      <n-radio
        v-for="option in playbackLyricParserOptions"
        :key="option.value"
        :value="option.value"
        :disabled="option.value !== 'default' && !hasRawLyrics"
      >
        {{ option.label }}
      </n-radio>
    </n-radio-group>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, watch } from "vue";
import { Wrench } from "lucide-vue-next";
import { NRadio, NRadioGroup } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import { useLyricStore } from "@/store/lyricStore";
import { playbackLyricParserOptions, type PlaybackLyricParser } from "@/utils/common/playbackLyricParser";

const show = defineModel<boolean>("show", { required: true });
const lyrics = useLyricStore();
const hasRawLyrics = computed(() => Boolean(lyrics.rawWordLyric.trim() || lyrics.rawLineLyric.trim()));
let openedFor = 0;

watch(show, (visible) => {
  if (visible) openedFor = lyrics.playbackLyricRevision;
});
watch(() => lyrics.playbackLyricRevision, () => { show.value = false; });

function selectParser(parser: PlaybackLyricParser) {
  if (!show.value || openedFor !== lyrics.playbackLyricRevision) return;
  if (lyrics.selectPlaybackLyricParser(parser, openedFor)) {
    show.value = false;
  } else {
    window.$message?.warning("此解析器无法解析当前歌词");
  }
}
</script>

<style scoped>
.parser-options {
  display: grid;
  gap: 16px;
  padding-block: 4px;
}
</style>
