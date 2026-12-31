
import { Router } from "express";
import { createIpRateLimitMiddleware } from "../middleware/ipRateLimit";
import { getUserAuth, requireUserJwt } from "../middleware/requireUserJwt";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { getNativeFaq, listNativeFaq } from "../services/qaContentService";
import { listPublicComments, listPublicReplies, submitComment } from "../services/qaCommentService";
import { listMyQuestions, myQuestionDetail, submitQuestion } from "../services/qaQuestionService";
import { faqResponse } from "./faqResponse";

const limitQuestions = createIpRateLimitMiddleware({
  group: "qa-questions", getPolicy: () => ({ paths: ["*"], windowSeconds: 60, maxRequests: 6 }),
});
const limitComments = createIpRateLimitMiddleware({
  group: "qa-comments", getPolicy: () => ({ paths: ["*"], windowSeconds: 60, maxRequests: 30 }),
});

export const clientQaRouter = Router();
clientQaRouter.use((_req, res, next) => { res.set("Cache-Control", "no-store"); next(); });
clientQaRouter.get("/list", faqResponse(req => listNativeFaq(req.query)));
clientQaRouter.get("/items/:id", faqResponse(req => getNativeFaq(req.params.id)));
clientQaRouter.get("/items/:id/comments", faqResponse(req => listPublicComments(req.params.id, req.query)));
clientQaRouter.get("/comments/:commentId/replies", faqResponse(req => listPublicReplies(req.params.commentId, req.query)));
clientQaRouter.post("/questions", limitQuestions, requireUserJwt, requireModulePermission("qa_interaction"), faqResponse(req => submitQuestion(getUserAuth(req).userId, req.body), "提问已提交"));
clientQaRouter.get("/my-questions", requireUserJwt, faqResponse(req => listMyQuestions(getUserAuth(req).userId, req.query)));
clientQaRouter.get("/my-questions/:id", requireUserJwt, faqResponse(req => myQuestionDetail(getUserAuth(req).userId, req.params.id)));
clientQaRouter.post("/items/:id/comments", limitComments, requireUserJwt, requireModulePermission("qa_interaction"), faqResponse(req => submitComment(req.params.id, req.body, getUserAuth(req).user), "评论已发送"));
