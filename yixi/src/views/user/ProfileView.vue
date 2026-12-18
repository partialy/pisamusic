<template>
  <div class="profile-page">
    <section v-if="isLogin" class="profile-shell">
      <div class="profile-hero">
        <n-avatar :src="avatarSrc" round :size="88" class="profile-avatar" />
        <div class="profile-title">
          <div style="display:flex;align-items:center;gap:8px;">
            <h1>{{ displayName }}</h1>
            <n-tag
              v-if="fireflyBadgeLabel"
              round
              size="small"
              :bordered="false"
              :color="fireflyBadgeColor"
            >
              {{ fireflyBadgeLabel }}
            </n-tag>
          </div>
          <p>{{ userInfo.email }}</p>
        </div>
        <div class="profile-actions">
          <n-button type="primary" round @click="goEdit">编辑资料</n-button>
          <n-button secondary round @click="openRedemptionDialog()">兑换码中心</n-button>
          <n-button secondary round @click="openSecurityDialog('change-email')">修改邮箱</n-button>
          <n-button secondary round @click="openSecurityDialog('change-password')">修改密码</n-button>
          <n-button tertiary round @click="openSecurityDialog('reset-password')">重置密码</n-button>
        </div>
      </div>

      <ContributorGrowthSummary v-if="userInfo.contributorGrowth" :growth="userInfo.contributorGrowth" :active="userInfo.isContributor === true" />
      <div class="profile-grid">
        <div class="info-item">
          <span>昵称</span>
          <strong>{{ displayName }}</strong>
        </div>
        <div class="info-item">
          <span>登录名</span>
          <strong>{{ userInfo.username }}</strong>
        </div>
        <div class="info-item">
          <span>用户 ID</span>
          <div class="info-value-actions">
            <strong>{{ userInfo.id }}</strong>
            <n-button text size="small" aria-label="复制用户 ID" @click="copyUserId">复制</n-button>
          </div>
        </div>
        <div class="info-item">
          <span>注册时间</span>
          <strong>{{ createdAtText }}</strong>
        </div>
        <div class="info-item">
          <span>手机号</span>
          <div class="info-value-actions">
            <strong>{{ phoneText }}</strong>
            <n-button text size="small" @click="openSecurityDialog('bind-phone')">
              {{ userInfo.phone ? "换绑" : "绑定" }}
            </n-button>
          </div>
        </div>
        <div class="info-item">
          <span>账号邮箱</span>
          <strong>{{ userInfo.email || "未绑定" }}</strong>
        </div>
        <div class="info-item">
          <span>性别</span>
          <strong>{{ genderText }}</strong>
        </div>
        <div class="info-item">
          <span>生日</span>
          <strong>{{ userInfo.birthday || "未填写" }}</strong>
        </div>
        <div class="info-item">
          <span>个性签名</span>
          <strong class="profile-bio">{{ userInfo.bio || "未填写" }}</strong>
        </div>
        <div v-if="accountVipActive" class="info-item vip-expiry-item">
          <span>特权到期时间</span>
          <strong>{{ vipExpiresAtText }}</strong>
        </div>
        <div class="info-item">
          <span>上次登录</span>
          <strong>{{ lastLoginAtText }}</strong>
        </div>
      </div>
    </section>

    <section v-else class="empty-state">
      <h1>登录账号后查看资料</h1>
      <p>账号资料包含 UUID、注册时间、昵称、邮箱和账号头像。</p>
      <n-button type="primary" round @click="openLogin">登录 / 注册</n-button>
    </section>
  </div>
</template>

<script setup lang="ts">
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { computed, h } from "vue";
import { useRouter } from "vue-router";
import { NAvatar, NButton, NTag } from "naive-ui";
import { storeToRefs } from "pinia";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import AccountSecurityDialog from "@/components/user/AccountSecurityDialog.vue";
import ContributorGrowthSummary from "@/components/user/ContributorGrowthSummary.vue";
import { useUserStore } from "@/store";
import { accountGenderOptions, formatFireflyBadgeLabel, getAccountDisplayName, isSystemVipActive } from "@/types/account";
import avatarImg from "@/assets/pisamusic_icon_1024.png";

defineOptions({ name: "UserProfileView" });

type SecurityMode = InstanceType<typeof AccountSecurityDialog>["$props"]["mode"];

const { openRedemptionDialog } = useRedemptionDialog();
const router = useRouter();
const userStore = useUserStore();
const { isLogin, userInfo } = storeToRefs(userStore);
const { openAccountLogin: openLogin } = useAccountLoginDialog();

const displayName = computed(() => getAccountDisplayName(userInfo.value));
const fireflyBadgeLabel = computed(() => formatFireflyBadgeLabel(userInfo.value));
const fireflyBadgeColor = {
  color: "rgba(245, 158, 11, 0.16)",
  textColor: "#d97706",
};
const avatarSrc = computed(() => userInfo.value.avatarUrl || userInfo.value.avatar || avatarImg);
const createdAtText = computed(() => formatTime(userInfo.value.createdAt));
const lastLoginAtText = computed(() => formatTime(userInfo.value.lastLoginAt));
const phoneText = computed(() => userInfo.value.phone?.replace(/^(\d{3})\d{4}(\d{4})$/, "$1****$2") || "未绑定");
const genderText = computed(() => accountGenderOptions.find(item => item.value === userInfo.value.gender)?.label ?? "未填写");
const accountVipActive = computed(() => isSystemVipActive(userStore));
const vipExpiresAtText = computed(() => formatTime(userInfo.value.vipExpiresAt ?? 0));

function goEdit() {
  router.push("/user/editProfile");
}

function openSecurityDialog(mode: SecurityMode) {
  const modal = window.$modal.create({
    style: { borderRadius: "var(--radius-control)" },
    preset: "dialog",
    closable: true,
    showIcon: false,
    content: () =>
      h(AccountSecurityDialog, {
        mode,
        onDone: () => modal.destroy(),
      }),
  });
}

async function copyUserId() {
  if (!userInfo.value.id) return;
  try {
    await navigator.clipboard.writeText(userInfo.value.id);
    window.$message.success("用户 ID 已复制");
  } catch {
    window.$message.error("复制失败");
  }
}

function formatTime(value?: number | null) {
  if (!value) return "-";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "-";
  return date.toLocaleString();
}
</script>

<style lang="scss" scoped>
.profile-page {
  min-height: 100%;
  padding: 28px;
}

.profile-shell,
.empty-state {
  width: min(980px, 100%);
  margin: 0 auto;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-card);
}

.profile-shell {
  padding: 26px;
}

.profile-hero {
  display: flex;
  align-items: center;
  gap: 18px;
  padding-bottom: 24px;
  border-bottom: 1px solid var(--border-subtle);
}

.profile-avatar {
  box-shadow: 0 12px 28px rgba(40, 151, 255, 0.18);

  :deep(img) {
    object-fit: cover;
  }
}

.profile-title {
  min-width: 0;
  flex: 1;

  h1 {
    margin: 0;
    color: var(--text-primary);
    font-size: 26px;
    font-weight: 800;
  }

  p {
    margin: 6px 0 0;
    color: var(--text-secondary);
    font-size: 14px;
  }
}

.profile-actions {
  display: flex;
  flex-wrap: nowrap;
  justify-content: flex-end;
  gap: 10px;
  min-width: 470px;

  :deep(.n-button) {
    min-width: 92px;
    white-space: nowrap;
  }
}

.profile-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
  margin-top: 22px;
}

.info-item {
  min-width: 0;
  padding: 16px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);

  span {
    display: block;
    color: var(--text-secondary);
    font-size: 12px;
  }

  strong {
    display: block;
    margin-top: 8px;
    color: var(--text-primary);
    font-size: 14px;
    word-break: break-all;
  }
}

.profile-bio {
  white-space: pre-wrap;
}

.info-value-actions {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;

  .n-button {
    flex-shrink: 0;
  }
}

.vip-expiry-item {
  border: 1px solid rgba(215, 166, 46, 0.42);
  background: linear-gradient(145deg, rgba(255, 242, 173, 0.24), rgba(216, 157, 33, 0.1));

  span,
  strong {
    color: #b77900;
  }
}

.empty-state {
  padding: 42px;
  text-align: center;

  h1 {
    margin: 0;
    color: var(--text-primary);
    font-size: 24px;
  }

  p {
    margin: 10px 0 22px;
    color: var(--text-secondary);
  }
}

@media (max-width: 720px) {
  .profile-hero,
  .profile-actions {
    align-items: stretch;
    flex-direction: column;
  }

  .profile-actions {
    min-width: 0;
    max-width: none;
  }

  .profile-grid {
    grid-template-columns: 1fr;
  }
}
</style>
