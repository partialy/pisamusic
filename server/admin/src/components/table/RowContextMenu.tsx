import {useLayoutEffect,useRef,useState,useEffect} from "react";
import {createPortal} from "react-dom";
import {Menu,theme,type MenuProps} from "antd";
import "./rowContextMenu.css";
export type RowAction={key:string;label:string;icon?:React.ReactNode;disabled?:boolean;danger?:boolean;run:()=>void}|{type:"divider";key:string};
export type MenuTarget={x:number;y:number;rowId:string;anchor:HTMLElement;actions:RowAction[]};
export default function RowContextMenu({target,onClose}:{target:MenuTarget;onClose:()=>void}){
 const ref=useRef<HTMLDivElement>(null);
 const {token}=theme.useToken();
 const [pos,setPos]=useState({x:target.x,y:target.y});
 useLayoutEffect(()=>{
  const node=ref.current;if(!node)return;
  const rect=node.getBoundingClientRect();
  setPos({x:Math.max(4,Math.min(target.x,window.innerWidth-rect.width-4)),y:Math.max(4,Math.min(target.y,window.innerHeight-rect.height-4))});
  node.querySelector<HTMLElement>('[role="menu"]')?.focus({preventScroll:true});
 },[target]);
 useEffect(()=>{
  const outside=(e:Event)=>{if(e.target instanceof Node&&!ref.current?.contains(e.target))onClose();};
  const escape=(e:KeyboardEvent)=>{if(e.key==="Escape"){e.preventDefault();e.stopPropagation();onClose();target.anchor.focus({preventScroll:true});}};
  const resize=()=>onClose();
  document.addEventListener("pointerdown",outside,true);document.addEventListener("scroll",outside,true);
  document.addEventListener("contextmenu",outside,true);document.addEventListener("keydown",escape,true);window.addEventListener("resize",resize);
  return ()=>{document.removeEventListener("pointerdown",outside,true);document.removeEventListener("scroll",outside,true);document.removeEventListener("contextmenu",outside,true);document.removeEventListener("keydown",escape,true);window.removeEventListener("resize",resize);};
 },[onClose,target]);
 const items:MenuProps["items"]=target.actions.map(a=>"type" in a?{type:"divider",key:a.key}:{key:a.key,label:a.label,icon:a.icon?<span aria-hidden="true">{a.icon}</span>:undefined,disabled:a.disabled,danger:a.danger});
 return createPortal(<div ref={ref} className="pisa-row-context-menu" style={{left:pos.x,top:pos.y,background:token.colorBgElevated,border:`1px solid ${token.colorBorderSecondary}`,boxShadow:token.boxShadowSecondary,borderRadius:token.borderRadiusLG}} onContextMenu={e=>e.preventDefault()}>
 <Menu selectable={false} mode="vertical" items={items} style={{borderInlineEnd:0,background:"transparent"}} onClick={({key})=>{
 const action=target.actions.find(a=>a.key===key);if(action&&!("type" in action)&&!action.disabled){onClose();action.run();}
 }}/></div>,document.body);
}
