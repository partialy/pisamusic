type ReleasePolicy = {
  latestVersion: string;
  forceUpdate: boolean;
  minSupportedVersion?: string | null;
};

const LEGACY_ANDROID_CHECK_VERSION = "3.8.0";
const MAX_VERSION_LENGTH = 100;

export class ReleaseUpdatePolicyError extends Error {}

function normalizeVersion(raw: unknown): string | undefined {
  if (typeof raw !== "string" || raw.length > MAX_VERSION_LENGTH) return;
  const match = /^[vV]?(\d+(?:\.\d+)+)(?:[-+][0-9A-Za-z.-]+(?:\+[0-9A-Za-z.-]+)?)?$/.exec(raw.trim());
  if (!match) return;
  const parts = match[1].split(".").map((part) => part.replace(/^0+(?=\d)/, ""));
  while (parts.length < 3) parts.push("0");
  while (parts.length > 3 && parts.at(-1) === "0") parts.pop();
  const version = parts.join(".");
  return version.length <= MAX_VERSION_LENGTH ? version : undefined;
}

function compareVersions(left: string, right: string): number {
  const leftParts = left.split(".");
  const rightParts = right.split(".");
  for (let index = 0; index < Math.max(leftParts.length, rightParts.length); index++) {
    const a = leftParts[index] ?? "0";
    const b = rightParts[index] ?? "0";
    if (a.length !== b.length) return a.length - b.length;
    if (a !== b) return a < b ? -1 : 1;
  }
  return 0;
}

export function minimumSupportedVersion(release: ReleasePolicy): string | null {
  if (release.minSupportedVersion === null) return null;
  return normalizeVersion(release.minSupportedVersion) ??
    (release.forceUpdate ? normalizeVersion(release.latestVersion) ?? null : null);
}

/** 省略字段继承已有门槛，兼容旧后台用 forceUpdate 强制升级到发布版本。 */
export function resolveReleaseUpdatePolicy<T extends ReleasePolicy>(draft: T, previous: ReleasePolicy): T {
  const latest = normalizeVersion(draft.latestVersion);
  let minimum: string | null;
  if (draft.minSupportedVersion === undefined) {
    if (draft.forceUpdate) {
      if (!latest) throw new ReleaseUpdatePolicyError("发布版本号格式不正确");
      minimum = latest;
    } else minimum = minimumSupportedVersion(previous);
  } else if (draft.minSupportedVersion === null) {
    minimum = null;
  } else {
    minimum = normalizeVersion(draft.minSupportedVersion) ?? null;
    if (!minimum) throw new ReleaseUpdatePolicyError("最低可用版本格式不正确");
  }
  if (minimum && (!latest || compareVersions(minimum, latest) > 0)) {
    throw new ReleaseUpdatePolicyError("最低可用版本不能高于发布版本");
  }
  return {
    ...draft,
    minSupportedVersion: minimum,
    forceUpdate: minimum !== null && minimum === latest,
  };
}

export function releaseUpdateForClient<T extends ReleasePolicy>(release: T, currentVersion: unknown): T {
  return updateForVersion(release, normalizeVersion(currentVersion));
}

export function androidUpdateForClient<T extends ReleasePolicy>(
  release: T,
  currentVersion: unknown,
  legacyCheck = false,
): T {
  const clientVersion = normalizeVersion(currentVersion) ?? (legacyCheck ? LEGACY_ANDROID_CHECK_VERSION : undefined);
  return updateForVersion(release, clientVersion);
}

function updateForVersion<T extends ReleasePolicy>(release: T, clientVersion: string | undefined): T {
  const minimum = minimumSupportedVersion(release);
  return {
    ...release,
    minSupportedVersion: minimum,
    forceUpdate: minimum && clientVersion ? compareVersions(clientVersion, minimum) < 0 : release.forceUpdate,
  };
}
