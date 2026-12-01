import type { BusinessApiRegistry } from "./businessApiRegistry";
import { faqResponse } from "./faqResponse";
import { publicFaqList,getPublicFaq } from "../services/faqService";
export function registerFaqBusinessApis(registry:BusinessApiRegistry){
  registry.register({method:"GET",path:"/faq/list",name:"常见问题列表",description:"分页搜索已显示的常见问题标题与正文",auth:"none"},faqResponse(req=>publicFaqList(req.query)));
  registry.register({method:"GET",path:"/faq/detail",name:"常见问题详情",description:"按问题标识读取已显示的常见问题内容",auth:"none"},faqResponse(req=>getPublicFaq(req.query)));
}
