import { defineStore } from "pinia";
import type {
  QaCommentItem,
  QaDetailItem,
  QaDiscoverTab,
  QaMyQuestionItem,
  QaPublicListItem,
} from "@/types/qa";
import {
  createQaRequestId,
  isQaNotFoundError,
  normalizeQaComment,
  normalizeQaPostCommentResult,
  normalizeQaReply,
} from "@/utils/qaContent";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

export type QaReplyTarget = {
  rootCommentId: string;
  replyToCommentId: string;
  authorName: string;
};

const DEFAULT_PAGE_LIMIT = 20;

export const useQaStore = defineStore("qa", {
  state: () => ({
    activeTab: "feed" as QaDiscoverTab,
    tabScrolls: {
      feed: 0,
      checkin: 0,
      faq: 0,
    } as Record<QaDiscoverTab, number>,
    checkinBadgeVisible: false,

    keyword: "",
    items: [] as QaPublicListItem[],
    total: 0,
    offset: 0,
    limit: DEFAULT_PAGE_LIMIT,
    hasMore: false,
    listLoading: false,
    listLoadingMore: false,
    listInitialized: false,
    listError: "",
    listGeneration: 0,

    detailOpen: false,
    activeQaId: null as string | null,
    detail: null as QaDetailItem | null,
    detailLoading: false,
    detailNotFound: false,
    detailError: "",
    detailGeneration: 0,
    drawerScrollTop: 0,
    pendingRestoreQaId: null as string | null,
    pendingRestoreDrawerScrollTop: 0,

    comments: [] as QaCommentItem[],
    commentsTotal: 0,
    commentsOffset: 0,
    commentsHasMore: false,
    commentsLoading: false,
    commentsLoadingMore: false,
    commentsError: "",
    loadingRepliesById: {} as Record<string, boolean>,
    replyTarget: null as QaReplyTarget | null,
    commentDraft: "",
    commentPendingRequestId: null as string | null,
    commentPendingKey: null as string | null,
    commentSubmitting: false,

    accountGeneration: 0,
    myQuestions: [] as QaMyQuestionItem[],
    myQuestionsTotal: 0,
    myQuestionsOffset: 0,
    myQuestionsHasMore: false,
    myQuestionsLoading: false,
    myQuestionsLoadingMore: false,
    myQuestionsLoaded: false,
    myQuestionsError: "",

    myDrawerOpen: false,
    activeMyQuestionId: null as string | null,
    activeMyQuestionDetail: null as QaMyQuestionItem | null,
    myQuestionDetailLoading: false,
    myQuestionDetailError: "",

    askDrawerOpen: false,
    askTitleDraft: "",
    askDescDraft: "",
    askPendingRequestId: null as string | null,
    askPendingKey: null as string | null,
    askSubmitting: false,
  }),

  getters: {
    hasRepliedMine(state): boolean {
      return state.myQuestions.some(
        (item) => item.status === "replied" || item.status === "published",
      );
    },
  },

  actions: {
    setActiveTab(tab: QaDiscoverTab) {
      this.activeTab = tab;
    },

    saveTabScroll(tab: QaDiscoverTab, scrollTop: number) {
      this.tabScrolls[tab] = Number.isFinite(scrollTop) ? Math.max(0, scrollTop) : 0;
    },

    setCheckinBadgeVisible(visible: boolean) {
      this.checkinBadgeVisible = visible;
    },

    setKeyword(keyword: string) {
      this.keyword = keyword;
    },

    setDrawerScrollTop(scrollTop: number) {
      this.drawerScrollTop = Number.isFinite(scrollTop) ? Math.max(0, scrollTop) : 0;
    },

    prepareReturnFromAction(currentDrawerScrollTop?: number) {
      if (typeof currentDrawerScrollTop === "number" && Number.isFinite(currentDrawerScrollTop)) {
        this.drawerScrollTop = Math.max(0, currentDrawerScrollTop);
      }
      if (this.activeQaId) {
        this.pendingRestoreQaId = this.activeQaId;
        this.pendingRestoreDrawerScrollTop = this.drawerScrollTop;
      }
    },

    consumePendingRestore(): { qaId: string; scrollTop: number } | null {
      const qaId = this.pendingRestoreQaId;
      if (!qaId) return null;
      const scrollTop = this.pendingRestoreDrawerScrollTop;
      this.pendingRestoreQaId = null;
      this.pendingRestoreDrawerScrollTop = 0;
      return { qaId, scrollTop };
    },

    async loadPublicList(options?: { reset?: boolean; keyword?: string; silent?: boolean }) {
      const reset = options?.reset !== false;
      if (typeof options?.keyword === "string") {
        this.keyword = options.keyword;
      }
      const queryKeyword = this.keyword.trim();
      const targetOffset = reset ? 0 : this.items.length;

      if (!reset && (this.listLoadingMore || this.listLoading || !this.hasMore)) {
        return;
      }

      const ticket = ++this.listGeneration;
      if (reset) {
        if (!options?.silent) this.listLoading = true;
        this.listError = "";
      } else {
        this.listLoadingMore = true;
      }

      try {
        const page = await window.electronAPI.getQaPublicList({
          offset: targetOffset,
          limit: this.limit,
          keyword: queryKeyword || undefined,
        });
        if (ticket !== this.listGeneration) return;
        const incoming = Array.isArray(page?.list) ? page.list : [];
        if (reset) {
          this.items = incoming;
        } else {
          const existing = new Set(this.items.map((item) => item.id));
          this.items = [...this.items, ...incoming.filter((item) => !existing.has(item.id))];
        }
        this.total = typeof page?.total === "number" ? page.total : this.items.length;
        this.offset = this.items.length;
        this.hasMore = Boolean(page?.hasMore);
        this.listInitialized = true;
        this.listError = "";
      } catch (error) {
        if (ticket !== this.listGeneration) return;
        this.listError = getUserErrorMessage(error);
      } finally {
        if (ticket === this.listGeneration) {
          this.listLoading = false;
          this.listLoadingMore = false;
        }
      }
    },

    async loadMorePublicList() {
      await this.loadPublicList({ reset: false });
    },

    async openDetail(qaId: string, options?: { restoreScroll?: boolean }) {
      const id = qaId.trim();
      if (!id) return;
      const ticket = ++this.detailGeneration;
      this.myDrawerOpen = false;
      this.askDrawerOpen = false;
      this.detailOpen = true;
      this.activeQaId = id;
      this.detailNotFound = false;
      this.detailError = "";
      if (!options?.restoreScroll) {
        this.drawerScrollTop = 0;
      }
      if (this.detail?.id !== id) {
        this.detail = null;
        this.comments = [];
        this.commentsTotal = 0;
        this.commentsOffset = 0;
        this.commentsHasMore = false;
        this.commentsError = "";
        this.replyTarget = null;
        this.commentDraft = "";
        this.commentPendingRequestId = null;
        this.commentPendingKey = null;
      }
      this.detailLoading = true;

      try {
        const detail = await window.electronAPI.getQaItemDetail(id);
        if (ticket !== this.detailGeneration) return;
        this.detail = detail;
        this.detailNotFound = false;
        this.detailError = "";
        this.detailLoading = false;

        if (detail.permission === "commentable") {
          await this.loadComments(id, { reset: true, generation: ticket });
        } else {
          this.comments = [];
          this.commentsTotal = 0;
          this.commentsOffset = 0;
          this.commentsHasMore = false;
          this.commentsError = "";
        }
      } catch (error) {
        if (ticket !== this.detailGeneration) return;
        this.detailLoading = false;
        this.detail = null;
        if (isQaNotFoundError(error)) {
          this.detailNotFound = true;
          this.detailError = "";
        } else {
          this.detailNotFound = false;
          this.detailError = getUserErrorMessage(error);
        }
      }
    },

    closeDetail() {
      this.detailGeneration++;
      this.detailOpen = false;
      this.activeQaId = null;
      this.detailLoading = false;
      this.replyTarget = null;
    },

    async loadComments(
      qaId: string,
      options?: { reset?: boolean; generation?: number },
    ) {
      const reset = options?.reset !== false;
      const expectedGeneration = options?.generation ?? this.detailGeneration;
      if (!reset && (this.commentsLoadingMore || this.commentsLoading || !this.commentsHasMore)) {
        return;
      }
      const targetOffset = reset ? 0 : this.comments.length;
      if (reset) {
        this.commentsLoading = true;
        this.commentsError = "";
      } else {
        this.commentsLoadingMore = true;
      }
      try {
        const page = await window.electronAPI.getQaItemComments(qaId, {
          offset: targetOffset,
          limit: DEFAULT_PAGE_LIMIT,
        });
        if (expectedGeneration !== this.detailGeneration || this.activeQaId !== qaId) return;
        const incoming = Array.isArray(page?.list)
          ? page.list.map((item) => normalizeQaComment(item))
          : [];
        if (reset) {
          this.comments = incoming;
        } else {
          const seen = new Set(this.comments.map((item) => item.id));
          this.comments = [...this.comments, ...incoming.filter((item) => !seen.has(item.id))];
        }
        this.commentsTotal = typeof page?.total === "number" ? page.total : this.comments.length;
        this.commentsOffset = this.comments.length;
        this.commentsHasMore = Boolean(page?.hasMore);
        this.commentsError = "";
      } catch (error) {
        if (expectedGeneration !== this.detailGeneration || this.activeQaId !== qaId) return;
        this.commentsError = getUserErrorMessage(error);
      } finally {
        if (expectedGeneration === this.detailGeneration) {
          this.commentsLoading = false;
          this.commentsLoadingMore = false;
        }
      }
    },

    async loadMoreReplies(commentId: string) {
      const target = this.comments.find((item) => item.id === commentId);
      if (!target || this.loadingRepliesById[commentId] || !target.hasMoreReplies) return;
      const ticket = this.detailGeneration;
      this.loadingRepliesById = { ...this.loadingRepliesById, [commentId]: true };
      try {
        const page = await window.electronAPI.getQaCommentReplies(commentId, {
          offset: target.replies.length,
          limit: DEFAULT_PAGE_LIMIT,
        });
        if (ticket !== this.detailGeneration) return;
        const incoming = Array.isArray(page?.list)
          ? page.list.map((item) => normalizeQaReply(item))
          : [];
        const existing = new Set(target.replies.map((item) => item.id));
        target.replies = [...target.replies, ...incoming.filter((item) => !existing.has(item.id))];
        target.replyCount = Math.max(
          target.replies.length,
          typeof page?.total === "number" ? page.total : target.replyCount,
        );
        target.hasMoreReplies = Boolean(page?.hasMore) && target.replies.length < target.replyCount;
      } catch (error) {
        if (ticket === this.detailGeneration) {
          window.$message?.error?.(getUserErrorMessage(error));
        }
      } finally {
        const next = { ...this.loadingRepliesById };
        delete next[commentId];
        this.loadingRepliesById = next;
      }
    },

    setReplyTarget(target: QaReplyTarget | null) {
      this.replyTarget = target;
      this.commentPendingRequestId = null;
      this.commentPendingKey = null;
    },

    clearReplyTarget() {
      this.setReplyTarget(null);
    },

    setCommentDraft(value: string) {
      this.commentDraft = value;
    },

    async submitComment(): Promise<boolean> {
      const detail = this.detail;
      if (!detail || detail.permission !== "commentable" || this.commentSubmitting) {
        return false;
      }
      const text = this.commentDraft.trim();
      if (!text) return false;

      const rootCommentId = this.replyTarget?.rootCommentId ?? null;
      const replyToCommentId = this.replyTarget?.replyToCommentId ?? null;
      const payloadKey = `${detail.id}|${rootCommentId ?? ""}|${replyToCommentId ?? ""}|${text}`;
      const requestId =
        this.commentPendingKey === payloadKey && this.commentPendingRequestId
          ? this.commentPendingRequestId
          : createQaRequestId("cmt");
      this.commentPendingKey = payloadKey;
      this.commentPendingRequestId = requestId;

      const acctTicket = this.accountGeneration;
      const detailTicket = this.detailGeneration;
      this.commentSubmitting = true;

      try {
        const raw = await window.electronAPI.postQaComment(detail.id, {
          requestId,
          content: text,
          ...(rootCommentId ? { rootCommentId } : {}),
          ...(replyToCommentId ? { replyToCommentId } : {}),
        });
        if (acctTicket !== this.accountGeneration || detailTicket !== this.detailGeneration) {
          return false;
        }
        const normalized = normalizeQaPostCommentResult(raw);
        let incremented = false;
        if (normalized.kind === "reply") {
          const parent = this.comments.find((item) => item.id === normalized.reply.rootCommentId);
          if (parent && !parent.replies.some((r) => r.id === normalized.reply.id)) {
            parent.replies = [...parent.replies, normalized.reply];
            parent.replyCount = Math.max(parent.replies.length, parent.replyCount + 1);
            incremented = true;
          }
        } else if (!this.comments.some((c) => c.id === normalized.comment.id)) {
          this.comments = [normalized.comment, ...this.comments];
          this.commentsTotal += 1;
          incremented = true;
        }
        if (incremented) {
          detail.commentCount += 1;
          const listItem = this.items.find((item) => item.id === detail.id);
          if (listItem) listItem.commentCount += 1;
        }

        this.commentDraft = "";
        this.replyTarget = null;
        this.commentPendingRequestId = null;
        this.commentPendingKey = null;
        return true;
      } catch (error) {
        if (acctTicket === this.accountGeneration) {
          window.$message?.error?.(getUserErrorMessage(error));
        }
        return false;
      } finally {
        if (acctTicket === this.accountGeneration) {
          this.commentSubmitting = false;
        }
      }
    },

    async loadMyQuestions(options?: { reset?: boolean; silent?: boolean }) {
      const reset = options?.reset !== false;
      if (!reset && (this.myQuestionsLoadingMore || this.myQuestionsLoading || !this.myQuestionsHasMore)) {
        return;
      }
      const acctTicket = this.accountGeneration;
      const targetOffset = reset ? 0 : this.myQuestions.length;
      if (reset) {
        if (!options?.silent) this.myQuestionsLoading = true;
        this.myQuestionsError = "";
      } else {
        this.myQuestionsLoadingMore = true;
      }

      try {
        const page = await window.electronAPI.getMyQaQuestions({
          offset: targetOffset,
          limit: DEFAULT_PAGE_LIMIT,
        });
        if (acctTicket !== this.accountGeneration) return;
        const incoming = Array.isArray(page?.list) ? page.list : [];
        if (reset) {
          this.myQuestions = incoming;
        } else {
          const seen = new Set(this.myQuestions.map((item) => item.id));
          this.myQuestions = [...this.myQuestions, ...incoming.filter((item) => !seen.has(item.id))];
        }
        this.myQuestionsTotal = typeof page?.total === "number" ? page.total : this.myQuestions.length;
        this.myQuestionsOffset = this.myQuestions.length;
        this.myQuestionsHasMore = Boolean(page?.hasMore);
        this.myQuestionsLoaded = true;
        this.myQuestionsError = "";
      } catch (error) {
        if (acctTicket !== this.accountGeneration) return;
        if (!options?.silent) {
          this.myQuestionsError = getUserErrorMessage(error);
        }
      } finally {
        if (acctTicket === this.accountGeneration) {
          this.myQuestionsLoading = false;
          this.myQuestionsLoadingMore = false;
        }
      }
    },

    openMyQuestionsDrawer() {
      this.detailOpen = false;
      this.askDrawerOpen = false;
      this.myDrawerOpen = true;
      this.activeMyQuestionId = null;
      this.activeMyQuestionDetail = null;
      this.myQuestionDetailError = "";
      void this.loadMyQuestions({ reset: true });
    },

    closeMyQuestionsDrawer() {
      this.myDrawerOpen = false;
      this.activeMyQuestionId = null;
      this.activeMyQuestionDetail = null;
      this.myQuestionDetailError = "";
    },

    async openMyQuestionDetail(id: string) {
      const targetId = id.trim();
      if (!targetId) return;
      const acctTicket = this.accountGeneration;
      this.activeMyQuestionId = targetId;
      const cached = this.myQuestions.find((item) => item.id === targetId) ?? null;
      this.activeMyQuestionDetail = cached;
      this.myQuestionDetailLoading = true;
      this.myQuestionDetailError = "";

      try {
        const fresh = await window.electronAPI.getMyQaQuestionDetail(targetId);
        if (acctTicket !== this.accountGeneration || this.activeMyQuestionId !== targetId) return;
        this.activeMyQuestionDetail = fresh;
        const idx = this.myQuestions.findIndex((item) => item.id === fresh.id);
        if (idx >= 0) {
          this.myQuestions.splice(idx, 1, fresh);
        }
      } catch (error) {
        if (acctTicket !== this.accountGeneration || this.activeMyQuestionId !== targetId) return;
        if (!cached) {
          this.myQuestionDetailError = getUserErrorMessage(error);
        }
      } finally {
        if (acctTicket === this.accountGeneration && this.activeMyQuestionId === targetId) {
          this.myQuestionDetailLoading = false;
        }
      }
    },

    backToMyQuestionsList() {
      this.activeMyQuestionId = null;
      this.activeMyQuestionDetail = null;
      this.myQuestionDetailLoading = false;
      this.myQuestionDetailError = "";
    },

    openAskDrawer() {
      this.detailOpen = false;
      this.myDrawerOpen = false;
      this.askDrawerOpen = true;
    },

    closeAskDrawer() {
      this.askDrawerOpen = false;
    },

    setAskDraft(title: string, description: string) {
      this.askTitleDraft = title;
      this.askDescDraft = description;
    },

    async submitQuestion(): Promise<QaMyQuestionItem | null> {
      if (this.askSubmitting) return null;
      const title = this.askTitleDraft.trim();
      const description = this.askDescDraft.trim();
      if (!title) {
        window.$message?.warning?.("请填写问题标题");
        return null;
      }

      const payloadKey = `${title}|${description}`;
      const requestId =
        this.askPendingKey === payloadKey && this.askPendingRequestId
          ? this.askPendingRequestId
          : createQaRequestId("ask");
      this.askPendingKey = payloadKey;
      this.askPendingRequestId = requestId;

      const acctTicket = this.accountGeneration;
      this.askSubmitting = true;
      try {
        const created = await window.electronAPI.submitQaQuestion({
          requestId,
          title,
          description: description || undefined,
        });
        if (acctTicket !== this.accountGeneration) return null;
        this.askTitleDraft = "";
        this.askDescDraft = "";
        this.askPendingRequestId = null;
        this.askPendingKey = null;
        this.askDrawerOpen = false;

        this.myQuestions = [
          created,
          ...this.myQuestions.filter((item) => item.id !== created.id),
        ];
        this.myQuestionsTotal = Math.max(this.myQuestions.length, this.myQuestionsTotal + 1);
        this.myQuestionsLoaded = true;
        this.myDrawerOpen = true;
        this.activeMyQuestionId = null;
        this.activeMyQuestionDetail = null;
        return created;
      } catch (error) {
        if (acctTicket === this.accountGeneration) {
          window.$message?.error?.(getUserErrorMessage(error));
        }
        return null;
      } finally {
        if (acctTicket === this.accountGeneration) {
          this.askSubmitting = false;
        }
      }
    },

    handleAccountChanged(loggedIn: boolean) {
      this.accountGeneration += 1;
      this.myQuestions = [];
      this.myQuestionsTotal = 0;
      this.myQuestionsOffset = 0;
      this.myQuestionsHasMore = false;
      this.myQuestionsLoading = false;
      this.myQuestionsLoadingMore = false;
      this.myQuestionsLoaded = false;
      this.myQuestionsError = "";

      this.myDrawerOpen = false;
      this.activeMyQuestionId = null;
      this.activeMyQuestionDetail = null;
      this.myQuestionDetailLoading = false;
      this.myQuestionDetailError = "";

      this.askDrawerOpen = false;
      this.askTitleDraft = "";
      this.askDescDraft = "";
      this.askPendingRequestId = null;
      this.askPendingKey = null;
      this.askSubmitting = false;

      this.replyTarget = null;
      this.commentDraft = "";
      this.commentPendingRequestId = null;
      this.commentPendingKey = null;
      this.commentSubmitting = false;

      if (loggedIn) {
        void this.loadMyQuestions({ reset: true, silent: true });
      }
    },
  },
});
