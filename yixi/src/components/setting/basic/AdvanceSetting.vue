<template>
  <div class="settings-stack advance-setting">
    <CustomSourceSettings v-if="runtimeConfig.hasModule('custom_source')" data-setting-id="custom-source" />
    <ClientLogSection data-setting-id="logs" />
    <SettingSection data-setting-id="analysis-slot" title="音频分析实验室" description="查看当前歌曲实时波形、频谱、节拍与采样质量。">
      <template #actions><n-button secondary @click="openAudioAnalysisLab">打开实验室</n-button></template>
    </SettingSection>

    <template v-if="isDev">
      <SettingSection title="Cookie 调试" description="查看本地 Cookie 请求头、使用 Cookie 请求用户信息，并导出 KG/WY Cookie JSON 文件。">
        <template #actions>
          <n-button secondary :loading="cookieExporting" @click="exportCookies">
            导出 Cookie 文件
          </n-button>
        </template>

        <div class="debug-actions">
          <n-button secondary @click="showCookie('kg')">查看 KG Cookie</n-button>
          <n-button secondary @click="showCookie('wy')">查看 WY Cookie</n-button>
          <n-button type="primary" secondary :loading="cookieApiLoading === 'kg'" @click="testCookieApi('kg')">
            KG /user/detail
          </n-button>
          <n-button type="primary" secondary :loading="cookieApiLoading === 'wy'" @click="testCookieApi('wy')">
            WY /user/account
          </n-button>
        </div>

        <n-input
          class="debug-output"
          type="textarea"
          readonly
          :autosize="{ minRows: 8, maxRows: 18 }"
          :value="cookieDebugOutput"
          placeholder="Cookie 调试结果会显示在这里" />
      </SettingSection>
    </template>
  </div>
</template>

<script setup lang="ts">
import SettingSection from "../SettingSection.vue";
import { ref } from "vue";
import { NButton, NInput } from "naive-ui";
import {
  exportCookieFiles,
  getCookieDebugUserInfo,
  getUserCookie,
  type CookieSource,
} from "@/utils/api/cookieMusicAPI";
import { storeToRefs } from "pinia";
import { useRouter } from "vue-router";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import ClientLogSection from "./ClientLogSection.vue";
import CustomSourceSettings from "@/components/customSource/CustomSourceSettings.vue";

const router = useRouter();
const { closeSettingsDialog } = useSettingsDialog();
const runtimeConfig = useRuntimeConfigStore();
const { isDev } = storeToRefs(runtimeConfig);

function openAudioAnalysisLab() {
  closeSettingsDialog();
  void router.push("/audio-analysis-lab");
}

const cookieExporting = ref(false);
const cookieApiLoading = ref<CookieSource | "">("");
const cookieDebugOutput = ref("");

async function showCookie(source: CookieSource) {
  const cookie = await getUserCookie(source);
  cookieDebugOutput.value = [
    `${sourceLabel(source)} Cookie 请求头`,
    "",
    cookie.trim() || "（当前为空）",
  ].join("\n");
}

async function testCookieApi(source: CookieSource) {
  cookieApiLoading.value = source;
  cookieDebugOutput.value = `${sourceLabel(source)} Cookie 接口请求中...`;
  try {
    const result = await getCookieDebugUserInfo(source);
    cookieDebugOutput.value = [
      `${sourceLabel(source)} ${result.endpoint}`,
      `HTTP ${result.httpStatus} ok=${result.ok}`,
      "",
      "--- body ---",
      prettyJson(result.body),
      "",
      "--- cookieHeaderForNextRequest ---",
      result.cookieHeaderForNextRequest || "（当前为空）",
    ].join("\n");
  } catch (error) {
    cookieDebugOutput.value = error instanceof Error ? error.stack || error.message : String(error);
  } finally {
    cookieApiLoading.value = "";
  }
}

async function exportCookies() {
  cookieExporting.value = true;
  try {
    const result = await exportCookieFiles();
    if (!result.exported) {
      window.$message.info("没有可导出的 Cookie 文件");
      return;
    }
    window.$notification?.success({
      title: "Cookie 导出完成",
      content: `已导出：${result.exportedFiles.join("、")}`,
      duration: 2200,
    });
    cookieDebugOutput.value = [
      "Cookie 文件导出完成",
      `目录：${result.directory}`,
      `已导出：${result.exportedFiles.join(", ") || "-"}`,
      `已跳过：${result.skippedFiles.join(", ") || "-"}`,
    ].join("\n");
  } finally {
    cookieExporting.value = false;
  }
}

function sourceLabel(source: CookieSource) {
  return source === "kg" ? "KG" : "WY";
}

function prettyJson(value: unknown) {
  try {
    return JSON.stringify(value ?? null, null, 2);
  } catch {
    return String(value);
  }
}
</script>

<style lang="scss" scoped>
@use "../settingLayout.scss";
.debug-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}

.debug-output {
  :deep(textarea) {
    font-family: Consolas, "Courier New", monospace;
    font-size: 12px;
    line-height: 1.5;
  }
}
</style>
