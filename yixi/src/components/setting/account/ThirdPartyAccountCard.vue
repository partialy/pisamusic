<template>
  <article
    class="tp-card"
    :class="{ 'is-expired': isExpired, 'is-compact': compact }"
    :style="{ '--src-color': sourceColor }"
  >
    <div class="tp-top">
      <div class="tp-avatar-wrap">
        <img
          v-if="hasCookie && avatar"
          class="tp-avatar-img"
          :src="avatar"
          alt=""
        />
        <div v-else-if="hasCookie" class="tp-avatar-fallback">
          {{ avatarFallbackChar }}
        </div>
        <div v-else class="tp-avatar-empty">
          {{ shortCode }}
        </div>
        <span class="tp-source-badge">{{ shortCode }}</span>
      </div>

      <div class="tp-info">
        <div class="tp-name-row">
          <div class="tp-name-left">
            <span class="tp-code-pill">{{ shortCode }}</span>
            <span
              class="tp-nickname"
              :class="{ 'is-muted': !hasCookie }"
              :title="displayNickname"
            >
              {{ displayNickname }}
            </span>
          </div>
          <n-tag
            size="small"
            round
            :bordered="false"
            :type="statusTagType"
            :color="statusTagColor"
          >
            {{ statusLabel }}
          </n-tag>
        </div>
        <div
          class="tp-meta"
          :class="{ 'is-warn': isExpired }"
          :title="metaTooltip || metaText"
        >
          {{ metaText }}
        </div>
      </div>
    </div>

    <div class="tp-foot">
      <div class="tp-foot-left">
        <template v-if="!hasCookie">
          <n-button
            type="primary"
            size="small"
            round
            :disabled="loginDisabled"
            :loading="loading"
            :title="loginTooltip"
            @click="emit('login')"
          >
            <template #icon>
              <n-icon :component="LogIn" :size="14" />
            </template>
            登录
          </n-button>
        </template>

        <template v-else-if="isExpired">
          <n-button
            type="warning"
            secondary
            size="small"
            round
            :disabled="loginDisabled"
            :loading="loading"
            :title="loginTooltip"
            @click="emit('login')"
          >
            <template #icon>
              <n-icon :component="LogIn" :size="14" />
            </template>
            重新登录
          </n-button>
          <n-button
            v-if="canRefresh"
            secondary
            size="small"
            round
            :disabled="refreshDisabled"
            :loading="loading"
            @click="emit('refresh')"
          >
            <template #icon>
              <n-icon :component="RefreshCw" :size="14" />
            </template>
            刷新
          </n-button>
        </template>

        <template v-else>
          <n-button
            v-if="canRefresh"
            secondary
            size="small"
            round
            :disabled="refreshDisabled"
            :loading="loading"
            @click="emit('refresh')"
          >
            <template #icon>
              <n-icon :component="RefreshCw" :size="14" />
            </template>
            刷新
          </n-button>
          <n-button
            v-else
            secondary
            size="small"
            round
            :disabled="loginDisabled"
            :loading="loading"
            :title="loginTooltip"
            @click="emit('login')"
          >
            <template #icon>
              <n-icon :component="ArrowLeftRight" :size="14" />
            </template>
            重登
          </n-button>
        </template>
      </div>

      <div class="tp-foot-right">
        <slot name="extra-actions" />
        <span v-if="!hasCookie && loginModeHint" class="tp-mode-hint">
          {{ loginModeHint }}
        </span>

        <template v-if="hasCookie">
          <n-tooltip v-if="!isExpired && canRefresh" trigger="hover">
            <template #trigger>
              <n-button
                secondary
                circle
                size="small"
                :disabled="loginDisabled || loading"
                aria-label="切换或重新登录"
                @click="emit('login')"
              >
                <template #icon>
                  <n-icon :component="ArrowLeftRight" :size="14" />
                </template>
              </n-button>
            </template>
            <span>{{ loginTooltip || "切换 / 重新登录" }}</span>
          </n-tooltip>

          <n-button
            secondary
            circle
            size="small"
            type="error"
            :disabled="logoutDisabled || loading"
            title="退出登录"
            aria-label="退出登录"
            @click="logoutConfirmVisible = true"
          >
            <template #icon>
              <n-icon :component="LogOut" :size="14" />
            </template>
          </n-button>
        </template>
      </div>
    </div>
  </article>
  <AppConfirmDialog
    v-model:show="logoutConfirmVisible"
    title="退出登录"
    :content="logoutConfirmText"
    confirm-text="确认退出"
    cancel-text="取消"
    confirm-type="error"
    @confirm="emit('logout')"
  />
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import { NButton, NIcon, NTag, NTooltip } from "naive-ui";
import { ArrowLeftRight, LogIn, LogOut, RefreshCw } from "lucide-vue-next";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";

defineOptions({ name: "ThirdPartyAccountCard" });

const props = withDefaults(
  defineProps<{
    shortCode: string;
    sourceColor: string;
    avatar?: string;
    nickname?: string;
    userId?: string;
    hasCookie: boolean;
    validity: "valid" | "expired" | "unchecked";
    isVip?: boolean | null;
    canRefresh?: boolean;
    loading?: boolean;
    loginDisabled?: boolean;
    refreshDisabled?: boolean;
    logoutDisabled?: boolean;
    loginTooltip?: string;
    loginModeHint?: string;
    emptyHint?: string;
    checkedAtText?: string;
    metaTooltip?: string;
    logoutConfirmText?: string;
    compact?: boolean;
  }>(),
  {
    avatar: "",
    nickname: "",
    userId: "",
    isVip: false,
    canRefresh: true,
    loading: false,
    loginDisabled: false,
    refreshDisabled: false,
    logoutDisabled: false,
    loginTooltip: "",
    loginModeHint: "",
    emptyHint: "登录后可使用个人歌单与扩展功能",
    checkedAtText: "",
    metaTooltip: "",
    logoutConfirmText: "将清除本机保存的该音源登录凭据。",
    compact: false,
  },
);

const emit = defineEmits<{
  login: [];
  refresh: [];
  logout: [];
}>();

const logoutConfirmVisible = ref(false);

const isExpired = computed(() => props.hasCookie && props.validity === "expired");
const isValid = computed(() => props.hasCookie && props.validity === "valid");

const displayNickname = computed(() => {
  if (props.nickname?.trim()) return props.nickname.trim();
  if (!props.hasCookie) return "未登录";
  if (isExpired.value) return "凭据已过期";
  return "凭据已保存";
});

const avatarFallbackChar = computed(() => {
  const name = props.nickname?.trim();
  return name ? name.slice(0, 1) : props.shortCode;
});

const statusLabel = computed(() => {
  if (!props.hasCookie) return "未登录";
  if (isExpired.value) return "已过期";
  if (isValid.value) return props.isVip === true ? "VIP" : props.isVip === null ? "会员待确认" : "已登录";
  return "待校验";
});

const statusTagType = computed<"default" | "warning" | "success">(() => {
  if (isExpired.value) return "warning";
  if (isValid.value && props.isVip !== true) return "success";
  return "default";
});

const statusTagColor = computed(() => {
  if (isValid.value && props.isVip === true) {
    return {
      color: "rgba(245, 158, 11, 0.15)",
      textColor: "#d97706",
    };
  }
  return undefined;
});

const metaText = computed(() => {
  if (props.userId?.trim()) {
    const suffix = isExpired.value
      ? " · 请刷新或重新登录"
      : props.checkedAtText
        ? ` · ${props.checkedAtText}`
        : "";
    return `UID ${props.userId.trim()}${suffix}`;
  }
  if (isExpired.value) return "凭据已失效，请刷新或重新登录";
  if (props.hasCookie) {
    return props.checkedAtText ? `已校验 · ${props.checkedAtText}` : "凭据已安全保存，点击刷新校验";
  }
  return props.emptyHint;
});
</script>

<style scoped lang="scss">
.tp-card {
  min-width: 0;
  padding: 14px 15px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 13px;
  transition: border-color 0.16s ease, background-color 0.16s ease;

  &:hover {
    border-color: var(--border-strong);
  }

  &.is-expired {
    border-color: rgba(245, 158, 11, 0.38);
  }
}

.tp-top {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  min-width: 0;
}

.tp-avatar-wrap {
  position: relative;
  width: 44px;
  height: 44px;
  flex-shrink: 0;
}

.tp-avatar-img,
.tp-avatar-fallback,
.tp-avatar-empty {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  display: grid;
  place-items: center;
}

.tp-avatar-img {
  display: block;
  object-fit: cover;
  background: var(--surface-card);
}

.tp-avatar-fallback {
  background: color-mix(in srgb, var(--src-color) 18%, var(--surface-card));
  color: var(--src-color);
  font-size: 15px;
  font-weight: 700;
}

.tp-avatar-empty {
  border: 1px dashed var(--border-strong);
  color: var(--text-tertiary);
  font-size: 12px;
  font-weight: 700;
}

.tp-source-badge {
  position: absolute;
  right: -3px;
  bottom: -3px;
  min-width: 20px;
  height: 18px;
  padding: 0 4px;
  border-radius: 6px;
  background: var(--src-color);
  color: #ffffff;
  font-size: 10px;
  font-weight: 800;
  letter-spacing: 0.2px;
  display: grid;
  place-items: center;
  border: 2px solid var(--surface-solid);
  box-shadow: 0 2px 6px rgba(0, 0, 0, 0.16);
}

.tp-info {
  flex: 1;
  min-width: 0;
}

.tp-name-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.tp-name-left {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.tp-code-pill {
  font-size: 11px;
  font-weight: 800;
  padding: 1px 6px;
  border-radius: 5px;
  color: var(--src-color);
  border: 1px solid color-mix(in srgb, var(--src-color) 42%, transparent);
  flex-shrink: 0;
  line-height: 1.4;
}

.tp-nickname {
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 700;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;

  &.is-muted {
    font-weight: 600;
    color: var(--text-secondary);
  }
}

.tp-meta {
  margin-top: 5px;
  color: var(--text-secondary);
  font-size: 12px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;

  &.is-warn {
    color: #d97706;
  }
}

.tp-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
}

.tp-foot-left,
.tp-foot-right {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.tp-mode-hint {
  font-size: 11.5px;
  color: var(--text-tertiary);
}
</style>
