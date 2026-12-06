<template>
  <div class="listen-together-card">
    <div class="lt-header">
      <div class="lt-icon-box">
        <Headphones :size="20" />
      </div>
      <div class="lt-title-col">
        <div class="lt-title-row">
          <span class="lt-title">一起听</span>
          <span class="lt-pill">{{ listenTogether.enabled ? `房间 ${listenTogether.room?.roomId}` : "实时同步" }}</span>
        </div>
        <div class="lt-desc">
          {{
            listenTogether.enabled
              ? `当前 ${listenTogether.displayMembers.length} 人在线 · 点击进入房间管理`
              : "与好友共享播放队列与毫秒级歌词进度"
          }}
        </div>
      </div>
    </div>

    <div v-if="listenTogether.enabled" class="lt-actions">
      <n-button type="primary" size="small" @click="openCurrentRoom">
        进入当前房间
      </n-button>
    </div>

    <div v-else class="lt-actions">
      <n-button type="primary" size="small" @click="openCreateLobby">
        ＋ 创建房间
      </n-button>
      <n-button size="small" secondary @click="openJoinByCode">
        输入房号
      </n-button>
      <n-button size="small" secondary @click="handlePasteInviteLink">
        粘贴邀请链接
      </n-button>
    </div>

    <AppModal
      v-model:show="showLobbyModal"
      title="一起听"
      :icon="Headphones"
      :width="listenTogether.enabled ? 528 : 488">
      <ListenTogetherRoomPanel v-if="listenTogether.enabled" @left="showLobbyModal = false" />
      <ListenTogetherLobbyPanel
        v-else
        :initial-room-id="initialRoomId"
        @close="showLobbyModal = false"
        @entered="showLobbyModal = true" />
    </AppModal>

    <AppModal
      v-model:show="showPasteModal"
      title="粘贴一起听邀请链接"
      :icon="Link2"
      :width="440">
      <div class="paste-body">
        <n-input
          v-model:value="pasteText"
          placeholder="粘贴 https://pisamusic.partialy.cn/scan?type=listen-together-join&roomId=... 或房间号"
          @keyup.enter="confirmPasteLink" />
      </div>
      <template #footer>
        <n-button @click="showPasteModal = false">取消</n-button>
        <n-button type="primary" @click="confirmPasteLink">识别并加入</n-button>
      </template>
    </AppModal>
  </div>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { NButton, NInput } from "naive-ui";
import { Headphones, Link2 } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import ListenTogetherLobbyPanel from "@/components/listenTogether/ListenTogetherLobbyPanel.vue";
import ListenTogetherRoomPanel from "@/components/listenTogether/ListenTogetherRoomPanel.vue";
import { parseListenTogetherInvite } from "@/listenTogether/listenTogetherShareLink";
import { useListenTogetherStore, useUserStore } from "@/store";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";

const listenTogether = useListenTogetherStore();
const userStore = useUserStore();
const { openAccountLogin } = useAccountLoginDialog();

const showLobbyModal = ref(false);
const showPasteModal = ref(false);
const initialRoomId = ref("");
const pasteText = ref("");

function ensureServiceReady(): boolean {
  if (!listenTogether.onlineServiceAvailable && !listenTogether.enabled) {
    window.$message?.warning?.("在线服务不可用，一起听暂不可用");
    return false;
  }
  if (!userStore.isLogin) {
    window.$message?.info?.("请先登录后再使用一起听");
    openAccountLogin();
    return false;
  }
  return true;
}

function openCurrentRoom() {
  showLobbyModal.value = true;
}

function openCreateLobby() {
  if (!ensureServiceReady()) return;
  initialRoomId.value = "";
  showLobbyModal.value = true;
}

function openJoinByCode() {
  if (!ensureServiceReady()) return;
  initialRoomId.value = " ";
  showLobbyModal.value = true;
}

async function handlePasteInviteLink() {
  if (!ensureServiceReady()) return;
  try {
    const clip = (await navigator.clipboard.readText()).trim();
    const invite = parseListenTogetherInvite(clip);
    if (invite) {
      initialRoomId.value = invite.roomId;
      showLobbyModal.value = true;
      return;
    }
    if (/^\d{4,8}$/.test(clip)) {
      initialRoomId.value = clip;
      showLobbyModal.value = true;
      return;
    }
    pasteText.value = clip;
  } catch {
    pasteText.value = "";
  }
  showPasteModal.value = true;
}

function confirmPasteLink() {
  const raw = pasteText.value.trim();
  const invite = parseListenTogetherInvite(raw);
  const roomId = invite?.roomId || (/^\d{4,8}$/.test(raw) ? raw : "");
  if (!roomId) {
    window.$message?.warning?.("未能识别有效的邀请链接或 4–8 位数字房号");
    return;
  }
  showPasteModal.value = false;
  initialRoomId.value = roomId;
  showLobbyModal.value = true;
}
</script>

<style scoped>
.listen-together-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.lt-header {
  display: flex;
  align-items: center;
  gap: 12px;
}

.lt-icon-box {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  border-radius: 10px;
  background: rgba(14, 165, 233, 0.16);
  color: #0ea5e9;
}

.lt-title-col {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.lt-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.lt-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--text-primary);
}

.lt-pill {
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: rgba(14, 165, 233, 0.14);
  color: #0ea5e9;
  font-size: 11px;
  font-weight: 600;
}

.lt-desc {
  font-size: 12px;
  color: var(--text-secondary);
}

.lt-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.paste-body {
  padding: 4px 0;
}
</style>
