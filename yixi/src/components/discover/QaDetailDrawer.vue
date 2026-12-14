<template>
  <n-drawer
    :show="qaStore.detailOpen"
    :width="500"
    placement="right"
    :close-on-esc="true"
    :mask-closable="true"
    @update:show="handleDrawerVisibleChange">
    <div class="qa-drawer-shell">
      <header class="qa-drawer-head">
        <div class="qa-drawer-head-row">
          <h3 class="qa-drawer-title">{{ drawerTitle }}</h3>
          <button
            type="button"
            class="qa-drawer-close"
            aria-label="关闭"
            @click="emit('close')">
            <X :size="18" />
          </button>
        </div>
        <div v-if="metaLine" class="qa-drawer-meta">
          <span>{{ metaLine }}</span>
        </div>
      </header>

      <div ref="bodyScrollRef" class="qa-drawer-body" @scroll="handleBodyScroll">
        <div v-if="qaStore.detailLoading && !qaStore.detail" class="qa-detail-state">
          <n-spin size="medium" />
          <span>正在加载问答详情…</span>
        </div>

        <div v-else-if="qaStore.detailNotFound" class="qa-detail-state">
          <span>该问答已撤下，暂不可查看。</span>
        </div>

        <div v-else-if="qaStore.detailError && !qaStore.detail" class="qa-detail-state">
          <span>{{ qaStore.detailError }}</span>
          <n-button
            v-if="qaStore.activeQaId"
            size="small"
            secondary
            @click="qaStore.openDetail(qaStore.activeQaId)">
            重试
          </n-button>
        </div>

        <template v-else-if="qaStore.detail">
          <div
            class="qa-answer-flow"
            :class="{ 'has-divider': isCommentable }">
            <template v-for="(block, idx) in contentBlocks" :key="`${block.sort}-${block.type}-${idx}`">
              <template v-if="block.type === 'image'">
                <span
                  v-if="block.content"
                  class="qa-flow-image"
                  @click="openPreview(block.content, block.alt)">
                  <img :src="block.content" :alt="block.alt || '问答图片'" />
                </span>
                <span v-else class="qa-flow-image-fallback">
                  图片暂不可用{{ block.alt ? `（${block.alt}）` : "" }}
                </span>
                <br v-for="n in imageExtraBreaks(block.end_wrap)" :key="`img-br-${idx}-${n}`" />
              </template>

              <template v-else>
                <button
                  v-if="block.action"
                  type="button"
                  class="qa-inline-action"
                  :class="{
                    'is-link': shouldUnderlineQaAction(block.action),
                    bold: block.bold !== false,
                    italic: block.italic,
                  }"
                  :disabled="executingAction"
                  :style="{ color: resolveQaColor(block.color) || 'var(--color-primary)' }"
                  @click="handleInlineAction(block.action)">
                  <span>{{ block.content }}</span>
                  <Copy v-if="isCopyQaAction(block.action)" :size="13" class="qa-copy-ico" />
                </button>
                <span
                  v-else-if="block.unsupportedAction"
                  class="qa-inline-text is-highlight-fallback"
                  :class="{ italic: block.italic }"
                  :style="{ color: resolveQaColor(block.color) || 'var(--color-primary)' }">
                  {{ block.content }}
                </span>
                <span
                  v-else
                  class="qa-inline-text"
                  :class="{ bold: block.bold, italic: block.italic }"
                  :style="block.color ? { color: resolveQaColor(block.color) } : undefined">
                  {{ block.content }}
                </span>
                <br v-for="n in textBreaks(block.end_wrap)" :key="`txt-br-${idx}-${n}`" />
              </template>
            </template>
          </div>

          <section v-if="isCommentable" class="qa-comments-section">
            <div class="qa-comments-title">
              评论<span v-if="displayCommentCount > 0"> {{ displayCommentCount }}</span>
            </div>

            <div v-if="qaStore.commentsLoading && qaStore.comments.length === 0" class="qa-comments-empty">
              <n-spin size="small" />
            </div>

            <div v-else-if="qaStore.commentsError && qaStore.comments.length === 0" class="qa-comments-empty">
              <span>{{ qaStore.commentsError }}</span>
              <n-button
                size="tiny"
                secondary
                @click="qaStore.loadComments(qaStore.detail.id, { reset: true })">
                重试
              </n-button>
            </div>

            <div v-else-if="qaStore.comments.length === 0" class="qa-comments-empty">
              暂无评论
            </div>

            <div v-else class="qa-comment-list">
              <div v-for="comment in qaStore.comments" :key="comment.id" class="cmt-item">
                <div class="cmt-avatar">{{ avatarInitial(comment.authorName) }}</div>
                <div class="cmt-main">
                  <div class="cmt-name-row">
                    <span class="cmt-name">{{ comment.authorName }}</span>
                    <span v-if="comment.isOfficial" class="cmt-tag official">官方</span>
                  </div>
                  <div class="cmt-body" :class="{ 'is-hidden': comment.hidden }">
                    {{ comment.hidden ? "该评论已隐藏" : comment.content }}
                  </div>
                  <div class="cmt-meta">
                    <span>{{ formatQaRelativeTime(comment.createdAt) }}</span>
                    <button
                      v-if="!comment.hidden"
                      type="button"
                      class="cmt-reply-btn"
                      @click="handleReplyClick(comment.id, comment.id, comment.authorName)">
                      回复
                    </button>
                  </div>

                  <div
                    v-if="comment.replies.length > 0 || comment.hasMoreReplies"
                    class="cmt-sub-box">
                    <div v-for="reply in comment.replies" :key="reply.id" class="cmt-sub-row">
                      <div class="cmt-sub-line">
                        <span class="cmt-sub-author">{{ reply.authorName }}</span>
                        <span v-if="reply.isOfficial" class="cmt-tag official">官方</span>
                        <template v-if="reply.replyToName">
                          <span> 回复 </span>
                          <span class="cmt-sub-target">@{{ reply.replyToName }}</span>
                        </template>
                        <span>：</span>
                        <span :class="{ 'is-hidden': reply.hidden }">
                          {{ reply.hidden ? "该评论已隐藏" : reply.content }}
                        </span>
                      </div>
                      <div class="cmt-sub-meta">
                        <span>{{ formatQaRelativeTime(reply.createdAt) }}</span>
                        <button
                          v-if="!reply.hidden"
                          type="button"
                          class="cmt-reply-btn"
                          @click="handleReplyClick(comment.id, reply.id, reply.authorName)">
                          回复
                        </button>
                      </div>
                    </div>

                    <button
                      v-if="comment.hasMoreReplies"
                      type="button"
                      class="cmt-expand-btn"
                      :disabled="Boolean(qaStore.loadingRepliesById[comment.id])"
                      @click="qaStore.loadMoreReplies(comment.id)">
                      {{
                        qaStore.loadingRepliesById[comment.id]
                          ? "正在展开…"
                          : remainingRepliesLabel(comment.replyCount, comment.replies.length)
                      }}
                    </button>
                  </div>
                </div>
              </div>

              <div v-if="qaStore.commentsHasMore" class="qa-comments-more">
                <n-button
                  size="small"
                  secondary
                  :loading="qaStore.commentsLoadingMore"
                  @click="qaStore.loadComments(qaStore.detail.id, { reset: false })">
                  加载更多评论
                </n-button>
              </div>
            </div>
          </section>
        </template>
      </div>

      <footer v-if="showComposer" class="qa-drawer-foot">
        <div v-if="qaStore.replyTarget" class="qa-reply-banner">
          <span>回复 @{{ qaStore.replyTarget.authorName }}</span>
          <button type="button" class="qa-reply-cancel" @click="qaStore.clearReplyTarget()">
            取消
          </button>
        </div>

        <div class="qa-composer-row">
          <input
            ref="commentInputRef"
            :value="qaStore.commentDraft"
            type="text"
            maxlength="500"
            class="qa-composer-input"
            :placeholder="composerPlaceholder"
            :disabled="qaStore.commentSubmitting"
            @focus="handleCommentFocus"
            @input="qaStore.setCommentDraft(($event.target as HTMLInputElement).value)"
            @keydown.enter.prevent="handleSendComment" />
          <n-button
            type="primary"
            class="qa-send-btn"
            :loading="qaStore.commentSubmitting"
            :disabled="userStore.isLogin && !qaStore.commentDraft.trim()"
            @click="handleSendComment">
            发送
          </n-button>
        </div>
      </footer>
    </div>
  </n-drawer>

  <Teleport to="body">
    <div
      v-if="previewImageUrl"
      class="qa-lightbox"
      role="dialog"
      aria-modal="true"
      @click.self="closePreview">
      <img :src="previewImageUrl" :alt="previewImageAlt || '图片预览'" class="qa-lightbox-img" />
      <n-button secondary size="small" class="qa-lightbox-close" @click="closePreview">关闭</n-button>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { NButton, NDrawer, NSpin } from "naive-ui";
import { Copy, X } from "lucide-vue-next";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { selectAction, type ActionBinding } from "@/action/protocol";
import { useActionDialogs } from "@/action/actionDialogs";
import { isDesktopOverlayAction } from "@/action/actionOverlayCoordinator";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useQaStore, useUserStore } from "@/store";
import {
  clampEndWrap,
  formatQaRelativeTime,
  isCopyQaAction,
  isRouteLeavingDesktopAction,
  normalizeQaContentBlocks,
  resolveQaColor,
  shouldUnderlineQaAction,
} from "@/utils/qaContent";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

defineOptions({ name: "QaDetailDrawer" });

const emit = defineEmits<{
  close: [];
  beforeRouteLeave: [];
}>();

const router = useRouter();
const qaStore = useQaStore();
const userStore = useUserStore();
const { openAccountLogin } = useAccountLoginDialog();

const bodyScrollRef = ref<HTMLElement | null>(null);
const commentInputRef = ref<HTMLInputElement | null>(null);
const executingAction = ref(false);
const previewImageUrl = ref("");
const previewImageAlt = ref("");

const isCommentable = computed(() => qaStore.detail?.permission === "commentable");
const showComposer = computed(
  () => Boolean(qaStore.detail && !qaStore.detailNotFound && isCommentable.value),
);

const drawerTitle = computed(() => {
  if (qaStore.detailNotFound) return "内容已不可访问";
  return qaStore.detail?.title || "问答详情";
});

function formatDetailDate(timestamp?: number | null): string {
  if (!timestamp || !Number.isFinite(timestamp) || timestamp <= 0) return "";
  const date = new Date(timestamp);
  if (Number.isNaN(date.getTime())) return "";
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

const metaLine = computed(() => {
  const detail = qaStore.detail;
  if (!detail || qaStore.detailNotFound) return "";
  const dateText = formatDetailDate(detail.answeredAt || detail.updatedAt);
  if (detail.isOfficial) return dateText;
  const asker = detail.askerName?.trim();
  if (asker && dateText) return `${asker} · ${dateText}`;
  return asker || dateText;
});

const contentBlocks = computed(() =>
  normalizeQaContentBlocks(qaStore.detail?.content, qaStore.detail?.answer),
);

const displayCommentCount = computed(() => {
  const detail = qaStore.detail;
  if (!detail) return 0;
  return Math.max(detail.commentCount, qaStore.commentsTotal);
});

const composerPlaceholder = computed(() => {
  if (!userStore.isLogin) return "登录后发表评论";
  if (qaStore.replyTarget) return `回复 @${qaStore.replyTarget.authorName}…`;
  return "写评论…";
});

function textBreaks(endWrap?: number): number {
  return clampEndWrap(endWrap, 0);
}

function imageExtraBreaks(endWrap?: number): number {
  const wrap = clampEndWrap(endWrap, 1);
  return Math.max(0, wrap - 1);
}

function avatarInitial(name: string): string {
  const trimmed = name.trim();
  return trimmed ? trimmed.slice(0, 1).toUpperCase() : "友";
}

function remainingRepliesLabel(total: number, loaded: number): string {
  const remain = Math.max(0, total - loaded);
  return remain > 0 ? `展开其余 ${remain} 条回复 ›` : "展开更多回复 ›";
}

function handleDrawerVisibleChange(visible: boolean) {
  if (!visible) emit("close");
}

function handleBodyScroll() {
  if (bodyScrollRef.value) {
    qaStore.setDrawerScrollTop(bodyScrollRef.value.scrollTop);
  }
}

watch(
  () => [qaStore.detailOpen, qaStore.detailLoading, qaStore.detail?.id] as const,
  ([open, loading]) => {
    if (!open || loading) return;
    const targetTop = qaStore.drawerScrollTop;
    void nextTick(() => {
      requestAnimationFrame(() => {
        if (bodyScrollRef.value) {
          bodyScrollRef.value.scrollTop = targetTop;
        }
      });
    });
  },
);

function openPreview(url: string, alt?: string) {
  previewImageUrl.value = url;
  previewImageAlt.value = alt || "";
}

function closePreview() {
  previewImageUrl.value = "";
  previewImageAlt.value = "";
}

function handleKeydown(event: KeyboardEvent) {
  if (event.key === "Escape" && previewImageUrl.value) {
    event.stopPropagation();
    closePreview();
  }
}

onMounted(() => {
  window.addEventListener("keydown", handleKeydown, true);
});

onBeforeUnmount(() => {
  window.removeEventListener("keydown", handleKeydown, true);
});

async function handleInlineAction(action: ActionBinding) {
  if (executingAction.value) return;
  executingAction.value = true;
  try {
    const uri = selectAction(action, "desktop");
    const leaving = isRouteLeavingDesktopAction(action);
    const overlay = !leaving && isDesktopOverlayAction(action);
    const savedTop = bodyScrollRef.value?.scrollTop ?? qaStore.drawerScrollTop;
    if (leaving) {
      qaStore.prepareReturnFromAction(savedTop);
      emit("beforeRouteLeave");
    } else if (overlay) {
      useActionDialogs().pushOverlayDismiss(() => {
        void nextTick(() => {
          if (bodyScrollRef.value) bodyScrollRef.value.scrollTop = savedTop;
        });
      });
    }
    const result = await executeDesktopAction(uri, router);
    if (!result.success) {
      if (leaving) {
        qaStore.consumePendingRestore();
      }
      if (result.message) {
        window.$message?.warning?.(result.message);
      }
    }
  } catch (error) {
    window.$message?.warning?.(getUserErrorMessage(error));
  } finally {
    executingAction.value = false;
  }
}

function handleCommentFocus(event: FocusEvent) {
  if (!userStore.isLogin) {
    (event.target as HTMLInputElement).blur();
    openAccountLogin();
  }
}

function handleReplyClick(rootCommentId: string, replyToCommentId: string, authorName: string) {
  if (!userStore.isLogin) {
    openAccountLogin();
    return;
  }
  qaStore.setReplyTarget({ rootCommentId, replyToCommentId, authorName });
  void nextTick(() => {
    commentInputRef.value?.focus();
  });
}

async function handleSendComment() {
  if (!userStore.isLogin) {
    openAccountLogin();
    return;
  }
  if (!qaStore.commentDraft.trim()) return;
  const ok = await qaStore.submitComment();
  if (ok) {
    window.$message?.success?.("评论已发送");
  }
}
</script>

<style scoped>
.qa-drawer-shell {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--surface-elevated, var(--surface-card));
  color: var(--text-primary);
}

.qa-drawer-head {
  padding: 20px 22px 15px;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.qa-drawer-head-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.qa-drawer-title {
  margin: 0;
  flex: 1;
  min-width: 0;
  font-size: 17px;
  font-weight: 800;
  line-height: 1.42;
  color: var(--text-primary);
  user-select: text;
}

.qa-drawer-close {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  border: none;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  flex-shrink: 0;
  transition: background-color 0.14s ease, color 0.14s ease;
}

.qa-drawer-close:hover {
  background: var(--surface-muted, var(--surface-input));
  color: var(--text-primary);
}

.qa-drawer-meta {
  margin-top: 7px;
  font-size: 12px;
  color: var(--text-tertiary, var(--text-secondary));
}

.qa-drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 20px 22px 28px;
}

.qa-detail-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding: 72px 20px;
  text-align: center;
  font-size: 13.5px;
  color: var(--text-secondary);
}

.qa-answer-flow {
  font-size: 14px;
  line-height: 1.8;
  color: var(--text-primary);
  word-break: break-word;
  white-space: pre-wrap;
  padding-bottom: 20px;
  user-select: text;
}

.qa-answer-flow.has-divider {
  border-bottom: 1px solid var(--border-subtle);
}

.qa-inline-text.bold,
.qa-inline-action.bold,
.qa-inline-text.is-highlight-fallback {
  font-weight: 700;
}

.qa-inline-text.italic,
.qa-inline-action.italic {
  font-style: italic;
}

.qa-inline-action {
  display: inline;
  padding: 0;
  border: none;
  background: transparent;
  font: inherit;
  font-weight: 600;
  cursor: pointer;
  vertical-align: baseline;
  white-space: inherit;
}

.qa-inline-action:hover {
  opacity: 0.82;
}

.qa-inline-action.is-link {
  text-decoration: underline;
  text-decoration-thickness: 1px;
  text-underline-offset: 3px;
}

.qa-copy-ico {
  display: inline-block;
  vertical-align: -2px;
  margin-left: 3px;
}

.qa-flow-image {
  display: block;
  margin: 12px 0;
  border-radius: 12px;
  overflow: hidden;
  border: 1px solid var(--border-subtle);
  background: var(--surface-muted, var(--surface-input));
  cursor: zoom-in;
}

.qa-flow-image img {
  display: block;
  width: 100%;
  height: auto;
  max-height: 380px;
  object-fit: contain;
}

.qa-flow-image-fallback {
  display: block;
  margin: 12px 0;
  padding: 20px 14px;
  border-radius: 10px;
  border: 1px dashed var(--border-subtle);
  text-align: center;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.qa-comments-section {
  padding-top: 18px;
}

.qa-comments-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--text-primary);
  margin-bottom: 12px;
}

.qa-comments-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 24px 0;
  font-size: 13px;
  color: var(--text-secondary);
}

.cmt-item {
  display: flex;
  gap: 11px;
  padding: 12px 0;
  border-bottom: 1px solid var(--border-subtle);
}

.cmt-item:last-child {
  border-bottom: none;
}

.cmt-avatar {
  width: 30px;
  height: 30px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--color-primary) 14%, transparent);
  color: var(--color-primary);
  font-size: 12px;
  font-weight: 800;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.cmt-main {
  flex: 1;
  min-width: 0;
}

.cmt-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.cmt-name {
  font-size: 13px;
  font-weight: 700;
  color: var(--text-primary);
}

.cmt-tag.official {
  font-size: 10px;
  font-weight: 700;
  padding: 1px 5px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--color-primary) 13%, transparent);
  color: var(--color-primary);
}

.cmt-body {
  margin-top: 4px;
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--text-primary);
  word-break: break-word;
  white-space: pre-wrap;
  user-select: text;
}

.cmt-body.is-hidden,
.cmt-sub-line .is-hidden {
  color: var(--text-tertiary, var(--text-secondary));
  font-size: 12.5px;
}

.cmt-meta {
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 14px;
  font-size: 11.5px;
  color: var(--text-tertiary, var(--text-secondary));
}

.cmt-reply-btn {
  border: none;
  background: transparent;
  padding: 0;
  font: inherit;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-secondary);
  cursor: pointer;
}

.cmt-reply-btn:hover {
  color: var(--color-primary);
}

.cmt-sub-box {
  margin-top: 9px;
  padding: 9px 12px;
  border-radius: 10px;
  background: var(--surface-muted, var(--surface-input));
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.cmt-sub-line {
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--text-primary);
  word-break: break-word;
  user-select: text;
}

.cmt-sub-author {
  font-weight: 700;
  margin-right: 4px;
}

.cmt-sub-target {
  color: var(--color-primary);
  font-weight: 600;
}

.cmt-sub-meta {
  margin-top: 3px;
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 11px;
  color: var(--text-tertiary, var(--text-secondary));
}

.cmt-expand-btn {
  border: none;
  background: transparent;
  padding: 0;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  color: var(--color-primary);
  text-align: left;
  cursor: pointer;
}

.cmt-expand-btn:disabled {
  opacity: 0.6;
  cursor: default;
}

.qa-comments-more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}

.qa-drawer-foot {
  flex-shrink: 0;
  padding: 12px 20px 16px;
  border-top: 1px solid var(--border-subtle);
  background: var(--surface-elevated, var(--surface-card));
}

.qa-reply-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px;
  border-radius: 8px;
  background: color-mix(in srgb, var(--color-primary) 12%, transparent);
  color: var(--color-primary);
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 8px;
}

.qa-reply-cancel {
  border: none;
  background: transparent;
  color: var(--color-primary);
  font: inherit;
  font-weight: 700;
  cursor: pointer;
}

.qa-composer-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.qa-composer-input {
  flex: 1;
  min-width: 0;
  height: 38px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  padding: 0 13px;
  font-size: 13.5px;
  color: var(--text-primary);
  outline: none;
  user-select: text;
}

.qa-composer-input:focus {
  border-color: var(--color-primary);
}

.qa-send-btn {
  height: 38px;
  padding: 0 18px;
  border-radius: var(--radius-control);
}

.qa-lightbox {
  position: fixed;
  inset: 0;
  z-index: 9999;
  background: rgba(8, 11, 18, 0.86);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  padding: 24px;
}

.qa-lightbox-img {
  width: auto;
  height: auto;
  max-width: min(920px, calc(100vw - 48px));
  max-height: calc(100vh - 110px);
  border-radius: 12px;
  object-fit: contain;
}

.qa-lightbox-close {
  min-width: 88px;
}
</style>
