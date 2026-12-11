import { Router } from "express";
import { trackBusinessRequest } from "../operations/maintenance";
import { requireInternalToken } from "../services/nodes/auth";
import { register } from "../services/nodes/registry";
import { ok, fail } from "../types/response";
export const internalNodesRouter=Router();
internalNodesRouter.use(requireInternalToken);
internalNodesRouter.post("/register",async(req,res)=>{
  const release=trackBusinessRequest();
  try{await register(req.body,req.socket.remoteAddress||"");res.json(ok({registered:true}));}
  catch{res.status(409).json(fail("节点注册失败：检查节点 ID、组网 IP、共享服务和主机状态",409));}
  finally{release();}
});
