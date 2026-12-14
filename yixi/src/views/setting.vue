<template>
  <div class="settings-redirect-placeholder" />
</template>

<script setup lang="ts">
import { onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { resolveLegacySettingsOptions } from "@/router/settingsRoute";

defineOptions({ name: "SettingView" });

const route = useRoute();
const router = useRouter();
const { openSettingsDialog } = useSettingsDialog();

onMounted(() => {
  openSettingsDialog(resolveLegacySettingsOptions(route.query));
  void router.replace("/");
});
</script>
