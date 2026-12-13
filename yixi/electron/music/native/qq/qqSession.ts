import { randomHex } from "./qqCrypto";

const TTL_SEC = 86_400;

export type QqDeviceIdentity = { guid: string; guid2: string; androidId: string };
export type QqQimei = { q16: string; q36: string; savedAtSec: number };
export type QqAndroidSession = { uid: string; sid: string; savedAtSec: number };

let identity: QqDeviceIdentity | null = null;
let qimeiCache: QqQimei | null = null;
let sessionCache: QqAndroidSession | null = null;

export function getOrCreateQqIdentity(): QqDeviceIdentity {
  if (!identity) {
    identity = { guid: randomHex(16), guid2: randomHex(16), androidId: randomHex(8) };
  }
  return identity;
}

export function getValidQqQimei(nowSec = Math.floor(Date.now() / 1000)): QqQimei | null {
  if (!qimeiCache || !qimeiCache.q36 || nowSec - qimeiCache.savedAtSec >= TTL_SEC) return null;
  return qimeiCache;
}

export function saveQqQimei(q16: string, q36: string, savedAtSec = Math.floor(Date.now() / 1000)): QqQimei {
  qimeiCache = { q16, q36, savedAtSec };
  return qimeiCache;
}

export function getValidQqSession(nowSec = Math.floor(Date.now() / 1000)): QqAndroidSession | null {
  if (!sessionCache || !sessionCache.uid || !sessionCache.sid || nowSec - sessionCache.savedAtSec >= TTL_SEC) return null;
  return sessionCache;
}

export function saveQqSession(uid: string, sid: string, savedAtSec = Math.floor(Date.now() / 1000)): QqAndroidSession {
  sessionCache = { uid, sid, savedAtSec };
  return sessionCache;
}
