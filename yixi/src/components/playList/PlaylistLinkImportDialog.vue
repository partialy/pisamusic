<template>
  <AppModal :show="show" title="链接导入歌单" :icon="LinkOutline" :close-disabled="loading" @update:show="emit('update:show', $event)">
    <div class="playlist-link-import">
      <p>粘贴支持的公开歌单链接或完整分享文案。</p>
      <n-input v-model:value="text" type="textarea" placeholder="歌单链接或分享文案" :maxlength="16000" :autosize="{ minRows: 4, maxRows: 8 }" :disabled="loading" />
      <p v-if="error" role="alert" class="import-error">{{ error }}</p>
      <span class="import-hint">将打开在线歌单详情；不支持短链接。</span>
    </div>
    <template #footer>
      <n-button round :disabled="loading" @click="paste">粘贴</n-button>
      <n-button round :disabled="loading" @click="emit('update:show', false)">关闭</n-button>
      <n-button round type="primary" :loading="loading" :disabled="!text.trim()" @click="openPlaylist">打开歌单</n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { ref, watch } from "vue";
import { useRouter } from "vue-router";
import { NButton, NInput } from "naive-ui";
import { LinkOutline } from "@vicons/ionicons5";
import AppModal from "@/components/common/AppModal.vue";
import { parseMusicServicePlaylistLink } from "@/playlist/musicServicePlaylistLink";
import { cacheParsedPlaylist } from "@/playlist/parsedPlaylistSnapshot";
import { captureLibraryRevision, isCurrentLibraryRevision } from "@/utils/libraryIdentity";
import { useRuntimeConfigStore } from "@/store";
import { parsePlaylistShareLink } from "@/utils/playlistShareLinkParser";
import { PLAYLIST_ACCOUNT_LOAD_FAILED } from "@/playlist/playlistLoadError";
import electronAPI from "@/utils/electron";

const props = defineProps<{ show: boolean }>();
const emit = defineEmits<{ (event: "update:show", value: boolean): void }>();
const router = useRouter();
const runtimeConfig = useRuntimeConfigStore();
const text = ref("");
const error = ref("");
const loading = ref(false);
watch(() => props.show, (show) => { if (show) { text.value = ""; error.value = ""; } });
watch(text, () => { error.value = ""; });

async function paste() {
  try { text.value = (await navigator.clipboard.readText()).slice(0, 16000); }
  catch { error.value = "无法读取剪贴板，请在输入框中手动粘贴。"; }
}

async function openPlaylist() {
  if (loading.value) return;
  const link = parsePlaylistShareLink(text.value);
  const online = link ? null : parseMusicServicePlaylistLink(text.value);
  if (!link && (!online || !runtimeConfig.can(online.source, "playlistParse"))) { error.value = "未找到已启用音源的公开歌单链接"; return; }
  loading.value = true;
  error.value = "";
  try {
    const revision = await captureLibraryRevision();
    const parsed = online ? await electronAPI.parseOnlinePlaylist(online) : null;
    if (!isCurrentLibraryRevision(revision) || !props.show) return;
    if (parsed) cacheParsedPlaylist(parsed.playlist, parsed.songs, parsed.sessionKey);
    const target = parsed?.playlist ?? link!;
    const failure = await router.push({ path: "/playlist/detail", query: { id: target.id, origin: target.source } });
    if (failure && router.currentRoute.value.query.id !== target.id) throw new Error("导航失败，请重试。");
    emit("update:show", false);
  } catch (cause) {
    error.value = online?.source === "qq" || link?.source === "wy" ? PLAYLIST_ACCOUNT_LOAD_FAILED : getUserErrorMessage(cause);
  } finally { loading.value = false; }
}
</script>

<style scoped>
.playlist-link-import { display: grid; gap: 14px; color: var(--text-primary); }
.playlist-link-import p { margin: 0; }
.import-hint { color: var(--text-secondary); font-size: 12px; }
.import-error { color: var(--n-error-color, #d03050); }
</style>
