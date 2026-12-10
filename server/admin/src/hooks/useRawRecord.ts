import {useEffect,useRef,useState} from "react";
import type {RawRecord,RawTarget} from "../types/rawRecord";
import {fetchRawRecord} from "../api/rawRecords";
type State={key:string;value?:RawRecord;error?:string;loading:boolean};
export function useRawRecord(target:RawTarget){
 const key=target.entity+":"+target.id;
 const [state,setState]=useState<State>({key,loading:true});
 const [revision,setRevision]=useState(0);const generation=useRef(0);
 useEffect(()=>{
  const controller=new AbortController();const seq=++generation.current;
  setState(s=>({key,value:s.key===key?s.value:undefined,loading:true}));
  fetchRawRecord(target,controller.signal).then(value=>{if(seq===generation.current&&!controller.signal.aborted)setState({key,value,loading:false});}).catch(e=>{
   if(seq===generation.current&&!controller.signal.aborted)setState(s=>({key,value:s.key===key?s.value:undefined,error:e instanceof Error?e.message:"查询失败",loading:false}));
  });
  return ()=>controller.abort();
 },[key,revision]);
 return {value:state.key===key?state.value:undefined,error:state.key===key?state.error:undefined,loading:state.key!==key||state.loading,refresh:()=>setRevision(v=>v+1)};
}
