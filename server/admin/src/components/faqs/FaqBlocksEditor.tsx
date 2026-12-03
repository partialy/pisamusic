import { Button, Card, Empty, Image, Input, Space, Tooltip, Upload } from "antd";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  PlusOutlined,
  UploadOutlined,
} from "@ant-design/icons";
import type { FaqBlock } from "../../types/faq";

type Props = {
  blocks: FaqBlock[];
  disabled: boolean;
  onChange: (blocks: FaqBlock[]) => void;
  onUpload: (file: File) => Promise<void>;
};

export function FaqBlocksEditor({ blocks, disabled, onChange, onUpload }: Props) {
  const update = (index: number, block: FaqBlock) => {
    onChange(blocks.map((item, idx) => (idx === index ? block : item)));
  };

  function move(index: number, delta: number) {
    const next = [...blocks];
    [next[index], next[index + delta]] = [next[index + delta], next[index]];
    onChange(next);
  }

  return (
    <div className="space-y-3">
      {blocks.length === 0 ? (
        <div
          className="rounded-lg border py-6"
          style={{
            borderColor: "var(--pisa-page-line)",
            background: "var(--pisa-page-subtle)",
          }}
        >
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="尚未添加图文块，请点击下方按钮新增文字段或上传图片" />
        </div>
      ) : (
        blocks.map((block, index) => (
          <Card
            key={index}
            size="small"
            title={`${index + 1} · ${block.type === "html" ? "文字段" : "图片"}`}
            extra={(
              <Space size={4}>
                <Tooltip title="上移">
                  <Button
                    size="small"
                    icon={<ArrowUpOutlined />}
                    aria-label="上移内容块"
                    disabled={disabled || index === 0}
                    onClick={() => move(index, -1)}
                  />
                </Tooltip>
                <Tooltip title="下移">
                  <Button
                    size="small"
                    icon={<ArrowDownOutlined />}
                    aria-label="下移内容块"
                    disabled={disabled || index === blocks.length - 1}
                    onClick={() => move(index, 1)}
                  />
                </Tooltip>
                <Tooltip title="删除该块">
                  <Button
                    size="small"
                    danger
                    icon={<DeleteOutlined />}
                    aria-label="删除内容块"
                    disabled={disabled}
                    onClick={() => onChange(blocks.filter((_, idx) => idx !== index))}
                  />
                </Tooltip>
              </Space>
            )}
          >
            {block.type === "html" ? (
              <Input.TextArea
                disabled={disabled}
                value={block.html}
                rows={4}
                maxLength={10000}
                showCount
                className="pisa-mono"
                placeholder="输入 HTML 正文"
                onChange={(e) => update(index, { ...block, html: e.target.value })}
              />
            ) : (
              <div className="flex flex-wrap items-start gap-3">
                {block.url && (
                  <Image
                    width={112}
                    src={block.url}
                    alt={block.alt}
                    className="rounded-md object-cover"
                    style={{ border: "1px solid var(--pisa-page-line)" }}
                  />
                )}
                <div className="min-w-[180px] flex-1 space-y-1">
                  <span className="block text-xs pisa-text-secondary">图片说明（可选）</span>
                  <Input
                    maxLength={200}
                    disabled={disabled}
                    value={block.alt}
                    placeholder="填写图片说明或替代文本"
                    onChange={(e) => update(index, { ...block, alt: e.target.value })}
                  />
                </div>
              </div>
            )}
          </Card>
        ))
      )}

      <div className="flex flex-wrap items-center gap-2">
        <Button
          disabled={disabled || blocks.length >= 50}
          icon={<PlusOutlined />}
          onClick={() => onChange([...blocks, { type: "html", html: "" }])}
        >
          新增文字段
        </Button>
        <Upload
          showUploadList={false}
          accept="image/jpeg,image/png,image/webp"
          disabled={disabled || blocks.length >= 50}
          beforeUpload={(file) => {
            void onUpload(file);
            return false;
          }}
        >
          <Button disabled={disabled || blocks.length >= 50} icon={<UploadOutlined />}>
            上传图片
          </Button>
        </Upload>
        <span className="text-xs pisa-text-tertiary">最多 50 块；单张图片不超过 10 MB</span>
      </div>
    </div>
  );
}
