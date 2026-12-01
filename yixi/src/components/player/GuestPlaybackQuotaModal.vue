<template>
  <AppModal :show="!!prompt" title="播放次数已用完" :width="400" @update:show="visible => { if (!visible) dismiss(); }">
    <p>{{ prompt }}</p>
    <template #footer>
      <n-button round @click="dismiss">取消</n-button>
      <n-button round type="primary" @click="login">去登录</n-button>
    </template>
  </AppModal>
</template>
<script setup lang="ts">
import { NButton } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useGuestPlaybackQuota } from "@/composables/useGuestPlaybackQuota";
const { prompt, dismiss } = useGuestPlaybackQuota();
const { openAccountLogin } = useAccountLoginDialog();
function login() { dismiss(); openAccountLogin(); }
</script>
