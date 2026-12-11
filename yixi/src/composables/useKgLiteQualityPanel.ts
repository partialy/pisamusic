import { computed, ref, watch, type ComputedRef, type Ref } from "vue";
import type { Song } from "@/types/song";
import type { KgLiteSongQualitiesDto } from "@/types/kgLite";
import type { QualityAccessOption } from "@/musicQuality/musicQualityPolicy";
import { applyKgLiteQualityStates } from "@/musicQuality/kgLiteQualityPanel";
import { getKgLiteSongQualities } from "@/utils/api/musicAPI";

/**
 * 酷狗概念版按需音质权限查询 Composable：
 * - 仅在音质面板展开时触发 GET /api/music/v2/kg-lite/song/qualities；
 * - 不在搜索或切歌时预取；
 * - 通过请求代次与当前曲目核对防止切歌/关闭面板后的过期响应覆盖。
 */
export function useKgLiteQualityPanel(
  currentSong: Ref<Song | null>,
  baseOptions: ComputedRef<QualityAccessOption[]>,
) {
  const loading = ref(false);
  const payload = ref<KgLiteSongQualitiesDto | null>(null);
  const queryFailed = ref(false);
  const hasFetched = ref(false);
  let requestSeq = 0;

  watch(
    () => [currentSong.value?.source, currentSong.value?.id, currentSong.value?.urlParam] as const,
    () => {
      requestSeq += 1;
      loading.value = false;
      payload.value = null;
      queryFailed.value = false;
      hasFetched.value = false;
    },
  );

  const options = computed<QualityAccessOption[]>(() => {
    const song = currentSong.value;
    if (!song || song.source !== "kg-lite") return baseOptions.value;
    if (!hasFetched.value) return baseOptions.value;
    return applyKgLiteQualityStates(baseOptions.value, payload.value, queryFailed.value).options;
  });

  const hint = computed(() => {
    const song = currentSong.value;
    if (!song || song.source !== "kg-lite") return "";
    if (loading.value) return "正在查询可用音质…";
    if (hasFetched.value && queryFailed.value) return "音质状态暂不可查，点击后由服务端判定";
    return "";
  });

  const handlePickerShow = async (show: boolean) => {
    if (!show) {
      requestSeq += 1;
      loading.value = false;
      return;
    }
    const song = currentSong.value;
    if (!song || song.source !== "kg-lite") return;
    const seq = ++requestSeq;
    const songId = song.id;
    loading.value = true;
    queryFailed.value = false;
    try {
      const dto = await getKgLiteSongQualities(song);
      if (seq !== requestSeq || currentSong.value?.source !== "kg-lite" || currentSong.value?.id !== songId) {
        return;
      }
      payload.value = dto;
      queryFailed.value = false;
      hasFetched.value = true;
    } catch {
      if (seq !== requestSeq || currentSong.value?.source !== "kg-lite" || currentSong.value?.id !== songId) {
        return;
      }
      payload.value = null;
      queryFailed.value = true;
      hasFetched.value = true;
    } finally {
      if (seq === requestSeq) {
        loading.value = false;
      }
    }
  };

  return {
    qualityOptions: options,
    qualityLoading: loading,
    qualityHint: hint,
    handleQualityPickerShow: handlePickerShow,
  };
}
