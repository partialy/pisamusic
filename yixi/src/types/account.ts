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
  email?: string;
  code?: string;
  avatarKey?: string;
  gender?: AccountGender | null;
  birthday?: string | null;
  bio?: string | null;
};

export type AccountUser = {
  id: string;
  username: string;
  email: string;
  avatar: string;
  avatarKey: string;
  avatarUrl: string;
  createdAt: number;
  vip: boolean;
  vipExpiresAt: number | null;
  vipLevel?: number;
  gender?: AccountGender | null;
  birthday?: string | null;
  bio?: string | null;
};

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
