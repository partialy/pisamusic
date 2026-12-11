
import { useRef } from "react";
import { Button, Card, Image, Input, Select, Space, Switch, Upload } from "antd";
import { ArrowDownOutlined, ArrowUpOutlined, DeleteOutlined, HolderOutlined, PlusOutlined, UploadOutlined } from "@ant-design/icons";
import type { QaBlock } from "../../types/faq";
import { ActionBindingField } from "../pmAction/ActionBindingField";

type Props = {
  blocks: QaBlock[];
  disabled: boolean;
  onChange: (blocks: QaBlock[]) => void;
  onUpload: (file: File) => Promise<void>;
};

const colors = [
  { value: "neutral", label: "正文" }, { value: "primary", label: "主色" },
  { value: "info", label: "信息" }, { value: "success", label: "成功" },
  { value: "warning", label: "警告" }, { value: "danger", label: "危险" },
  { value: "custom", label: "自定义颜色" },
];

export function FaqBlocksEditor({ blocks, disabled, onChange, onUpload }: Props) {
  const dragging = useRef<number | null>(null);
  const update = (index: number, value: QaBlock) => onChange(blocks.map((block, i) => i === index ? value : block));

  function move(from: number, to: number) {
    if (disabled || from === to || to < 0 || to >= blocks.length || !blocks[from]) return;
    const next = [...blocks];
    const [block] = next.splice(from, 1);
    next.splice(to, 0, block);
    onChange(next);
  }

  return (
    <fieldset disabled={disabled} className="min-w-0 space-y-3">
      <legend className="mb-2 font-medium">答案内容</legend>
      {blocks.map((block, index) => (
        <Card
          key={index}
          size="small"
          title={block.type === "text" ? "文字块" : "图片"}
          onDragOver={event => { if (dragging.current !== null) event.preventDefault(); }}
          onDrop={event => {
            if (dragging.current === null) return;
            event.preventDefault();
            move(dragging.current, index);
            dragging.current = null;
          }}
          extra={
            <Space size={4}>
              <span
                title="拖动排序"
                draggable={!disabled}
                className="cursor-grab pisa-text-secondary"
                onDragStart={event => { dragging.current = index; event.dataTransfer.setData("text/plain", String(index)); }}
                onDragEnd={() => { dragging.current = null; }}
              ><HolderOutlined /></span>
              <Button size="small" aria-label="上移内容块" icon={<ArrowUpOutlined />}
                disabled={disabled || index === 0} onClick={() => move(index, index - 1)} />
              <Button size="small" aria-label="下移内容块" icon={<ArrowDownOutlined />}
                disabled={disabled || index === blocks.length - 1} onClick={() => move(index, index + 1)} />
              <Button size="small" danger aria-label="删除内容块" icon={<DeleteOutlined />}
                disabled={disabled} onClick={() => onChange(blocks.filter((_, i) => i !== index))} />
            </Space>
          }
        >
          <div className="space-y-3">
            {block.type === "text" ? (
              <>
                <Input.TextArea
                  aria-label="文字内容" value={block.content} rows={3} maxLength={5000} showCount disabled={disabled}
                  placeholder="输入答复或行内动作文字" onChange={event => update(index, { ...block, content: event.target.value })}
                />
                <Space wrap>
                  <label className="text-xs">颜色</label>
                  <Select aria-label="文字颜色" value={block.color?.startsWith("#") ? "custom" : block.color ?? "neutral"}
                    disabled={disabled} options={colors} style={{ width: 122 }}
                    onChange={value => update(index, { ...block, color: value === "custom" ? "#333333" : value })} />
                  {block.color?.startsWith("#") && (
                    <Input aria-label="十六进制颜色" value={block.color} maxLength={7} style={{ width: 95 }}
                      disabled={disabled} onChange={event => update(index, { ...block, color: "#" + event.target.value.replace(/^#/, "") })} />
                  )}
                  <label className="text-xs">加粗 <Switch size="small" aria-label="加粗" checked={block.bold}
                    disabled={disabled} onChange={bold => update(index, { ...block, bold })} /></label>
                  <label className="text-xs">斜体 <Switch size="small" aria-label="斜体" checked={block.italic}
                    disabled={disabled} onChange={italic => update(index, { ...block, italic })} /></label>
                </Space>
                <div><ActionBindingField value={block.action} onChange={action => update(index, { ...block, action })} /></div>
              </>
            ) : (
              <div className="flex flex-wrap items-start gap-3">
                {block.content && <Image width={112} src={block.content} alt={block.alt} />}
                <Input aria-label="图片说明" className="min-w-[155px] flex-1" maxLength={200} value={block.alt}
                  placeholder="图片说明（可选）" disabled={disabled}
                  onChange={event => update(index, { ...block, alt: event.target.value })} />
              </div>
            )}
            <Space size={6}>
              <label className="text-xs">末尾换行</label>
              <Select<number> aria-label="末尾换行" size="small" value={block.end_wrap} disabled={disabled}
                options={[0, 1, 2, 3].map(value => ({ value, label: value ? value + " 行" : "不换行" }))}
                onChange={end_wrap => update(index, { ...block, end_wrap })} />
            </Space>
          </div>
        </Card>
      ))}
      <Space wrap>
        <Button disabled={disabled || blocks.length >= 60} icon={<PlusOutlined />}
          onClick={() => onChange([...blocks, { type: "text", content: "", sort: blocks.length, end_wrap: 0 }])}>添加文字</Button>
        <Upload showUploadList={false} accept="image/jpeg,image/png,image/webp" disabled={disabled || blocks.length >= 60}
          beforeUpload={file => { void onUpload(file); return false; }}>
          <Button disabled={disabled || blocks.length >= 60} icon={<UploadOutlined />}>上传图片</Button>
        </Upload>
        <span className="pisa-text-tertiary text-xs">最多 60 个内容块</span>
      </Space>
    </fieldset>
  );
}
