import { createRouter, createWebHashHistory, createWebHistory, type RouteRecordRaw } from "vue-router";
import MainLayout from "../layout/MainLayout.vue";
import { consumeLegacyRedemptionRoute } from "./redemptionRoute";
import { consumeLegacySettingsRoute } from "./settingsRoute";
import { openLegacyMediaDetail } from "@/share/mediaDetailRoute";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { useUserStore } from "@/store/user";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";

const routes: Array<RouteRecordRaw> = [
  {
    path: "/",
    name: "Home",
    component: MainLayout,
    meta: { title: "PisaMusic" },
    children: [
      {
        path: "",
        name: "Index",
        component: () => import("../views/index.vue"),
        meta: { title: "PisaMusic" },
      },
      {
        path: "fm",
        name: "FmRadio",
        component: () => import("../views/fm/FmRadioView.vue"),
        meta: { title: "PisaMusic - FM电台" },
      },
      {
        path: "audio-analysis-lab",
        name: "AudioAnalysisLab",
        component: () => import("../views/AudioAnalysisLabView.vue"),
        meta: { title: "PisaMusic - 音频分析实验室" },
      },
      {
        path: "debugger",
        name: "Debugger",
        component: () => import("../views/debugger.vue"),
        meta: { title: "debugger" },
      },
      {
        path: "favorite",
        name: "Favorite",
        component: () => import("../views/favorite.vue"),
        meta: { title: "PisaMusic - 收藏" },
      },
      {
        path: "cloud",
        name: "CloudMusic",
        component: () => import("../views/cloud/CloudMusicView.vue"),
        meta: { title: "PisaMusic - 共享云盘" },
      },
      {
        path: "cloud/submit",
        name: "CloudMusicSubmit",
        component: () => import("../views/cloud/CloudSubmitPlaceholderView.vue"),
        meta: { title: "PisaMusic - 我要投稿" },
      },
      {
        path: "discover/listening",
        name: "ListeningFootprint",
        component: () => import("../views/discover/ListeningFootprintView.vue"),
        meta: { title: "PisaMusic - 听歌足迹" },
      },
      {
        path: "discover/checkin",
        name: "DiscoverCheckin",
        redirect: { path: "/discover", query: { tab: "checkin" } },
      },
      {
        path: "discover/qa",
        name: "DiscoverQa",
        redirect: (to) => ({
          path: "/discover",
          query: {
            tab: "faq",
            ...(typeof to.query.id === "string" && to.query.id ? { qaId: to.query.id } : {}),
          },
        }),
      },
      {
        path: "redeem",
        name: "Redemption",
        component: () => import("../views/redeem/RedeemView.vue"),
        meta: { title: "PisaMusic - 兑换码中心" },
      },
      {
        path: "concept-vip",
        name: "ConceptVip",
        component: () => import("../views/conceptVip/index.vue"),
        meta: { title: "PisaMusic - KLAUTO" },
      },
      {
        path: "credential-contribution",
        name: "CredentialContribution",
        component: () => import("../views/credentialContribution/index.vue"),
        meta: { title: "PisaMusic - 萤火计划" },
      },
      {
        path: "mine",
        name: "Mine",
        component: () => import("../views/mine/index.vue"),
        meta: { title: "PisaMusic - 我的" },
      },
      {
        path: "user/profile",
        name: "UserProfile",
        component: () => import("../views/user/ProfileView.vue"),
        meta: { title: "PisaMusic - 用户资料" },
      },
      {
        path: "user/editProfile",
        name: "EditUserProfile",
        component: () => import("../views/user/EditProfileView.vue"),
        meta: { title: "PisaMusic - 编辑用户资料" },
      },
      {
        path: "kg",
        name: "KgAccount",
        component: () => import("../views/cookieAccount/index.vue"),
        meta: { title: "PisaMusic - KG", source: "kg" },
      },
      {
        path: "wy",
        name: "WyAccount",
        component: () => import("../views/cookieAccount/index.vue"),
        meta: { title: "PisaMusic - WY", source: "wy" },
      },
      {
        path: "local-download",
        redirect: { path: "/mine", query: { tab: "local" } },
      },
      {
        path: "search",
        name: "Search",
        component: () => import("../views/search.vue"),
        meta: { title: "PisaMusic - 搜索" },
      },
      {
        path: "discover",
        name: "Discover",
        component: () => import("../views/Discover.vue"),
        meta: { title: "PisaMusic - 发现" },
      },
      {
        path: "web",
        name: "WebPage",
        component: () => import("../views/WebPage.vue"),
        meta: { title: "PisaMusic" },
      },
      {
        path: "setting",
        name: "Setting",
        component: () => import("../views/setting.vue"),
        meta: { title: "PisaMusic - 设置" },
      },
      {
        path: "about",
        redirect: { path: "/setting", query: { tab: "about" } },
      },
      {
        path: "playlist",
        name: "Playlist",
        component: () => import("../views/playlist.vue"),
        meta: { title: "PisaMusic - 歌单" },
      },
      {
        path: "ranking",
        name: "Ranking",
        component: () => import("../views/ranking/RankingView.vue"),
        meta: { title: "PisaMusic - 排行榜" },
      },
      {
        path: "ranking/albums",
        name: "RankingNewAlbums",
        component: () => import("../views/ranking/RankingNewAlbumsView.vue"),
        meta: { title: "PisaMusic - 新碟上架" },
      },
      {
        path: "ranking/detail",
        name: "RankingDetail",
        component: () => import("../views/ranking/RankingDetailView.vue"),
        meta: { title: "PisaMusic - 榜单详情" },
      },
      {
        path: "recommend/playlists",
        name: "RecommendPlaylists",
        component: () => import("../views/recommend/RecommendPlaylistPage.vue"),
        meta: { title: "PisaMusic - 推荐歌单" },
      },
      {
        path: "recommend/songs",
        name: "RecommendSongs",
        component: () => import("../views/recommend/RecommendSongPage.vue"),
        meta: { title: "PisaMusic - 推荐歌曲" },
      },
      {
        path: "playlist/detail",
        name: "PlaylistDetail",
        component: () => import("../components/playList/PlayListDetailLayout.vue"),
        meta: { title: "PisaMusic - 歌单详情" },
      },
      {
        path: "artist/:source/:id",
        name: "ArtistProfile",
        component: () => import("../views/artist/ArtistProfileView.vue"),
        meta: { title: "PisaMusic - 歌手主页" },
      },
      {
        path: "album/:source/:id",
        name: "AlbumDetail",
        component: () => import("../views/artist/AlbumDetailView.vue"),
        meta: { title: "PisaMusic - 专辑详情" },
      },
    ],
  },
  {
    path: "/:pathMatch(.*)*",
    component: MainLayout,
    meta: { title: "PisaMusic - 页面走丢了" },
    children: [
      {
        path: "",
        name: "NotFound",
        component: () => import("../components/404.vue"),
        meta: { title: "PisaMusic - 页面走丢了" },
      },
    ],
  },
];

const router = createRouter({
  history: import.meta.env.DEV ? createWebHistory() : createWebHashHistory(),
  routes,
});

router.beforeEach((to, from, next) => {
  const redemptionNavigation = consumeLegacyRedemptionRoute(to, from);
  if (redemptionNavigation !== undefined) {
    if (redemptionNavigation === false) next(false);
    else next(redemptionNavigation);
    return;
  }
  const settingsNavigation = consumeLegacySettingsRoute(to, from);
  if (settingsNavigation !== undefined) {
    if (settingsNavigation === false) next(false);
    else next(settingsNavigation);
    return;
  }
  if (to.path === "/media/detail") {
    openLegacyMediaDetail(to.query);
    next({ path: from.path && from.path !== "/media/detail" ? from.path : "/", query: from.path === "/media/detail" ? {} : from.query, replace: true });
    return;
  }
  const runtimeConfig = useRuntimeConfigStore();
  if (to.path === "/cloud" || to.path.startsWith("/cloud/")) {
    if (!runtimeConfig.guardModule("cloud_music")) {
      next(false);
      return;
    }
  } else if (to.path === "/credential-contribution") {
    if (!runtimeConfig.guardModule("firefly")) {
      next(false);
      return;
    }
  } else if (to.path === "/concept-vip") {
    if (!useUserStore().isLogin) {
      window.$message?.warning?.("请先登录后使用");
      useAccountLoginDialog().openAccountLogin();
      next(false);
      return;
    }
    if (!runtimeConfig.guardModule("kl_auto")) {
      next(false);
      return;
    }
  }
  if (to.meta.title) {
    document.title = `${to.meta.title}`;
  }
  next();
});

export default router;
