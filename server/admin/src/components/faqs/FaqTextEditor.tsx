import {Col,Input,InputNumber,Row,Space,Switch,Typography} from "antd";
import type {ReactNode} from "react";
import type {FaqDraft} from "../../types/faq";
import {FaqContentPreview} from "./FaqContentPreview";

type Fields=Pick<FaqDraft,"title"|"sortOrder"|"visible">;
export function FaqBasicFields({draft,disabled,onChange,extra}:{draft:Fields;disabled:boolean;onChange:(patch:Partial<Fields>)=>void;extra?:ReactNode}){
  return <div className="space-y-3">
    <div><Typography.Text strong>问题标题</Typography.Text><Input value={draft.title} maxLength={200} showCount disabled={disabled} onChange={e=>onChange({title:e.target.value})} placeholder="请输入问题标题"/></div>
    <Space wrap size="large">{extra}<Space>排序<InputNumber value={draft.sortOrder} precision={0} disabled={disabled} onChange={v=>onChange({sortOrder:v??0})}/></Space><Space>显示<Switch checked={draft.visible} disabled={disabled} onChange={v=>onChange({visible:v})}/></Space></Space>
  </div>;
}
export function FaqTextEditor({draft,disabled,onChange}:{draft:Pick<FaqDraft,"title"|"answerHtml">;disabled:boolean;onChange:(html:string)=>void}){
  return <Row gutter={[16,16]}>
    <Col xs={24} lg={14}><Typography.Title level={5}>内容编辑</Typography.Title><Input.TextArea rows={14} value={draft.answerHtml} disabled={disabled} maxLength={10000} showCount placeholder="输入 HTML 片段，仅支持安全排版标签" onChange={e=>onChange(e.target.value)}/></Col>
    <Col xs={24} lg={10}><Typography.Title level={5}>实时预览</Typography.Title><div className="border rounded-lg p-3 dark:border-slate-700"><Typography.Title level={5}>{draft.title||"问题标题"}</Typography.Title><FaqContentPreview type="text" answerHtml={draft.answerHtml} blocks={[]}/></div></Col>
  </Row>;
}
