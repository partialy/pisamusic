function normalizeFeedUrl(value: string): string | null {
  let url: URL;
  try {
    url = new URL(value.trim());
  } catch {
    return null;
  }
  if (url.protocol !== "https:") return null;
  if (url.username || url.password || url.search || url.hash) return null;
  return url.toString().replace(/\/+$/, "");
}

function deriveManagedBackupFeedUrl(feedUrl: string): string | null {
  const normalized = normalizeFeedUrl(feedUrl);
  if (!normalized) return null;
  const parsed = new URL(normalized);
  const match = parsed.pathname.match(/^\/api\/config\/desktop-updates\/(win32\/x64)$/);
  if (!match?.[1]) return null;
  return `${parsed.origin}/api/config/desktop-updates/backup/${match[1]}`;
}

export function resolveUpdaterFeedCandidates(
  bootstrapFeedBaseUrl: string,
  discoveryFeedBaseUrls: string[],
) {
  const values = [bootstrapFeedBaseUrl, ...discoveryFeedBaseUrls]
    .map((value) => normalizeFeedUrl(value))
    .filter((value): value is string => Boolean(value));
  return [...new Set(values)];
}

export function resolveBackupUpdaterFeedCandidates(
  backupFeedBaseUrl: string | undefined,
  primaryFeedCandidates: string[],
) {
  const explicit = backupFeedBaseUrl ? normalizeFeedUrl(backupFeedBaseUrl) : null;
  const derived = primaryFeedCandidates
    .map((feed) => deriveManagedBackupFeedUrl(feed))
    .filter((value): value is string => Boolean(value));
  const values = [explicit, ...derived].filter((value): value is string => Boolean(value));
  return [...new Set(values)];
}
