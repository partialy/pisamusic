import { useRef } from "react";
import { Button, Card, ColorPicker, Input, Select, Space, Switch, Tag, Typography, message } from "antd";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  FileImageOutlined,
  PlusOutlined,
  BoldOutlined,
  ThunderboltOutlined,
} from "@ant-design/icons";
import { uploadAnnouncementImage } from "../../api/client";
import { ActionBindingField } from "../pmAction/ActionBindingField";
import type {
  AnnouncementAction,
  AnnouncementBlock,
  AnnouncementColor,
  AnnouncementContent,
  AnnouncementHighlightBlock,
  AnnouncementTextBlock,
} from "../../types/config";

import {
  announcementColorHex,
  announcementColors,
} from "../../utils/announcementPresentation";

const { Text } = Typography;

type Props = {
  announcementId: string;
  value: AnnouncementContent;
  onChange: (update: (value: AnnouncementContent) => AnnouncementContent) => void;
  uploadingBlock?: number;
  onUploadStateChange: (block?: number) => void;
  title?: string;
  description?: string;
};

function createTextBlock(): AnnouncementTextBlock {
  return { type: "text", text: "" };
}

function createHighlightBlock(): AnnouncementHighlightBlock {
  return { type: "highlight", color: "info", text: "", action: null };
}

function cloneBlocks(value: AnnouncementContent): AnnouncementBlock[] {
  return value.blocks.map((block) => ({ ...block }));
}

export function AnnouncementEditor({
  announcementId,
  value,
  onChange,
  uploadingBlock,
  onUploadStateChange,
  title = "公告内容",
  description = "仅支持文字、换行、图片和可操作高亮块，不支持 HTML。",
}: Props) {
  const uploading = uploadingBlock !== undefined;
  const inputRefs = useRef<Record<number, HTMLInputElement | null>>({});

  const updateBlocks = (blocks: AnnouncementBlock[]) => onChange(() => ({ schemaVersion: 2, blocks }));
  const updateBlock = (index: number, block: AnnouncementBlock) => {
    onChange((current) => ({
      ...current,
      blocks: current.blocks.map((item, position) => position === index ? block : item),
    }));
  };

  const removeBlock = (index: number) => {
    if (value.blocks.length <= 1) {
      message.warning("公告至少保留一个内容块");
      return;
    }
    updateBlocks(value.blocks.filter((_, current) => current !== index));
  };
  const moveBlock = (index: number, direction: -1 | 1) => {
    const target = index + direction;
    if (target < 0 || target >= value.blocks.length) return;
    const blocks = cloneBlocks(value);
    [blocks[index], blocks[target]] = [blocks[target], blocks[index]];
    updateBlocks(blocks);
  };

  const addBlock = (block: AnnouncementBlock) => updateBlocks([...cloneBlocks(value), block]);

  const uploadImage = async (index: number, file: File) => {
    if (uploading) return;
    onUploadStateChange(index);
    try {
      const uploaded = await uploadAnnouncementImage(file, announcementId, (progress) => {
        const input = inputRefs.current[index];
        if (input) input.dataset.progress = String(progress);
      });
      onChange((current) => ({
        ...current,
        blocks: current.blocks.map((block, position) => (
          position === index && block.type === "image"
            ? { type: "image", fileId: uploaded.fileId, alt: block.alt.trim() || file.name, url: uploaded.url }
            : block
        )),
      }));
      message.success("公告图片上传成功");
    } catch (error) {
      message.error(error instanceof Error ? error.message : "公告图片上传失败");
    } finally {
      onUploadStateChange();
      const input = inputRefs.current[index];
      if (input) input.value = "";
    }
  };

  const updateHighlight = (index: number, changes: Partial<AnnouncementHighlightBlock>) => {
    const current = value.blocks[index];
    if (current?.type !== "highlight") return;
    updateBlock(index, { ...current, ...changes });
  };

  const updateAction = (index: number, action: AnnouncementAction) => updateHighlight(index, { action });

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <Text strong className="text-xs">{title}</Text>
          <div className="text-[11px] pisa-text-secondary">{description}</div>
        </div>
        <Space size={6} wrap>
          <Button size="small" icon={<PlusOutlined />} disabled={uploading} onClick={() => addBlock(createTextBlock())}>文字</Button>
          <Button size="small" icon={<FileImageOutlined />} disabled={uploading} onClick={() => addBlock({ type: "image", fileId: "", alt: "" })}>图片</Button>
          <Button size="small" icon={<ThunderboltOutlined />} disabled={uploading} onClick={() => addBlock(createHighlightBlock())}>高亮块</Button>
        </Space>
      </div>

      {value.blocks.map((block, index) => (
        <Card key={`${index}-${block.type}`} size="small" className="rounded-xl border-slate-200" title={<Space size={6}><Tag color={block.type === "text" ? "blue" : block.type === "image" ? "purple" : "orange"}>{block.type === "text" ? "文字" : block.type === "image" ? "图片" : "高亮"}</Tag><span className="text-xs pisa-text-secondary">内容块 #{index + 1}</span></Space>} extra={<Space size={2}>
          <Button type="text" size="small" aria-label="上移内容块" icon={<ArrowUpOutlined />} disabled={uploading || index === 0} onClick={() => moveBlock(index, -1)} />
          <Button type="text" size="small" aria-label="下移内容块" icon={<ArrowDownOutlined />} disabled={uploading || index === value.blocks.length - 1} onClick={() => moveBlock(index, 1)} />
          <Button type="text" danger size="small" aria-label="删除内容块" icon={<DeleteOutlined />} disabled={uploading} onClick={() => removeBlock(index)} />
        </Space>}>
          {block.type === "text" && (
              <div className="space-y-2">
                <Input.TextArea rows={4} value={block.text} onChange={(event) => updateBlock(index, { ...block, text: event.target.value })} placeholder="请输入公告文字，直接回车换行；预览中会与高亮内容连续排版" />
                <Space size={12} wrap>
                  <Space size={6}>
                    <BoldOutlined className="pisa-text-secondary" />
                    <label htmlFor={`announcement-bold-${index}`} className="text-xs pisa-text-secondary">加粗</label>
                    <Switch id={`announcement-bold-${index}`} checked={Boolean(block.bold)} onChange={(bold) => updateBlock(index, { ...block, bold })} />
                  </Space>
                  <Space size={6}>
                    <label htmlFor={`announcement-italic-${index}`} className="text-xs pisa-text-secondary">斜体</label>
                    <Switch id={`announcement-italic-${index}`} checked={Boolean(block.italic)} onChange={(italic) => updateBlock(index, { ...block, italic: italic || undefined })} />
                  </Space>
                  <Space size={6}>
                    <span className="text-xs pisa-text-secondary">文字颜色</span>
                    <ColorPicker
                      value={block.color ? announcementColorHex(block.color) : "#475569"}
                      onChange={(color) => updateBlock(index, { ...block, color: color.toHexString() })}
                    />
                    {block.color && (
                      <Button type="link" size="small" onClick={() => updateBlock(index, { ...block, color: undefined })}>恢复默认</Button>
                    )}
                  </Space>
                </Space>
              </div>
          )}

          {block.type === "image" && (
            <div className="space-y-2">
              {block.url ? <img src={block.url} alt={block.alt || "公告图片"} className="max-h-56 max-w-full rounded-lg border border-slate-200 object-contain" /> : <div className="rounded-lg border border-dashed border-slate-300 p-6 text-center text-xs pisa-text-secondary">请选择图片上传</div>}
              <Space wrap>
                <Button loading={uploadingBlock === index} disabled={uploading} onClick={() => inputRefs.current[index]?.click()}>选择图片</Button>
                <Input value={block.alt} onChange={(event) => updateBlock(index, { ...block, alt: event.target.value })} placeholder="图片说明（可选）" className="w-56" />
                <input ref={(element) => { inputRefs.current[index] = element; }} type="file" accept="image/jpeg,image/png,image/webp" hidden onChange={(event) => { const file = event.target.files?.[0]; if (file) void uploadImage(index, file); }} />
              </Space>
              {block.fileId && <div className="text-[11px] pisa-text-secondary">文件记录：{block.fileId}</div>}
            </div>
          )}

          {block.type === "highlight" && (
            <div className="space-y-2">
              <Input.TextArea rows={2} value={block.text} onChange={(event) => updateHighlight(index, { text: event.target.value })} placeholder="高亮块显示文字，支持换行" />
              <div className="grid grid-cols-1 gap-2 md:grid-cols-2">
                <Space.Compact block>
                  <Select className="min-w-28" value={announcementColors.some((item) => item.value === block.color) ? block.color : undefined} placeholder="快捷颜色" options={announcementColors.map(({ label, value }) => ({ label, value }))} onChange={(color: AnnouncementColor) => updateHighlight(index, { color })} />
                  <ColorPicker value={announcementColorHex(block.color)} presets={[{ label: "快捷颜色", colors: announcementColors.map((item) => item.hex) }]} showText onChange={(color) => updateHighlight(index, { color: color.toHexString() })} />
                </Space.Compact>
                <Input value={block.actionLabel ?? ""} onChange={event=>updateHighlight(index,{actionLabel:event.target.value||undefined})} placeholder="动作提示文本（可选）" />
              </div>
              <ActionBindingField value={block.action} onChange={action=>updateAction(index,action)} />
            </div>
          )}
        </Card>
      ))}
    </div>
  );
}
