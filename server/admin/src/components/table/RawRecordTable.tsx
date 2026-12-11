import {Table,type TableProps} from "antd";
import {CopyOutlined,DatabaseOutlined} from "@ant-design/icons";
import {useLocation} from "react-router-dom";
import type {RawEntity} from "../../types/rawRecord";
import type {RowAction} from "./RowContextMenu";
import {copyRowValue,menuDivider,useRowContextMenu} from "../../hooks/useRowContextMenu";
import {useOpenRawRecord} from "../rawRecord/RawRecordProvider";

type Props<T extends object>=TableProps<T>&{rawEntity:RawEntity;rawActions?:(record:T)=>RowAction[]};
const empty:readonly never[]=[];
/** 保留 Table 原有布局、操作列与选择行为，只增加真实行的诊断菜单。 */
export default function RawRecordTable<T extends object>({rawEntity,rawActions,onRow,rowKey="id",dataSource,loading,...props}:Props<T>){
 const location=useLocation();
 const open=useOpenRawRecord();
 const getId=(row:T)=>String((typeof rowKey==="function"?rowKey(row):Reflect.get(row,String(rowKey)))??"");
 const page=props.pagination;
 const scope=rawEntity+":"+location.pathname+location.search+":"+(page?String(page.current)+":"+String(page.pageSize):"");
 const context=useRowContextMenu(dataSource??empty,scope,typeof loading==="object"?Boolean(loading.spinning):Boolean(loading),row=>{
  const id=getId(row);
  const actions=rawActions?.(row)??[];
  const invalid=!/^[A-Za-z0-9_-]{1,191}$/.test(id);
  return [...actions,...(actions.length?[menuDivider("raw-divider")]:[]),
    {key:"copy-id",label:"复制记录 ID",icon:<CopyOutlined/>,disabled:invalid,run:()=>copyRowValue(id)},
    {key:"raw-record",label:"原始数据",icon:<DatabaseOutlined/>,disabled:invalid,run:()=>open({entity:rawEntity,id})}];
 },getId);
 return <><Table<T> {...props} rowKey={rowKey} dataSource={dataSource} loading={loading} onRow={(row,index)=>{
  const base=onRow?.(row,index)??{};
  const extra=context.onRow(row);
  return {...base,...extra,className:[base.className,extra.className].filter(Boolean).join(" "),style:{...base.style,...extra.style},
    onContextMenu:e=>{base.onContextMenu?.(e);if(!e.defaultPrevented)extra.onContextMenu?.(e);},
    onKeyDown:e=>{base.onKeyDown?.(e);if(!e.defaultPrevented)extra.onKeyDown?.(e);}};
 }}/>{context.contextHolder}{context.menu}</>;
}
