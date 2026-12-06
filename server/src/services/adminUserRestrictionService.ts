import { readAdminUserDetail } from "../db/adminUserStore";
import { writeUserAccountRestriction } from "../db/userStore";
import { disconnectAccountSockets } from "../realtime/listenTogether/listenTogetherPublisher";
import type { AccountRestriction } from "./userAccountPolicy";

export async function updateAdminUserRestriction(id: string, restriction: AccountRestriction) {
  await writeUserAccountRestriction(id, restriction);
  if (restriction.accountStatus === "banned") disconnectAccountSockets(id);
  return readAdminUserDetail(id);
}
