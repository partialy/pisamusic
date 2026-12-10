import { createApp } from "vue";
import App from "./App.vue";
import "./base.css";
import "./styles/theme.tokens.css";
import "./styles/appModal.css";
import "./styles/batchToolbar.css";
import "./styles/theme.color.css";
import "./styles/theme.image.css";
import "./styles/theme.refreshed.css";
import "./styles/theme.main-player.css";
import "./anim.scss";
import { createPinia } from "pinia";
import router from "./router";
import electronAPI from "./utils/electron";
import { getUserErrorMessage } from "./utils/userErrorMessage";

const pinia = createPinia();
const app = createApp(App);

// Vue 全局错误处理器
app.config.errorHandler = (error, _vm, info) => {
  console.error("Vue 全局错误:", error, info);
  window.$notification?.error({
    title: getUserErrorMessage(error),
    duration: 5000,
  });
  if (window.electronAPI) {
    void electronAPI.reportError(error, {
      scope: "vue",
      info,
      status: error && typeof error === "object" && "status" in error ? error.status : undefined,
    });
  }
};

app.use(router);
app.use(pinia);

app.mount("#app");
