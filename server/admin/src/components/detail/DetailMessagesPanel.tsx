import {useState} from "react";
import {Alert,Button,message} from "antd";
import {fetchDirectMessages,deleteDirectMessage} from "../../api/client";
import type {DirectMessageTargetKind} from "../../types/config";
import UserDirectMessagesPanel from "../user/UserDirectMessagesPanel";
import {useDetailQuery} from "./useDetailQuery";
export default function DetailMessagesPanel({id,kind}:{id:string;kind:DirectMessageTargetKind}){
 const [offset,setOffset]=useState(0),[limit,setLimit]=useState(20);
 const q=useDetailQuery(kind+":"+id+":"+offset+":"+limit,()=>fetchDirectMessages({targetKind:kind,targetId:id,offset,limit}));
 async function remove(mid:string){try{await deleteDirectMessage(mid);message.success("留言已删除");if(q.value?.list.length===1&&offset>0)setOffset(Math.max(0,offset-limit));else q.refresh()}catch(e){message.error(e instanceof Error?e.message:"删除失败")}}
 return <><Button onClick={q.refresh}>刷新</Button>{q.error&&<Alert type="error" message={q.error}/>}<UserDirectMessagesPanel page={q.value??{list:[],total:0,offset,limit,hasMore:false}} loading={q.loading} onPageChange={setOffset} onPageSizeChange={size=>{setLimit(size);setOffset(0)}} onDelete={id=>void remove(id)}/></>;
}