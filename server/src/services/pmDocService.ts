import {
  extractPmDocFileIds,
  extractPmDocPlainText,
  extractPmDocSummary,
  interpolatePmDocText,
  isPmDocCardTone,
  isPmDocTone,
  isSafeHttpsUrl,
  parsePmDoc,
  PM_DOC_SCHEMA_VERSION,
  PmDocValidationError,
  renderPmDocTemplate,
  stripPmDocImageUrls,
  type ParsePmDocOptions,
  type PmDoc,
  type PmDocActionBarBlock,
  type PmDocBlock,
  type PmDocCalloutBlock,
  type PmDocCardTone,
  type PmDocErrorCode,
  type PmDocImageBlock,
  type PmDocInline,
  type PmDocKvCardBlock,
  type PmDocLinkTarget,
  type PmDocPreset,
  type PmDocTone,
} from "../shared/pmDoc/protocol";

export {
  extractPmDocFileIds,
  extractPmDocPlainText,
  extractPmDocSummary,
  interpolatePmDocText,
  isPmDocCardTone,
  isPmDocTone,
  isSafeHttpsUrl,
  parsePmDoc,
  PM_DOC_SCHEMA_VERSION,
  PmDocValidationError,
  renderPmDocTemplate,
  stripPmDocImageUrls,
};

export type {
  ParsePmDocOptions,
  PmDoc,
  PmDocActionBarBlock,
  PmDocBlock,
  PmDocCalloutBlock,
  PmDocCardTone,
  PmDocErrorCode,
  PmDocImageBlock,
  PmDocInline,
  PmDocKvCardBlock,
  PmDocLinkTarget,
  PmDocPreset,
  PmDocTone,
};

export function validatePmDocForPreset(raw: unknown, preset: PmDocPreset): PmDoc {
  return parsePmDoc(raw, { preset });
}

export function serializeStoredPmDoc(doc: PmDoc): string {
  return JSON.stringify(stripPmDocImageUrls(doc));
}

export function parseStoredPmDoc(rawJson: string | null | undefined, preset?: PmDocPreset): PmDoc | null {
  if (!rawJson || !rawJson.trim()) return null;
  try {
    const parsed = JSON.parse(rawJson) as unknown;
    return parsePmDoc(parsed, { preset, allowUnknownBlocks: true });
  } catch {
    return null;
  }
}

export async function hydratePmDocImages(
  doc: PmDoc,
  resolveUrl: (fileId: string) => Promise<string | undefined>,
): Promise<PmDoc> {
  const fileIds = extractPmDocFileIds(doc);
  if (fileIds.length === 0) return doc;

  const urlMap = new Map<string, string>();
  for (const fileId of fileIds) {
    const url = await resolveUrl(fileId);
    if (url && isSafeHttpsUrl(url)) {
      urlMap.set(fileId, url);
    }
  }

  return {
    schemaVersion: doc.schemaVersion,
    blocks: doc.blocks.map((block): PmDocBlock => {
      if (block.type !== "image") return block;
      const hydratedUrl = urlMap.get(block.fileId);
      const { url: _prev, ...rest } = block;
      return hydratedUrl ? { ...rest, url: hydratedUrl } : rest;
    }),
  };
}
