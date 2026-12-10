<template>
  <span class="listening-cover">
    {{ track.title?.trim().charAt(0) || "♪" }}
    <img v-if="url && !failed" :key="url" :src="url" alt="" loading="lazy" referrerpolicy="no-referrer" @error="failed=true" />
  </span>
</template>
<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { getSongCoverUrl } from "@/utils/songCoverUrl";
import { normalizeListeningCover } from "@/utils/listeningCover";
import type { ListeningTrackStat } from "@/types/listening";
const props=defineProps<{track:ListeningTrackStat}>();
const url=computed(()=>normalizeListeningCover(props.track.source,getSongCoverUrl({source:props.track.source,cover:props.track.coverUrl??""},240)));
const failed=ref(false);
watch(url,()=>{failed.value=false;});
</script>
<style scoped>
.listening-cover{position:relative;display:inline-flex;flex:none;width:44px;height:44px;border-radius:var(--radius-control);overflow:hidden;align-items:center;justify-content:center;color:var(--text-accent);background:var(--surface-input);font-weight:700}
.listening-cover img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}
</style>
