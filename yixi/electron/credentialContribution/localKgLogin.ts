import { ConceptVipQrLogin } from "../conceptVip/auth/qrLogin";
import { ConceptVipSmsLogin } from "../conceptVip/auth/smsLogin";
import { ConceptVipDirectClient } from "../conceptVip/api/directClient";
import type { ConceptVipAccount } from "../conceptVip/account/store";
import { buildCookie } from "../conceptVip/account/cookie";
import { registerKgAccountBinding } from "../conceptVip/auth/deviceRegistration";
import { KG_PROFILE, KL_PROFILE } from "../music/native/protocol";
import type { KgAccountSource } from "../music/native/accountDeviceStore";

/** Separate, memory-only authorization flow. Never reads another scope's token. */
export function createLocalKgLogin(source: KgAccountSource, client = new ConceptVipDirectClient(fetch, Date.now, source === "kg" ? KG_PROFILE : KL_PROFILE)) {
  let authorized: ConceptVipAccount | undefined;
  let cancelled = false;
  const access = {
    read: (): ConceptVipAccount[] => [],
    commit(a: ConceptVipAccount) {
      if (cancelled) return undefined;
      authorized = a;
      return a;
    },
    save(a: ConceptVipAccount) { return !!access.commit(a); },
  };
  const qr = new ConceptVipQrLogin(access, client);
  const sms = new ConceptVipSmsLogin(access, client);
  return {
    qr, sms,
    async bind(guard: () => void, signal?: AbortSignal) {
      guard();
      const a = authorized;
      if (!a || cancelled) throw Error("授权会话已失效");
      const guid = a.extraCookieFields?.KUGOU_API_GUID, mid = a.extraCookieFields?.KUGOU_API_MID ?? a.mid;
      if (!guid || !mid) throw Error("设备身份缺失");
      const binding = await registerKgAccountBinding(source, a.userid, a.token, {guid, mid, dfid:a.dfid}, fetch, signal);
      guard();
      if (authorized !== a || cancelled || !binding.dfid) throw Error("授权会话已失效");
      const cookie = buildCookie({...a,dfid:binding.dfid,mid:binding.mid,uuid:binding.guid,
        extraCookieFields:{...a.extraCookieFields,KUGOU_API_GUID:binding.guid,KUGOU_API_MID:binding.mid}},source);
      return { userid:a.userid, nickname:a.nickname, cookie };
    },
    cancel() {
      cancelled = true;
      qr.cancel(); sms.cancel(); authorized = undefined;
    },
  };
}
