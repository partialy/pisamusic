
import { defineStore } from "pinia";

let fullscreenTransition: Promise<void> | undefined;

export const useCommonStore = defineStore("common", {
  state: () => {
    return {
      isDarkMode: false,
      showPlayer: false,
    };
  },
  actions: {
    toggleDarkMode() {
      this.isDarkMode = !this.isDarkMode;
    },
    openPlayer() {
      this.showPlayer = true;
    },
    async hidePlayer() {
      if (fullscreenTransition || document.fullscreenElement === document.documentElement) {
        await this.exitPlayerFullscreen();
        if (document.fullscreenElement === document.documentElement) return;
      }
      this.showPlayer = false;
    },

    togglePlayerFullscreen() {
      if (!this.showPlayer || fullscreenTransition) return;
      if (document.fullscreenElement === document.documentElement) return this.exitPlayerFullscreen();

      fullscreenTransition = document.documentElement.requestFullscreen()
        .catch(() => { window.$message?.error("进入全屏失败，请重试"); })
        .finally(() => { fullscreenTransition = undefined; });
      return fullscreenTransition;
    },

    async exitPlayerFullscreen() {
      if (fullscreenTransition) await fullscreenTransition;
      if (fullscreenTransition || document.fullscreenElement !== document.documentElement) return fullscreenTransition;

      fullscreenTransition = document.exitFullscreen()
        .catch(() => { window.$message?.error("退出全屏失败，请重试"); })
        .finally(() => { fullscreenTransition = undefined; });
      return fullscreenTransition;
    },
  },
});
