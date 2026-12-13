<template>
  <n-drawer
    :show="qaStore.myDrawerOpen"
    :width="500"
    placement="right"
    :close-on-esc="true"
    :mask-closable="true"
    @update:show="handleVisibleChange">
    <div class="qa-drawer-shell">
      <header class="qa-drawer-head">
        <div class="qa-drawer-head-row">
          <h3 class="qa-drawer-title">{{ qaStore.activeMyQuestionId ? "提问详情" : "我的提问" }}</h3>
          <button
            type="button"
            class="qa-drawer-close"
            aria-label="关闭"
            @click="qaStore.closeMyQuestionsDrawer()">
            <X :size="18" />
          </button>
        </div>
      </header>

      <div class="qa-drawer-body">
        <template v-if="!qaStore.activeMyQuestionId">
          <div v-if="qaStore.myQuestionsLoading && qaStore.myQuestions.length === 0" class="qa-mine-state">
            <n-spin size="medium" />
            <span>正在加载提问记录…</span>
          </div>

          <div v-else-if="qaStore.myQuestionsError && qaStore.myQuestions.length === 0" class="qa-mine-state">
            <span>{{ qaStore.myQuestionsError }}</span>
            <n-button size="small" secondary @click="qaStore.loadMyQuestions({ reset: true })">重试</n-button>
          </div>

          <div v-else-if="qaStore.myQuestions.length === 0" class="qa-mine-state">
            <span>暂无提问记录</span>
          </div>

          <div v-else class="qa-mine-list">
            <article
              v-for="item in qaStore.myQuestions"
              :key="item.id"
              class="mine-item"
              @click="qaStore.openMyQuestionDetail(item.id)">
              <div class="mine-item-title">{{ item.title }}</div>
              <div class="mine-item-foot">
                <span class="mine-tag" :class="statusClass(item.status)">{{ statusLabel(item.status) }}</span>
                <span>{{ formatQaDate(item.askedAt, true) }}</span>
              </div>
            </article>

            <div v-if="qaStore.myQuestionsHasMore" class="qa-mine-more">
              <n-button
                size="small"
                secondary
                :loading="qaStore.myQuestionsLoadingMore"
                @click="qaStore.loadMyQuestions({ reset: false })">
                加载更多
              </n-button>
            </div>
          </div>
        </template>

        <template v-else>
          <div class="mine-detail-top">
            <button type="button" class="mine-back-btn" @click="qaStore.backToMyQuestionsList()">
              ‹ 返回列表
            </button>
            <span
              v-if="qaStore.activeMyQuestionDetail"
              class="mine-tag"
              :class="statusClass(qaStore.activeMyQuestionDetail.status)">
              {{ statusLabel(qaStore.activeMyQuestionDetail.status) }}
            </span>
          </div>

          <div v-if="qaStore.myQuestionDetailLoading && !qaStore.activeMyQuestionDetail" class="qa-mine-state">
            <n-spin size="medium" />
          </div>

          <div v-else-if="qaStore.myQuestionDetailError && !qaStore.activeMyQuestionDetail" class="qa-mine-state">
            <span>{{ qaStore.myQuestionDetailError }}</span>
            <n-button size="small" secondary @click="qaStore.openMyQuestionDetail(qaStore.activeMyQuestionId)">
              重试
            </n-button>
          </div>

          <div v-else-if="qaStore.activeMyQuestionDetail" class="mine-detail-content">
            <h4 class="mine-detail-title">{{ qaStore.activeMyQuestionDetail.title }}</h4>
            <p v-if="qaStore.activeMyQuestionDetail.description" class="mine-detail-desc">
              {{ qaStore.activeMyQuestionDetail.description }}
            </p>
            <div class="mine-detail-time">
              提问于 {{ formatQaDate(qaStore.activeMyQuestionDetail.askedAt, true) }}
            </div>

            <div
              v-if="qaStore.activeMyQuestionDetail.status === 'pending' && !qaStore.activeMyQuestionDetail.privateReply"
              class="mine-pending-box">
              等待管理员回复
            </div>

            <div v-else-if="qaStore.activeMyQuestionDetail.privateReply" class="mine-reply-box">
              <div class="mine-reply-head">
                <strong>回复（仅本人可见）</strong>
                <span v-if="qaStore.activeMyQuestionDetail.answeredAt">
                  {{ formatQaDate(qaStore.activeMyQuestionDetail.answeredAt, true) }}
                </span>
              </div>
              <div class="mine-reply-body">{{ qaStore.activeMyQuestionDetail.privateReply }}</div>
            </div>

            <n-button
              v-if="qaStore.activeMyQuestionDetail.publicAvailable && qaStore.activeMyQuestionDetail.publicFaqId"
              type="primary"
              @click="handleOpenPublicFaq(qaStore.activeMyQuestionDetail.publicFaqId)">
              查看公开问答
            </n-button>
          </div>
        </template>
      </div>
    </div>
  </n-drawer>
</template>

<script setup lang="ts">
import { NButton, NDrawer, NSpin } from "naive-ui";
import { X } from "lucide-vue-next";
import { useQaStore } from "@/store";
import type { QaMyQuestionStatus } from "@/types/qa";
import { formatQaDate } from "@/utils/qaContent";

defineOptions({ name: "QaMyQuestionsDrawer" });

const emit = defineEmits<{
  openPublicFaq: [qaId: string];
}>();

const qaStore = useQaStore();

function handleVisibleChange(visible: boolean) {
  if (!visible) qaStore.closeMyQuestionsDrawer();
}

function statusLabel(status: QaMyQuestionStatus): string {
  switch (status) {
    case "pending":
      return "待回复";
    case "published":
      return "已公开";
    case "unpublished":
      return "已回复";
    case "replied":
    default:
      return "已回复";
  }
}

function statusClass(status: QaMyQuestionStatus): string {
  if (status === "pending") return "pending";
  if (status === "published") return "published";
  return "replied";
}

function handleOpenPublicFaq(faqId: string) {
  qaStore.closeMyQuestionsDrawer();
  emit("openPublicFaq", faqId);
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
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.qa-drawer-title {
  margin: 0;
  font-size: 17px;
  font-weight: 800;
  color: var(--text-primary);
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
}

.qa-drawer-close:hover {
  background: var(--surface-muted, var(--surface-input));
  color: var(--text-primary);
}

.qa-drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 20px 22px 28px;
}

.qa-mine-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 64px 20px;
  font-size: 13.5px;
  color: var(--text-secondary);
}

.qa-mine-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.mine-item {
  padding: 14px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-muted, var(--surface-input));
  border: 1px solid var(--border-subtle);
  cursor: pointer;
  transition: border-color 0.14s ease, background-color 0.14s ease;
}

.mine-item:hover {
  border-color: var(--border-strong);
  background: var(--surface-card-hover);
}

.mine-item-title {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.45;
  color: var(--text-primary);
}

.mine-item-foot {
  margin-top: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--text-tertiary, var(--text-secondary));
}

.mine-tag {
  font-size: 11px;
  font-weight: 700;
  padding: 1.5px 7px;
  border-radius: 5px;
  line-height: 1.4;
}

.mine-tag.pending {
  background: rgba(245, 158, 11, 0.14);
  color: #d97706;
}

.mine-tag.replied {
  background: rgba(16, 185, 129, 0.14);
  color: #059669;
}

.mine-tag.published {
  background: color-mix(in srgb, var(--color-primary) 14%, transparent);
  color: var(--color-primary);
}

.qa-mine-more {
  display: flex;
  justify-content: center;
  padding-top: 6px;
}

.mine-detail-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}

.mine-back-btn {
  border: none;
  background: transparent;
  padding: 4px 2px;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-primary);
  cursor: pointer;
}

.mine-detail-title {
  margin: 0 0 8px;
  font-size: 16px;
  font-weight: 800;
  line-height: 1.45;
  color: var(--text-primary);
  user-select: text;
}

.mine-detail-desc {
  margin: 0 0 10px;
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--text-secondary);
  white-space: pre-wrap;
  word-break: break-word;
  user-select: text;
}

.mine-detail-time {
  font-size: 12px;
  color: var(--text-tertiary, var(--text-secondary));
  margin-bottom: 18px;
}

.mine-pending-box {
  padding: 26px;
  border-radius: var(--radius-control);
  background: var(--surface-muted, var(--surface-input));
  text-align: center;
  font-size: 13px;
  color: var(--text-secondary);
}

.mine-reply-box {
  padding: 14px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-muted, var(--surface-input));
  border: 1px solid var(--border-subtle);
  margin-bottom: 16px;
}

.mine-reply-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--text-tertiary, var(--text-secondary));
  margin-bottom: 8px;
}

.mine-reply-head strong {
  color: var(--color-primary);
  font-weight: 700;
}

.mine-reply-body {
  font-size: 13.5px;
  line-height: 1.7;
  color: var(--text-primary);
  white-space: pre-wrap;
  word-break: break-word;
  user-select: text;
}
</style>
