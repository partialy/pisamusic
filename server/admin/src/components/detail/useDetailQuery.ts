import {useEffect,useState,useCallback} from "react";
export function useDetailQuery<T>(key:string,load:()=>Promise<T>){
 const [state,setState]=useState<{key:string;value?:T;error?:string;loading:boolean}>({key,loading:true});
 const [revision,setRevision]=useState(0);
 const refresh=useCallback(()=>setRevision(v=>v+1),[]);
 useEffect(()=>{let active=true;setState(s=>({key,value:s.key===key?s.value:undefined,loading:true}));load().then(value=>{if(active)setState({key,value,loading:false})}).catch(e=>{if(active)setState({key,error:e instanceof Error?e.message:"查询失败",loading:false})});return()=>{active=false};},[key,revision]);
 return {value:state.key===key?state.value:undefined,error:state.key===key?state.error:undefined,loading:state.key!==key||state.loading,refresh};
}