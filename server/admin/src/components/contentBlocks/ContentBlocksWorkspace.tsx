import type { ReactNode } from "react";
import { useEffect, useMemo, useState } from "react";
import { Segmented, Typography } from "antd";
import type { Platform } from "../../shared/pmAction/protocol";
import { createDefaultUnifiedBlock, getBlockErrors } from "./adapters";
import { BlockInspectorPane } from "./BlockInspectorPane";
import { BlockListPane } from "./BlockListPane";
import type {
  BlockCapabilities,
  BlockImageUploader,
  InsertDirection,
  UnifiedBlock,
  UnifiedBlockKind,
} from "./types";

type NarrowPane = "outline" | "inspector" | "preview";

type Props = {
  blocks: UnifiedBlock[];
  capabilities: BlockCapabilities;
  imageUploader: BlockImageUploader;
  disabled?: boolean;
  onChange: (next: UnifiedBlock[]) => void;
  renderPreview: (ctx: { platform: Platform }) => ReactNode;
};

export function ContentBlocksWorkspace({
  blocks,
  capabilities,
  imageUploader,
  disabled = false,
  onChange,
  renderPreview,
}: Props) {
  const [selectedIndex, setSelectedIndex] = useState(0);
  const [previewPlatform, setPreviewPlatform] = useState<Platform>("android");
  const [narrowPane, setNarrowPane] = useState<NarrowPane>("outline");

  useEffect(() => {
    if (blocks.length === 0) {
      if (selectedIndex !== 0) setSelectedIndex(0);
      return;
    }
    if (selectedIndex >= blocks.length) {
      setSelectedIndex(blocks.length - 1);
    }
  }, [blocks.length, selectedIndex]);

  const errors = useMemo(() => getBlockErrors(blocks, capabilities), [blocks, capabilities]);
  const currentBlock = blocks[selectedIndex];

  const handleInsert = (index: number, direction: InsertDirection, kind: UnifiedBlockKind) => {
    if (disabled || blocks.length >= capabilities.maxBlocks) return;
    const targetIndex = blocks.length === 0 ? 0 : direction === "above" ? index : index + 1;
    const next = [...blocks];
    next.splice(targetIndex, 0, createDefaultUnifiedBlock(kind));
    onChange(next);
    setSelectedIndex(targetIndex);
    setNarrowPane("inspector");
  };

  const handleMove = (from: number, to: number) => {
    if (disabled || from === to || to < 0 || to >= blocks.length || !blocks[from]) return;
    const next = [...blocks];
    const [item] = next.splice(from, 1);
    next.splice(to, 0, item);
    onChange(next);
    if (selectedIndex === from) {
      setSelectedIndex(to);
    } else if (selectedIndex > from && selectedIndex <= to) {
      setSelectedIndex(selectedIndex - 1);
    } else if (selectedIndex < from && selectedIndex >= to) {
      setSelectedIndex(selectedIndex + 1);
    }
  };

  const handleDelete = (index: number) => {
    if (disabled || blocks.length <= capabilities.minBlocks) return;
    const next = blocks.filter((_, i) => i !== index);
    onChange(next);
    if (selectedIndex >= next.length) {
      setSelectedIndex(Math.max(0, next.length - 1));
    } else if (index < selectedIndex) {
      setSelectedIndex(selectedIndex - 1);
    }
  };

  const handleUpdateCurrent = (updated: UnifiedBlock) => {
    onChange(blocks.map((item, i) => (i === selectedIndex ? updated : item)));
  };

  return (
    <div className="space-y-3">
      <div className="xl:hidden">
        <Segmented<NarrowPane>
          block
          value={narrowPane}
          onChange={setNarrowPane}
          options={[
            { label: `块列表 (${blocks.length})`, value: "outline" },
            { label: `块属性${currentBlock ? ` #${selectedIndex + 1}` : ""}`, value: "inspector" },
            { label: "实时预览", value: "preview" },
          ]}
        />
      </div>

      <div className="grid min-w-0 gap-3 xl:grid-cols-[360px_minmax(0,1fr)_340px]">
        <div className={`min-w-0 ${narrowPane === "outline" ? "" : "hidden xl:block"}`}>
          <BlockListPane
            blocks={blocks}
            selectedIndex={selectedIndex}
            capabilities={capabilities}
            errors={errors}
            disabled={disabled}
            onSelect={(idx) => {
              setSelectedIndex(idx);
              setNarrowPane("inspector");
            }}
            onInsert={handleInsert}
            onMove={handleMove}
            onDelete={handleDelete}
          />
        </div>

        <div className={`min-w-0 ${narrowPane === "inspector" ? "" : "hidden xl:block"}`}>
          <BlockInspectorPane
            block={currentBlock}
            index={selectedIndex}
            capabilities={capabilities}
            imageUploader={imageUploader}
            disabled={disabled}
            error={errors.get(selectedIndex)}
            onChange={handleUpdateCurrent}
          />
        </div>

        <aside className={`pisa-panel flex min-h-0 flex-col min-w-0 ${narrowPane === "preview" ? "" : "hidden xl:flex"}`}>
          <div className="pisa-panel-head flex items-center justify-between gap-2">
            <Typography.Text strong className="text-xs">实时预览</Typography.Text>
            <Segmented<Platform>
              size="small"
              value={previewPlatform}
              onChange={setPreviewPlatform}
              options={[
                { label: "手机端", value: "android" },
                { label: "桌面端", value: "desktop" },
              ]}
            />
          </div>
          <div className="pisa-panel-body flex-1 overflow-y-auto max-h-[560px]">
            {renderPreview({ platform: previewPlatform })}
          </div>
        </aside>
      </div>
    </div>
  );
}
