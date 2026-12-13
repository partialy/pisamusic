import { currentAuthAttempt } from "../../account/accountIdentity";
import { getServiceDiscoverySnapshot } from "../../system/serviceDiscovery";
import { getAccountSession, requestSystemWithStatus } from "../../system/systemClient";
import { readAccounts } from "../account/store";
import { ContributionFlow, MissingSubmission, type Owner } from "./flow";
import { contributionJournal } from "./journal";
import { SyncRejected } from "./renewal";

function owner():Owner{
  const s=getAccountSession(), url=new URL(getServiceDiscoverySnapshot().apiBaseUrl);
  if(!s.loggedIn||!s.token||!s.user.id)throw Error("请先登录 Pisa Music");
  if(url.protocol!=="https:"||url.username||url.password)throw Error("投稿要求 HTTPS");
  return {id:s.user.id,generation:currentAuthAttempt(),origin:url.origin};
}
function check(a:Owner){const b=owner();if(a.id!==b.id||a.generation!==b.generation||a.origin!==b.origin)throw Error("当前账号或服务已变更");}
export const conceptContribution=new ContributionFlow(owner,uid=>{
  const a=readAccounts().find(x=>x.userid===uid);if(!a)throw Error("本地账号不存在");return a;
},async(a,path,method,body)=>{
  check(a);
  const token=getAccountSession().token;
  let result;
  try{
    result=await requestSystemWithStatus<unknown>("/api/music-credentials"+path,{method,token,body,recordFailure:false,
      headers:{"cache-control":"no-store"},signal:AbortSignal.timeout(30000),maxResponseBytes:512*1024});
  }catch{throw Error("请求结果未确认，请先查询状态");}
  check(a);
  if(result.httpStatus===404&&path.startsWith("/submissions/"))throw new MissingSubmission();
  if(path.endsWith("/sync")&&[400,403,404,409,422].includes(result.httpStatus))throw new SyncRejected();
  if(path.endsWith("/sync-consent")&&result.httpStatus===409)throw Error("服务端刷新正在执行或凭据版本已变更，请重新查询");
  if(result.httpStatus===422&&path==="/contribute"&&result.body.data)return result.body.data;
  if(result.httpStatus<200||result.httpStatus>=300||!result.body.success||result.body.data==null)throw Error("投稿服务暂不可用或未获授权");
  return result.body.data;
},Date.now,contributionJournal);
