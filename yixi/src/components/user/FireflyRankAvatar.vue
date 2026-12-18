<template>
  <n-avatar
    round
    class="firefly-rank-avatar"
    :src="src || defaultAvatar"
    :fallback-src="defaultAvatar"
    :img-props="{ alt: '', referrerpolicy: 'no-referrer' }"
    aria-hidden="true"
  />
</template>

<script setup lang="ts">
import { NAvatar } from "naive-ui";
import defaultAvatar from "@/assets/pisamusic_icon_1024.png";

defineProps<{ src?: string | null }>();
</script>

<style scoped>
.firefly-rank-avatar {
  width: 100%;
  height: 100%;
  flex-shrink: 0;
}
</style>
