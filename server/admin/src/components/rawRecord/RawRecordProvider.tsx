import {createContext,useContext,useEffect,useState,type ReactNode} from "react";
import {useLocation} from "react-router-dom";
import type {RawTarget} from "../../types/rawRecord";
import RawRecordDrawer from "./RawRecordDrawer";
const Context=createContext<(target:RawTarget)=>void>(()=>{throw Error("原始数据查看器未挂载");});
export const useOpenRawRecord=()=>useContext(Context);
export default function RawRecordProvider({children}:{children:ReactNode}){
 const [target,setTarget]=useState<RawTarget|null>(null);const location=useLocation();
 useEffect(()=>setTarget(null),[location.pathname,location.search]);
 return <Context.Provider value={setTarget}>{children}{target&&<RawRecordDrawer key={target.entity+":"+target.id} target={target} onClose={()=>setTarget(null)}/>}</Context.Provider>;
}
