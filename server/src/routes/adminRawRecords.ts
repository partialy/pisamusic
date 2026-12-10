import {Router,type RequestHandler} from "express";
import type {RawEntity,RawRecord} from "../types/rawRecord";
import {getAdminAuth} from "../middleware/requireAdminJwt";
import {getAppDb} from "../db/appDb";
import {ok,fail} from "../types/response";
import {isRawEntity} from "../services/rawRecord/rawRecordRegistry";
import {auditRawRecord,queryRawRecord} from "../services/rawRecord/rawRecordService";
export const rawRecordNoStore:RequestHandler=(_req,res,next)=>{res.setHeader("Cache-Control","no-store");next();};
export function createAdminRawRecordsRouter(load:(entity:RawEntity,id:string)=>Promise<RawRecord|null>=(entity,id)=>queryRawRecord(getAppDb(),entity,id)){
const router=Router();
router.use(rawRecordNoStore);
router.get(["/","/:entity"],(req,res)=>{auditRawRecord(getAdminAuth(req).username,"invalid","","rejected");return res.status(400).json(fail("缺少记录 ID",400));});
router.get("/:entity/:id",async(req,res)=>{
 const actor=getAdminAuth(req).username;
 const {entity,id}=req.params;
 if(!isRawEntity(entity)||!/^[A-Za-z0-9_-]{1,191}$/.test(id)||(entity==="user"&&id.length>128)||Object.keys(req.query).length){
  auditRawRecord(actor,isRawEntity(entity)?entity:"invalid","", "rejected");
  return res.status(400).json(fail("实体或记录 ID 不合法",400));
 }
 try{
  const data=await load(entity,id);
  auditRawRecord(actor,entity,id,data?"success":"not_found");
  return data?res.json(ok(data,"查询成功")):res.status(404).json(fail("记录不存在或已删除",404));
 }catch{
  auditRawRecord(actor,entity,id,"error");
  return res.status(500).json(fail("原始数据查询失败，请重试",500));
 }
});
 return router;
}
export const adminRawRecordsRouter=createAdminRawRecordsRouter();
