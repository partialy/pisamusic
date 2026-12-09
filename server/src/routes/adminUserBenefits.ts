import {Router,type Request,type Response} from "express";
import {getAdminAuth} from "../middleware/requireAdminJwt";
import {ok,fail} from "../types/response";
import {BenefitError} from "../services/benefitGrants/types";
import * as service from "../services/benefitGrants/service";
export const adminUserBenefitsRouter=Router();
adminUserBenefitsRouter.use((_req,res,next)=>{res.set("Cache-Control","private, no-store");next();});
const action=(fn:(req:Request)=>unknown|Promise<unknown>)=>async(req:Request,res:Response)=>{
 try{return res.json(ok(await fn(req)));}catch(e){if(e instanceof BenefitError)return res.status(e.status).json(fail(e.message,e.status));console.warn("[benefit-grants] 管理请求失败");return res.status(500).json(fail("权益管理请求失败",500));}
};
adminUserBenefitsRouter.get("/types",action(()=>service.benefitTypes));
adminUserBenefitsRouter.post("/preview",action(req=>service.previewGrant(req.body,getAdminAuth(req).username)));
adminUserBenefitsRouter.post("/batches",action(req=>service.submitGrant(req.body,getAdminAuth(req).username)));
adminUserBenefitsRouter.get("/batches",action(req=>service.getGrantBatches(req.query)));
adminUserBenefitsRouter.get("/summary",action(req=>service.getGrantSummary(req.query)));
adminUserBenefitsRouter.get("/batches/:id",action(req=>service.grantDetail(String(req.params.id))));
adminUserBenefitsRouter.get("/batches/:id/records",action(req=>service.getGrantRecords(req.query,String(req.params.id))));
adminUserBenefitsRouter.post("/batches/:id/retry",action(req=>service.retryGrant(String(req.params.id),getAdminAuth(req).username)));
adminUserBenefitsRouter.get("/records",action(req=>service.getGrantRecords(req.query)));
adminUserBenefitsRouter.get("/records/:id",action(req=>service.getGrantRecord(String(req.params.id))));
