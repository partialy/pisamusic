
import { Router } from "express";
import { getAdminAuth } from "../middleware/requireAdminJwt";
import { completeFaqImage, discardFaqImageDraft, prepareFaqImage } from "../services/faqImageService";
import { adminFaqList, createFaqBatch, getAdminFaq, removeFaq, saveFaq, setFaqStatus, setFaqVisible } from "../services/faqService";
import { listAdminComments, moderateComment } from "../services/qaCommentService";
import { getAdminFaqV2, saveAdminFaqV2 } from "../services/qaContentService";
import { getAdminQuestion, listAdminQuestions, publishQuestion, replyToQuestion, unpublishQuestion } from "../services/qaQuestionService";
import { faqResponse } from "./faqResponse";

export const adminFaqRouter = Router();
adminFaqRouter.get("/", faqResponse(req => adminFaqList(req.query)));
adminFaqRouter.get("/questions", faqResponse(req => listAdminQuestions(req.query)));
adminFaqRouter.get("/questions/:id", faqResponse(req => getAdminQuestion(req.params.id)));
adminFaqRouter.post("/questions/:id/reply", faqResponse(req => replyToQuestion(req.params.id, req.body, getAdminAuth(req).username), "答复已保存"));
adminFaqRouter.post("/questions/:id/publish", faqResponse(req => publishQuestion(req.params.id, req.body, getAdminAuth(req).username), "公开稿已保存"));
adminFaqRouter.post("/questions/:id/unpublish", faqResponse(req => unpublishQuestion(req.params.id, req.body), "问题已撤下"));
adminFaqRouter.patch("/comments/:commentId/status", faqResponse(req => moderateComment(req.params.commentId, req.body), "评论状态已保存"));
adminFaqRouter.get("/:id/comments", faqResponse(req => listAdminComments(req.params.id, req.query)));
adminFaqRouter.post("/images/upload-token", faqResponse(req => prepareFaqImage(req.body, "admin:" + getAdminAuth(req).username)));
adminFaqRouter.post("/images/complete", faqResponse(req => completeFaqImage(req.body, "admin:" + getAdminAuth(req).username)));
adminFaqRouter.post("/images/discard", faqResponse(req => discardFaqImageDraft(req.body), "图片回收已登记"));
adminFaqRouter.post("/batch", faqResponse(req => createFaqBatch(req.body), "批量处理完成"));
adminFaqRouter.get("/:id", faqResponse(req => req.query.format === "legacy" ? getAdminFaq(req.params.id) : getAdminFaqV2(req.params.id)));
adminFaqRouter.post("/", faqResponse(req => Array.isArray(req.body?.content) ? saveAdminFaqV2(req.body) : saveFaq(req.body), "问题已创建"));
adminFaqRouter.put("/:id", faqResponse(req => Array.isArray(req.body?.content)
  ? saveAdminFaqV2(req.body, req.params.id) : saveFaq(req.body, req.params.id), "问题已保存"));
adminFaqRouter.patch("/:id/status", faqResponse(req => setFaqStatus(req.params.id, req.body), "公开状态已保存"));
adminFaqRouter.patch("/:id/visible", faqResponse(req => setFaqVisible(req.params.id, req.body), "显示状态已保存"));
adminFaqRouter.delete("/:id", faqResponse(req => removeFaq(req.params.id, req.body), "问题已删除"));
