import { createContext,useContext } from "react";
export type Target={type:"user";id:string;tab?:string}|{type:"device";id:string;kind:"android"|"desktop";tab?:string};
export const DetailContext=createContext<(target:Target)=>void>(()=>{throw Error("详情容器未挂载")});
export const useOpenDetail=()=>useContext(DetailContext);