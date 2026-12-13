import { useState } from "react";
import { Button, Modal, Space, Typography } from "antd";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { ProtocolError, describeAction, definition, parseAction, type ActionBinding } from "../../shared/pmAction/protocol";
import { ActionBindingEditor, defaultActionDraft, serializeBinding, toBindingDraft, type BindingDraft } from "./PmActionEditor";

/** Edits a draft in a modal; the parent only receives a fully valid binding. */
export function ActionBindingField({value,onChange,allowEmpty=true}:{value?:ActionBinding|null;onChange:(value:ActionBinding|null)=>void;allowEmpty?:boolean}){
  const [draft,setDraft]=useState<BindingDraft|null>(null);
  let binding:ActionBinding|undefined;
  let error:string|undefined;
  if(draft){try{binding=serializeBinding(draft);}catch(e){error=e instanceof ProtocolError?e.message:"动作配置无效";}}
  return <>
    <Space wrap>
      <Typography.Text>{value?definition(parseAction(value.default).operation).label:"未配置动作"}</Typography.Text>
      <Button size="small" onClick={()=>setDraft(value?toBindingDraft(value):{default:defaultActionDraft()})}>{value?"编辑动作":"配置动作"}</Button>
      {allowEmpty&&value&&<Button size="small" type="link" onClick={()=>onChange(null)}>清除动作</Button>}
    </Space>
    {value&&<Typography.Paragraph type="secondary" style={{margin:0,overflowWrap:"anywhere"}}>{describeAction(parseAction(value.default))}</Typography.Paragraph>}
    <Modal open={draft!==null} title={<ModalTitle title="配置执行动作" />} width={MODAL_WIDTH.md} onCancel={()=>setDraft(null)}
      okText="确定" cancelText="取消" okButtonProps={{disabled:!binding}}
      onOk={()=>{if(binding){onChange(binding);setDraft(null);}}}>
      {draft&&<ActionBindingEditor value={draft} onChange={setDraft}/>}
      {error&&<Typography.Text type="danger">{error}</Typography.Text>}
    </Modal>
  </>;
}
