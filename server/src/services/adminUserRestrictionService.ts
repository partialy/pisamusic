import { readAdminUserDetail } from "../db/adminUserStore";
import { readUserById, writeUserAccountRestriction } from "../db/userStore";
import { disconnectAccountSockets } from "../realtime/listenTogether/listenTogetherPublisher";
import { disconnectImUserSockets } from "../realtime/im/imPublisher";
import { sendTemplatedNotification } from "./notificationService";
import type { AccountRestriction } from "./userAccountPolicy";

function formatUtc8(ts: number): string {
  return new Date(ts + 8 * 3600_000).toISOString().slice(0, 16).replace("T", " ");
}

export async function updateAdminUserRestriction(id: string, restriction: AccountRestriction) {
  const before = await readUserById(id);
  await writeUserAccountRestriction(id, restriction);
  if (restriction.accountStatus === "banned") {
    disconnectAccountSockets(id);
    disconnectImUserSockets(id);
  } else if (before?.accountStatus === "banned" && restriction.accountStatus === "active") {
    const now = Date.now();
    await sendTemplatedNotification({
      userId: id,
      templateCode: "account_unbanned",
      dedupeKey: `account-unban:${id}:${now}`,
      variables: {
        operatedAt: formatUtc8(now),
      },
    }).catch(() => undefined);
  }
  return readAdminUserDetail(id);
}
