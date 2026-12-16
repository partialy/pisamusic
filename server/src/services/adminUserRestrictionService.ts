import { readAdminUserDetail } from "../db/adminUserStore";
import { writeUserAccountRestriction } from "../db/userStore";
import { disconnectAccountSockets } from "../realtime/listenTogether/listenTogetherPublisher";
import { disconnectImUserSockets } from "../realtime/im/imPublisher";
import type { AccountRestriction } from "./userAccountPolicy";

export async function updateAdminUserRestriction(id: string, restriction: AccountRestriction) {
  await writeUserAccountRestriction(id, restriction);
  if (restriction.accountStatus === "banned") {
    disconnectAccountSockets(id);
    disconnectImUserSockets(id);
  }
  return readAdminUserDetail(id);
}
