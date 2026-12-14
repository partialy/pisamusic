
import { Fragment } from "react";
import { theme, Typography } from "antd";
import type { Platform } from "../../shared/pmAction/protocol";
import type { QaBlock } from "../../types/faq";
import { faqPreviewAction } from "../../utils/faqV2";

function Answer({ blocks, platform }: { blocks: QaBlock[]; platform: Platform }) {
  const { token } = theme.useToken();
  const palette: Record<string, string> = {
    neutral: token.colorText, primary: token.colorPrimary, info: token.colorInfo,
    success: token.colorSuccess, warning: token.colorWarning, danger: token.colorError,
  };
  return (
    <div className="break-words text-sm leading-relaxed" style={{ whiteSpace: "pre-wrap" }}>
      {blocks.map((block, index) => {
        const action = faqPreviewAction(block, platform);
        return (
          <Fragment key={index}>
            {block.type === "image" ? (
              block.content && <img className="inline-block max-h-48 max-w-full rounded object-contain align-middle"
                src={block.content} alt={block.alt} />
            ) : (
              <span title={action ?? undefined} style={{
                color: block.color?.startsWith("#") ? block.color : palette[block.color ?? (action ? "primary" : "neutral")],
                fontWeight: block.bold ? 600 : undefined, fontStyle: block.italic ? "italic" : undefined,
                textDecoration: action ? "underline" : undefined,
              }}>{block.content}</span>
            )}
            {Array.from({ length: block.end_wrap }, (_, i) => <br key={i} />)}
          </Fragment>
        );
      })}
    </div>
  );
}

export function FaqV2Preview({
  title,
  blocks,
  platform,
}: {
  title: string;
  blocks: QaBlock[];
  platform?: Platform;
}) {
  const platforms: readonly Platform[] = platform ? [platform] : (["android", "desktop"] as const);
  return (
    <aside aria-label="双端预览" className="space-y-4">
      {platforms.map((targetPlatform) => (
        <section key={targetPlatform} className="space-y-2">
          <Typography.Text type="secondary">
            {targetPlatform === "android" ? "Pisa Music手机端预览" : "Pisa Music桌面端预览"}
          </Typography.Text>
          <div className="rounded-lg border p-4" style={{
            borderColor: "var(--pisa-page-line)", maxWidth: targetPlatform === "android" ? 360 : undefined,
          }}>
            {title && <h3 className="mb-2 break-words font-semibold">{title}</h3>}
            <Answer blocks={blocks} platform={targetPlatform} />
          </div>
        </section>
      ))}
    </aside>
  );
}
