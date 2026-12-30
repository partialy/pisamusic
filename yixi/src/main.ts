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
import { installGlobalErrorCapture } from "./utils/globalErrorCapture";

const pinia = createPinia();
const app = createApp(App);

// 统一安装 Vue + window.error + window.unhandledrejection 全局异常捕获
installGlobalErrorCapture(app);

app.use(router);
app.use(pinia);

app.mount("#app");
