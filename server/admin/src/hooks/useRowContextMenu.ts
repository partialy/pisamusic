import {useCallback,useEffect,useState,type HTMLAttributes} from "react";
import {theme,Modal,message} from "antd";
import type {CSSProperties} from "react";
import {createElement} from "react";
import RowContextMenu,{type RowAction,type MenuTarget} from "../components/table/RowContextMenu";
export const menuDivider=(key:string):RowAction=>({type:"divider",key});
export function copyRowValue(value:string){
 if(navigator.clipboard){void navigator.clipboard.writeText(value).then(()=>message.success("已复制到剪贴板"),()=>message.error("复制失败"));return;}
 const input=document.createElement("textarea");input.value=value;input.style.position="fixed";input.style.opacity="0";document.body.append(input);input.select();
 try{if(!document.execCommand("copy"))throw Error();void message.success("已复制到剪贴板");}catch{void message.error("复制失败");}finally{input.remove();}
}
export function useRowContextMenu<T extends object>(rows:readonly T[],scope:string,loading:boolean,getActions:(row:T)=>RowAction[],getRowId:(row:T)=>string=(row)=>String((row as {id?:string}).id??"")){
 const [target,setTarget]=useState<MenuTarget|null>(null);
 const {token}=theme.useToken();
 const [modal,contextHolder]=Modal.useModal();
 const close=useCallback(()=>setTarget(null),[]);
 useEffect(()=>{close();},[rows,scope,loading,close]);
 useEffect(()=>{window.addEventListener("pisa-row-context-open",close);return()=>window.removeEventListener("pisa-row-context-open",close);},[close]);
 const onRow=(row:T):HTMLAttributes<HTMLTableRowElement>=>({
  tabIndex:0,
  className:target?.rowId===getRowId(row)?"pisa-context-row-active":undefined,
  style:target?.rowId===getRowId(row)?({"--pisa-row-context-bg":token.colorPrimaryBg} as CSSProperties):undefined,
  onContextMenu:e=>{
   const el=e.target as HTMLElement;
   const selection=window.getSelection();
   if(loading||el.closest("input,textarea,select,[contenteditable=true]")||(selection?.toString()&&selection.anchorNode&&e.currentTarget.contains(selection.anchorNode)))return;
   e.preventDefault();e.stopPropagation();
   window.dispatchEvent(new Event("pisa-row-context-open"));
   setTarget({x:e.clientX,y:e.clientY,rowId:getRowId(row),anchor:e.currentTarget,actions:getActions(row)});
  },
  onKeyDown:e=>{
   if(loading||e.target!==e.currentTarget||!(e.key==="ContextMenu"||(e.shiftKey&&e.key==="F10")))return;
   e.preventDefault();const rect=e.currentTarget.getBoundingClientRect();
   window.dispatchEvent(new Event("pisa-row-context-open"));
   setTarget({x:rect.left+16,y:rect.top+16,rowId:getRowId(row),anchor:e.currentTarget,actions:getActions(row)});
  }
 });
 return {onRow,modal,contextHolder,menu:target?createElement(RowContextMenu,{target,onClose:close}):null};
}
