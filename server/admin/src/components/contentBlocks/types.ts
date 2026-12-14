export type BlockEditorMode = "announcement" | "faq";

export type UnifiedBlockKind = "text" | "image" | "highlight";

export type UnifiedBlock = {
  id: string;
  kind: UnifiedBlockKind;
  text: string;
  bold?: boolean;
  italic?: boolean;
  color?: string;
  fileId?: string;
  url?: string;
  alt?: string;
  action?: import("../../shared/pmAction/protocol").ActionBinding | null;
  actionLabel?: string;
  endWrap: number;
};

export type BlockCapabilities = {
  mode: BlockEditorMode;
  supportsHighlight: boolean;
  supportsTextAction: boolean;
  supportsEndWrap: boolean;
  minBlocks: number;
  maxBlocks: number;
  maxTextLength: number;
};

export type BlockImageUploader = {
  upload: (file: File, onProgress: (percent: number) => void) => Promise<{ fileId: string; url: string }>;
  uploading?: boolean;
  uploadProgress?: number;
};

export type InsertDirection = "above" | "below";

export function capabilitiesForMode(mode: BlockEditorMode): BlockCapabilities {
  if (mode === "announcement") {
    return {
      mode,
      supportsHighlight: true,
      supportsTextAction: false,
      supportsEndWrap: false,
      minBlocks: 1,
      maxBlocks: 100,
      maxTextLength: 10000,
    };
  }
  return {
    mode,
    supportsHighlight: false,
    supportsTextAction: true,
    supportsEndWrap: true,
    minBlocks: 1,
    maxBlocks: 60,
    maxTextLength: 5000,
  };
}
