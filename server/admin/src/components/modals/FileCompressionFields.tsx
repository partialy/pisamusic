import { InputNumber, Select } from "antd";
import type { ImageCompressionOptions } from "../../utils/fileImageCompression";

type Props = {
  options: ImageCompressionOptions;
  onOptionsChange: (options: ImageCompressionOptions) => void;
  maxEdge?: number;
  edgeLimit?: number;
  edgePlaceholder?: string;
  onMaxEdgeChange: (value?: number) => void;
  disabled?: boolean;
  edgeDisabled?: boolean;
};

export default function FileCompressionFields({
  options, onOptionsChange, maxEdge, edgeLimit, edgePlaceholder, onMaxEdgeChange, disabled, edgeDisabled,
}: Props) {
  return <div className="mb-4 flex flex-wrap gap-4" role="group" aria-label="压缩配置">
    <label className="grid gap-1">
      输出格式
      <Select aria-label="输出格式" value={options.mimeType} disabled={disabled}
        options={[{ label: "WebP", value: "image/webp" }, { label: "JPEG", value: "image/jpeg" }]}
        onChange={mimeType => onOptionsChange({ ...options, mimeType })} />
    </label>
    <label className="grid gap-1">
      压缩质量
      <InputNumber aria-label="压缩质量" min={1} max={100} precision={0} value={options.quality}
        addonAfter="%" disabled={disabled}
        onChange={quality => { if (quality !== null) onOptionsChange({ ...options, quality }); }} />
    </label>
    <label className="grid gap-1">
      长边上限
      <InputNumber aria-label="长边上限" min={1} max={edgeLimit} precision={0} value={maxEdge}
        placeholder={edgePlaceholder} addonAfter="px" disabled={disabled || edgeDisabled}
        onChange={value => onMaxEdgeChange(value ?? undefined)} />
    </label>
  </div>;
}
