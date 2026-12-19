export const accountGenderOptions = [
  { value: "male", label: "男" },
  { value: "female", label: "女" },
  { value: "non_binary", label: "非二元" },
  { value: "other", label: "其他" },
  { value: "prefer_not_to_say", label: "不愿透露" },
] as const;

export type AccountGender = (typeof accountGenderOptions)[number]["value"];

export type AccountProfileUpdatePayload = {
  username?: string;
  nickname?: string;
  email?: string;
  phone?: string;
  code?: string;
  avatarKey?: string;
  gender?: AccountGender | null;
  birthday?: string | null;
  bio?: string | null;
};

export type AccountPasswordResetPayload = ({ email: string; phone?: never } | { phone: string; email?: never }) & {
  code: string;
  newPassword: string;
};

export type ContributorGrowth = {
  level: number;
  levelName: string;
  maxLevel: number;
  currentLevelGrowth: number;
  nextLevelGrowth: number | null;
  nextLevel: number | null;
  remainingGrowth: number;
  progress: number;
  isMaxLevel: boolean;
  growthValue: number;
  totalRequestCount: number;
  totalDownloadsEarned: number;
  lastSettledAt: number | null;
  recheckHour?: number;
};

export type AccountUser = {
  id: string;
  username: string;
  nickname?: string;
  email: string;
  phone?: string | null;
  avatar: string;
  avatarKey: string;
  avatarUrl: string;
  createdAt: number;
  lastLoginAt?: number | null;
  vip: boolean;
  vipExpiresAt: number | null;
  vipLevel?: number;
  isContributor?: boolean;
  contributorGrowth?: ContributorGrowth | null;
  gender?: AccountGender | null;
  birthday?: string | null;
  bio?: string | null;
  usernameChangesRemainingToday?: number;
};

const LOGIN_USERNAME_RE = /^[A-Za-z0-9_\-\u4e00-\u9fa5]{2,32}$/;

export function getAccountDisplayName(user: Pick<AccountUser, "username" | "nickname"> | null | undefined): string {
  if (!user) return "";
  return user.nickname?.trim() || user.username?.trim() || "";
}

export function formatFireflyBadgeLabel(
  user: Pick<AccountUser, "isContributor" | "contributorGrowth"> | null | undefined,
): string {
  if (!user?.isContributor) return "";
  const level = user.contributorGrowth?.level;
  if (typeof level === "number" && Number.isFinite(level)) {
    const name = user.contributorGrowth?.levelName?.trim() || "萤火";
    return `${name} Lv.${Math.max(1, Math.floor(level))}`;
  }
  return "萤火";
}

export function validateLoginUsername(raw: string): string | null {
  const value = raw.trim();
  if (!value) return "登录名不能为空";
  if (value.includes("@")) return "登录名不能包含 @ 符号";
  if (/^\d{11}$/.test(value)) return "登录名不能为纯 11 位数字";
  if (!LOGIN_USERNAME_RE.test(value)) return "登录名需为 2-32 位中文、字母、数字、下划线或短横线";
  return null;
}

export type AccountAuthResult = {
  token: string;
  expiresAt: number;
  user: AccountUser;
};

export type AccountSession = AccountAuthResult & {
  loggedIn: boolean;
};

export type PublicAccountSession = Omit<AccountSession, "token"> & { identityRevision: number };

export type AccountSessionLike =
  | { loggedIn: boolean; user: AccountUser }
  | { isLogin: boolean; userInfo: AccountUser };

export function isSystemVipActive(
  session: AccountSessionLike | null | undefined,
  now = Date.now(),
): boolean {
  if (!session) return false;
  const loggedIn = "loggedIn" in session ? session.loggedIn : session.isLogin;
  const user = "user" in session ? session.user : session.userInfo;
  if (!loggedIn || !user) return false;
  return (
    user.vip === true &&
    typeof user.vipExpiresAt === "number" &&
    Number.isFinite(user.vipExpiresAt) &&
    user.vipExpiresAt > now
  );
}
export type LoginNoticeSegment = {
  text: string;
  bold: boolean;
  color?: string;
};

export type LoginPageNotice = {
  title?: string;
  segments: LoginNoticeSegment[];
};
