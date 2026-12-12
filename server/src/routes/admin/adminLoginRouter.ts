import { Router } from "express";
import { executeAdminLogin } from "../../services/adminLoginService";
import { fail,ok } from "../../types/response";
export const adminLoginRouter=Router();
adminLoginRouter.post("/",async(req,res)=>{
  res.set("Cache-Control","no-store");
  try{
    const result=await executeAdminLogin(req);
    if(result.status===200)return res.json(ok({token:result.token,username:result.username},"登录成功"));
    return res.status(result.status).json(fail(result.message,result.status));
  }catch{
    // No successful login is issued when its audit record cannot be persisted.
    console.error("[admin-login] audit persistence failed");
    return res.status(503).json(fail("登录审计暂不可用，请稍后重试",503));
  }
});
