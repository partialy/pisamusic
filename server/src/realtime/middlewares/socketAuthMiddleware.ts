import type { ExtendedError, Socket } from "socket.io";
import { readUserAccountRestriction, toPublicUser } from "../../db/userStore";
import { verifyAccountSession } from "../../middleware/requireUserJwt";
import { isAccountBanned } from "../../services/userAccountPolicy";
import { accountSocketRoom } from "../listenTogether/listenTogetherPublisher";
import { userFromPublicUser } from "../listenTogether/listenTogetherTypes";

function normalizeToken(value: unknown): string {
  const token = typeof value === "string" ? value.trim() : "";
  if (!token) return "";
  return token.startsWith("Bearer ") ? token.slice("Bearer ".length).trim() : token;
}

export async function socketAuthMiddleware(socket: Socket, next: (err?: ExtendedError) => void): Promise<void> {
  const token = normalizeToken(socket.handshake.auth?.token);
  const session = await verifyAccountSession(token);
  if (!session) {
    next(new Error("UNAUTHORIZED"));
    return;
  }
  if (session.ban) {
    const error: ExtendedError = new Error("ACCOUNT_BANNED");
    error.data = { banExpiresAt: session.ban.banExpiresAt };
    next(error);
    return;
  }
  socket.data.user = userFromPublicUser(toPublicUser(session.user));
  socket.use(async (_packet, nextPacket) => {
    try {
      const user = await readUserAccountRestriction(session.user.id);
      if (user && !isAccountBanned(user)) return nextPacket();
    } catch {
      return nextPacket(new Error("SERVICE_UNAVAILABLE"));
    }
    socket.disconnect(true);
  });
  try {
    await socket.join(accountSocketRoom(session.user.id));
    const current = await readUserAccountRestriction(session.user.id);
    if (!current) return next(new Error("UNAUTHORIZED"));
    if (isAccountBanned(current)) {
      const error: ExtendedError = new Error("ACCOUNT_BANNED");
      error.data = { banExpiresAt: current.banExpiresAt };
      return next(error);
    }
    next();
  } catch {
    next(new Error("SERVICE_UNAVAILABLE"));
  }
}
