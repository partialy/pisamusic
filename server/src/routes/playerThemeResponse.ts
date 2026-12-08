import type { Request,RequestHandler } from "express";
import { fail,ok } from "../types/response";
import { ThemeServiceError } from "../services/playerThemes/playerThemeService";
import { ThemeValidationError } from "../services/playerThemes/themePackageValidation";
export function playerThemeResponse(handler:(req:Request)=>Promise<unknown>,redirect=false):RequestHandler{
  return async(req,res)=>{
    res.set("Cache-Control","no-store");
    try{const data=await handler(req);return redirect?res.redirect(302,String(data)):res.json(ok(data));}
    catch(e){
      if(e instanceof ThemeServiceError)return res.status(e.status).json(fail(e.message,e.status));
      if(e instanceof ThemeValidationError)return res.status(400).json(fail(e.message,400));
      console.error("[player-theme] 请求失败",e);
      return res.status(500).json(fail("主题操作失败，请稍后重试",500));
    }
  };
}
