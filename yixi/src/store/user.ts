import { defineStore } from "pinia";
import type { AccountUser, PublicAccountSession as AccountSession } from "@/types/account";
import electronAPI from "@/utils/electron";

export type PMUserInfo = AccountUser;

type AccountProfileUpdatePayload = Parameters<typeof window.electronAPI.updateAccountProfile>[0];

function emptyUser(): PMUserInfo {
  return {
    id: "",
    username: "",
    nickname: "",
    email: "",
    avatar: "",
    avatarKey: "default",
    avatarUrl: "",
    createdAt: 0,
    vip: false,
    vipExpiresAt: null,
    vipLevel: 1,
    usernameChangesRemainingToday: 5,
  };
}

export const useUserStore = defineStore("user", {
  state: () => ({
    userInfo: emptyUser(),
    isLogin: false,
    identityRevision: -1,
    kgID: "",
    wyID: "",
  }),
  actions: {
    async init(localMode = false) {
      electronAPI.onAccountIdentityChanged(() => {
        void electronAPI.getAccountSession().then(session => this.applySession(session));
      });
      this.kgID = localStorage.getItem("kguid") || "";
      this.wyID = localStorage.getItem("wyuid") || "";
      if (localMode) {
        this.applySession(await electronAPI.getAccountSession());
        return;
      }
      try {
        this.applySession(await electronAPI.refreshAccountSession());
      } catch {
        this.applySession(await electronAPI.getAccountSession());
      }
    },

    applySession(session: AccountSession) {
      if (session.identityRevision < this.identityRevision) return;
      this.identityRevision = session.identityRevision;
      this.isLogin = Boolean(session?.loggedIn && session.user.id);
      this.userInfo = this.isLogin ? { ...session.user } : emptyUser();
    },

    setSession(session: AccountSession) {
      this.applySession(session);
    },

    async updateProfile(payload: AccountProfileUpdatePayload) {
      const session = await electronAPI.updateAccountProfile(payload);
      this.applySession(session);
      return session;
    },

    async logout() {
      this.applySession(await electronAPI.logoutAccount());
    },
  },
});
