import { useRef } from "react";
import { Button, Dropdown, Space, Tag, Tooltip, Typography } from "antd";
import type { MenuProps } from "antd";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  DownOutlined,
  FileImageOutlined,
  HolderOutlined,
  PlusOutlined,
  ThunderboltOutlined,
} from "@ant-design/icons";
import type { BlockCapabilities, InsertDirection, UnifiedBlock, UnifiedBlockKind } from "./types";

const { Text } = Typography;

type Props = {
  blocks: UnifiedBlock[];
  selectedIndex: number;
  capabilities: BlockCapabilities;
  errors: Map<number, string>;
  disabled: boolean;
  onSelect: (index: number) => void;
  onInsert: (index: number, direction: InsertDirection, kind: UnifiedBlockKind) => void;
  onMove: (from: number, to: number) => void;
  onDelete: (index: number) => void;
};

function summarizeBlock(block: UnifiedBlock): string {
  if (block.kind === "image") {
    return block.alt?.trim() || (block.fileId ? "已上传图片" : "待上传图片");
  }
  const normalized = block.text.replace(/\s+/g, " ").trim();
  if (!normalized) return block.kind === "highlight" ? "（空高亮块）" : "（空文字块）";
  return normalized.length > 28 ? `${normalized.slice(0, 28)}…` : normalized;
}

function kindMeta(kind: UnifiedBlockKind): { label: string; color: string } {
  if (kind === "image") return { label: "图片", color: "purple" };
  if (kind === "highlight") return { label: "高亮", color: "orange" };
  return { label: "文字", color: "blue" };
}

export function BlockListPane({
  blocks,
  selectedIndex,
  capabilities,
  errors,
  disabled,
  onSelect,
  onInsert,
  onMove,
  onDelete,
}: Props) {
  const dragging = useRef<number | null>(null);
  const atLimit = blocks.length >= capabilities.maxBlocks;

  const buildInsertMenu = (index: number, direction: InsertDirection): MenuProps["items"] => {
    const items: MenuProps["items"] = [
      {
        key: "text",
        icon: <PlusOutlined />,
        label: direction === "above" ? "上方插入文字块" : "下方插入文字块",
        onClick: () => onInsert(index, direction, "text"),
      },
      {
        key: "image",
        icon: <FileImageOutlined />,
        label: direction === "above" ? "上方插入图片块" : "下方插入图片块",
        onClick: () => onInsert(index, direction, "image"),
      },
    ];
    if (capabilities.supportsHighlight) {
      items.push({
        key: "highlight",
        icon: <ThunderboltOutlined />,
        label: direction === "above" ? "上方插入高亮块" : "下方插入高亮块",
        onClick: () => onInsert(index, direction, "highlight"),
      });
    }
    return items;
  };

  return (
    <section className="pisa-panel flex min-h-0 flex-col">
      <div className="pisa-panel-head flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <h3 className="pisa-panel-title">内容块</h3>
          <Tag className="!mr-0 text-[11px]">{blocks.length}/{capabilities.maxBlocks}</Tag>
        </div>
        <Space size={4}>
          <Tooltip title="在末尾添加文字块">
            <Button
              size="small"
              icon={<PlusOutlined />}
              disabled={disabled || atLimit}
              onClick={() => onInsert(Math.max(0, blocks.length - 1), "below", "text")}
            >
              文字
            </Button>
          </Tooltip>
          <Tooltip title="在末尾添加图片块">
            <Button
              size="small"
              icon={<FileImageOutlined />}
              disabled={disabled || atLimit}
              onClick={() => onInsert(Math.max(0, blocks.length - 1), "below", "image")}
            />
          </Tooltip>
          {capabilities.supportsHighlight && (
            <Tooltip title="在末尾添加高亮块">
              <Button
                size="small"
                icon={<ThunderboltOutlined />}
                disabled={disabled || atLimit}
                onClick={() => onInsert(Math.max(0, blocks.length - 1), "below", "highlight")}
              />
            </Tooltip>
          )}
        </Space>
      </div>

      <div className="pisa-panel-body flex-1 space-y-1.5 overflow-y-auto p-2.5 max-h-[560px]">
        {blocks.length === 0 ? (
          <div className="rounded-lg border border-dashed border-[var(--pisa-page-line)] px-3 py-6 text-center text-xs pisa-text-secondary">
            暂无内容块，请点击上方按钮添加。
          </div>
        ) : (
          blocks.map((block, index) => {
            const selected = index === selectedIndex;
            const meta = kindMeta(block.kind);
            const errorMsg = errors.get(index);
            return (
              <div
                key={block.id}
                role="button"
                tabIndex={0}
                onClick={() => onSelect(index)}
                onKeyDown={(event) => {
                  if (event.target === event.currentTarget && ["Enter", " "].includes(event.key)) {
                    event.preventDefault();
                    onSelect(index);
                  }
                }}
                onDragOver={(event) => {
                  if (dragging.current !== null && !disabled) event.preventDefault();
                }}
                onDrop={(event) => {
                  if (dragging.current === null || disabled) return;
                  event.preventDefault();
                  onMove(dragging.current, index);
                  dragging.current = null;
                }}
                className={`group rounded-lg border px-2.5 py-2 transition-colors cursor-pointer ${
                  selected
                    ? "border-[var(--pisa-shell-accent)] bg-[var(--pisa-shell-accent-bg)]"
                    : "border-[var(--pisa-page-line)] hover:border-[var(--pisa-shell-accent)]/60"
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex min-w-0 flex-1 items-center gap-1.5 overflow-hidden">
                    <span
                      title="拖动排序"
                      draggable={!disabled}
                      className="shrink-0 cursor-grab pisa-text-tertiary hover:pisa-text-primary"
                      onClick={(e) => e.stopPropagation()}
                      onDragStart={(event) => {
                        dragging.current = index;
                        event.dataTransfer.setData("text/plain", String(index));
                      }}
                      onDragEnd={() => {
                        dragging.current = null;
                      }}
                    >
                      <HolderOutlined />
                    </span>
                    <Tag color={meta.color} className="!mr-0 shrink-0 text-[11px]">{meta.label}</Tag>
                    <Text type="secondary" className="shrink-0 whitespace-nowrap text-[11px] font-mono">#{index + 1}</Text>
                    {block.action && <Tag color="cyan" className="!mr-0 shrink-0 text-[10px]">动作</Tag>}
                    {errorMsg && (
                      <Tooltip title={errorMsg}>
                        <Tag color="error" className="!mr-0 shrink-0 text-[10px]">缺项</Tag>
                      </Tooltip>
                    )}
                  </div>

                  <Space size={0} className="shrink-0" onClick={(e) => e.stopPropagation()}>
                    <Dropdown
                      trigger={["click"]}
                      disabled={disabled || atLimit}
                      menu={{ items: buildInsertMenu(index, "above") }}
                    >
                      <Tooltip title="在上方插入内容块">
                        <Button type="text" size="small" className="!px-1 text-[11px]" disabled={disabled || atLimit}>
                          ↑<PlusOutlined className="ml-0.5 text-[10px]" />
                        </Button>
                      </Tooltip>
                    </Dropdown>
                    <Dropdown
                      trigger={["click"]}
                      disabled={disabled || atLimit}
                      menu={{ items: buildInsertMenu(index, "below") }}
                    >
                      <Tooltip title="在下方插入内容块">
                        <Button type="text" size="small" className="!px-1 text-[11px]" disabled={disabled || atLimit}>
                          ↓<PlusOutlined className="ml-0.5 text-[10px]" /><DownOutlined className="text-[8px]" />
                        </Button>
                      </Tooltip>
                    </Dropdown>
                    <Tooltip title="上移">
                      <Button
                        type="text"
                        size="small"
                        className="!px-1"
                        icon={<ArrowUpOutlined />}
                        disabled={disabled || index === 0}
                        onClick={() => onMove(index, index - 1)}
                      />
                    </Tooltip>
                    <Tooltip title="下移">
                      <Button
                        type="text"
                        size="small"
                        className="!px-1"
                        icon={<ArrowDownOutlined />}
                        disabled={disabled || index === blocks.length - 1}
                        onClick={() => onMove(index, index + 1)}
                      />
                    </Tooltip>
                    <Tooltip title="删除块">
                      <Button
                        type="text"
                        danger
                        size="small"
                        className="!px-1"
                        icon={<DeleteOutlined />}
                        disabled={disabled || blocks.length <= capabilities.minBlocks}
                        onClick={() => onDelete(index)}
                      />
                    </Tooltip>
                  </Space>
                </div>

                <div className="mt-1 flex items-center gap-2 pl-4">
                  {block.kind === "image" && block.url && (
                    <img
                      src={block.url}
                      alt={block.alt || "缩略图"}
                      className="h-6 w-6 shrink-0 rounded object-cover border border-[var(--pisa-page-line)]"
                    />
                  )}
                  <span className="truncate text-xs pisa-text-primary">{summarizeBlock(block)}</span>
                </div>
              </div>
            );
          })
        )}
      </div>
    </section>
  );
}
