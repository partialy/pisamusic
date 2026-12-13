import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import type { ConceptVipAccount } from "../account/store";
import {
  buildCheckinRequest,
  CHECKIN_CONFIG,
  md5Hex,
  rsaEncryptNoPadding,
  signAndroid,
  signRegister,
  type CheckinCred,
  type ConceptVipCheckinGateway,
  type JsonRecord,
} from "../api/checkinApi";
import { deviceFromGuid } from "../api/directClient";
import { LITE_ANDROID_SALT, rsaEncryptNoPadding as liteRsaEncryptNoPadding } from "../api/liteCrypto";
import type { ClaimAttempt, ClaimJournal } from "./coordinator";
import { createFileHistoryStore, type ConceptVipDailyRecord, type ConceptVipHistoryRepository } from "./historyStore";
import { FileLogArchive, makeLogEvent, type ConceptVipLogEvent } from "./logStore";
import { ConceptVipCheckinRunner, type RunnerAccountAccess } from "./runner";

const NOW = Date.parse("2026-12-12T10:00:00+08:00");

function makeAccounts(initial: ConceptVipAccount): RunnerAccountAccess & { getCurrent(): ConceptVipAccount } {
  let current = initial;
  let seq = 1;
  return {
    getCurrent: () => current,
    read: () => [current],
    commit(account, expectedRevision) {
      if (current.credentialRevision !== expectedRevision) return undefined;
      current = { ...account, credentialRevision: `rev-${seq++}` };
      return current;
    },
  };
}

function makeMemoryHistory(): ConceptVipHistoryRepository {
  const map = new Map<string, ConceptVipDailyRecord>();
  const key = (u: string, d: string) => `${u}:${d}`;
  return {
    findDay: (u, d) => map.get(key(u, d)),
    queryMonth: (u, m) =>
      [...map.values()].filter((r) => r.userid === u && r.day.startsWith(`${m}-`)).sort((a, b) => a.day.localeCompare(b.day)),
    upsert(r) {
      map.set(key(r.userid, r.day), r);
    },
    insertIfMissing(r) {
      const k = key(r.userid, r.day);
      if (map.has(k)) return false;
      map.set(k, r);
      return true;
    },
    deleteFuture(today) {
      for (const [k, v] of map) if (v.day > today) map.delete(k);
    },
    deleteByUser(u) {
      for (const [k, v] of map) if (v.userid === u) map.delete(k);
    },
    firstDay: (u) =>
      [...map.values()]
        .filter((r) => r.userid === u)
        .map((r) => r.day)
        .sort()[0],
  };
}

function makeMemoryJournal(): ClaimJournal {
  const map = new Map<string, ClaimAttempt>();
  return {
    read: (u, d) => map.get(`${u}:${d}`),
    reserve(a) {
      const k = `${a.userid}:${a.day}`;
      if (map.has(k)) return false;
      map.set(k, a);
      return true;
    },
    confirm(u, d) {
      const k = `${u}:${d}`;
      const existing = map.get(k);
      if (!existing) throw new Error("missing");
      map.set(k, { ...existing, state: "confirmed" });
    },
  };
}

function makeScriptedGateway() {
  const calls: string[] = [];
  let adCount = 0;
  const state = {
    registerRes: { status: 1, data: { dfid: "dfid12345678" } } as JsonRecord,
    myInfoRes: { status: 1, data: { nickname: "测试昵称" } } as JsonRecord,
    listenRes: { status: 1, error_code: 0 } as JsonRecord,
    adHandler: (_attempt: number): JsonRecord => ({ status: 1, error_code: 0 }),
    vipResponses: [{ status: 1, data: { busi_vip: [] } }] as JsonRecord[],
    receiveRes: { status: 1, error_code: 0 } as JsonRecord,
    upgradeRes: { status: 1, error_code: 0 } as JsonRecord,
    monthRecordRes: { status: 1, data: [] } as JsonRecord,
  };
  const api: ConceptVipCheckinGateway = {
    async registerDev() {
      calls.push("registerDev");
      return state.registerRes;
    },
    async getMyInfo(cred: CheckinCred) {
      calls.push(`getMyInfo:${cred.dfid ?? ""}:${cred.mid ?? ""}`);
      return state.myInfoRes;
    },
    async reportListenSong() {
      calls.push("listen");
      return state.listenRes;
    },
    async adPlayReport() {
      adCount++;
      calls.push(`ad#${adCount}`);
      return state.adHandler(adCount);
    },
    async getUnionVip() {
      calls.push("vip");
      return state.vipResponses.length > 1 ? state.vipResponses.shift()! : state.vipResponses[0];
    },
    async receiveVipListenSong() {
      calls.push("receive");
      return state.receiveRes;
    },
    async upgradeVipReward() {
      calls.push("upgrade");
      return state.upgradeRes;
    },
    async getMonthVipRecord(_cred, month) {
      calls.push(`month:${month ?? "current"}`);
      return state.monthRecordRes;
    },
  };
  return { api, calls, state };
}

describe("concept VIP direct checkin protocol & runner (KL 3116/11440)", () => {
  it("builds KL 3116/11440 signed request with passthrough mid and gateway headers", () => {
    const req = buildCheckinRequest(
      {
        method: "POST",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/youth/v1/recharge/receive_vip_listen_song",
        extraParams: { source_id: CHECKIN_CONFIG.RECEIVE_VIP_SOURCE_ID, receive_day: "2026-12-12" },
        bodyMediaType: "application/x-www-form-urlencoded",
        cred: { userid: "12345", token: "tok_abc", dfid: "dfid_test_01", mid: "98765432109876543210" },
      },
      NOW,
    );

    expect(req.url.protocol).toBe("https:");
    expect(req.url.hostname).toBe("gateway.kugou.com");
    expect(req.url.searchParams.get("appid")).toBe("3116");
    expect(req.url.searchParams.get("clientver")).toBe("11440");
    expect(req.url.searchParams.get("source_id")).toBe("90139");
    expect(req.url.searchParams.get("receive_day")).toBe("2026-12-12");
    expect(req.url.searchParams.get("mid")).toBe("98765432109876543210");
    expect(req.url.searchParams.get("uuid")).toBe("-");
    expect(req.headers["kg-rc"]).toBe("1");
    expect(req.headers["kg-thash"]).toBe("5d816a0");
    expect(req.headers["kg-rec"]).toBe("1");
    expect(req.headers["kg-rf"]).toBe("B9EDA08A64250DEFFBCADDEE00F8F25F");

    const paramsWithoutSig: Record<string, string> = {};
    req.url.searchParams.forEach((v, k) => {
      if (k !== "signature") paramsWithoutSig[k] = v;
    });
    const canonical = Object.keys(paramsWithoutSig).sort().map((k) => `${k}=${paramsWithoutSig[k]}`).join("");
    expect(req.url.searchParams.get("signature")).toBe(md5Hex(`${LITE_ANDROID_SALT}${canonical}${LITE_ANDROID_SALT}`));
    expect(signAndroid(paramsWithoutSig)).toBe(req.url.searchParams.get("signature"));

    const fallbackReq = buildCheckinRequest(
      {
        method: "GET",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/youth/v1/activity/get_month_vip_record",
        extraParams: { latest_limit: "100" },
        cred: { userid: "12345", token: "tok_abc", dfid: "dfid_test_01" },
      },
      NOW,
    );
    expect(fallbackReq.url.searchParams.get("mid")).toBe(deviceFromGuid("dfid_test_01").mid);
    expect(fallbackReq.url.searchParams.get("uuid")).toBe("-");
    expect(fallbackReq.url.searchParams.get("latest_limit")).toBe("100");

    const rsaPlain = JSON.stringify({ token: "tok_abc", clienttime: 1797040800 });
    const rsaHex = rsaEncryptNoPadding(rsaPlain);
    expect(rsaHex).toMatch(/^[a-f0-9]{256}$/);
    expect(rsaHex).toBe(liteRsaEncryptNoPadding(rsaPlain));
    expect(signRegister({ b: "2", a: "1" })).toBe(md5Hex("1014121014"));
  });

  it("executes full happy path with 7 random ad delays and confirms journal", async () => {
    const accounts = makeAccounts({
      userid: "12345",
      token: "tok_1",
      mid: "mid-from-account",
      extraCookieFields: { KUGOU_API_MID: "mid-from-extra" },
      nickname: "",
      autoCheckinEnabled: false,
      credentialRevision: "rev-0",
    });
    const history = makeMemoryHistory();
    const journal = makeMemoryJournal();
    const { api, calls, state } = makeScriptedGateway();
    state.vipResponses = [
      { status: 1, data: { busi_vip: [] } },
      { status: 1, data: { busi_vip: [{ product_type: "svip", is_vip: 1, vip_end_time: "2026-12-15 10:00:00" }] } },
    ];
    const sleeps: number[] = [];
    const logs: ConceptVipLogEvent[] = [];
    const delays = [26, 28, 30, 32, 25, 34, 29];

    const runner = new ConceptVipCheckinRunner({
      api,
      accounts,
      history,
      claimJournal: journal,
      clock: () => NOW,
      sleeper: async (ms) => {
        sleeps.push(ms);
      },
      randomDelaySec: () => delays.shift()!,
    });

    const outcome = await runner.runAccount("12345", (e) => logs.push(e));
    expect(outcome.success).toBe(true);
    expect(outcome.nickname).toBe("测试昵称");
    expect(accounts.getCurrent().dfid).toBe("dfid12345678");
    expect(accounts.getCurrent().nickname).toBe("测试昵称");
    expect(outcome.listenStatus).toBe("成功");
    expect(outcome.adClaimCount).toBe(8);
    expect(outcome.adClaimTotal).toBe(8);
    expect(outcome.dayVipStatus).toBe("成功");
    expect(outcome.upgradeStatus).toBe("成功");
    expect(outcome.vipRemainDays).toBe(3);
    expect(sleeps).toEqual([26000, 28000, 30000, 32000, 25000, 34000, 29000]);
    expect(calls).toEqual([
      "registerDev",
      "getMyInfo:dfid12345678:mid-from-extra",
      "listen",
      "ad#1",
      "ad#2",
      "ad#3",
      "ad#4",
      "ad#5",
      "ad#6",
      "ad#7",
      "ad#8",
      "vip",
      "receive",
      "upgrade",
      "vip",
    ]);
    expect(history.findDay("12345", "2026-12-12")?.success).toBe(true);
    expect(journal.read("12345", "2026-12-12")?.state).toBe("confirmed");
    expect(logs.length).toBeGreaterThan(5);
  });

  it("aborts immediately when getMyInfo indicates invalid token", async () => {
    const accounts = makeAccounts({
      userid: "12345",
      token: "expired",
      dfid: "dfid12345678",
      nickname: "old",
      autoCheckinEnabled: false,
      credentialRevision: "rev-0",
    });
    const history = makeMemoryHistory();
    const { api, calls, state } = makeScriptedGateway();
    state.myInfoRes = { status: 0, error_code: 20018 };

    const runner = new ConceptVipCheckinRunner({ api, accounts, history, clock: () => NOW, sleeper: async () => {} });
    const outcome = await runner.runAccount("12345", () => {});
    expect(outcome.success).toBe(false);
    expect(outcome.listenStatus).toBe("账号无效");
    expect(calls).toEqual(["getMyInfo:dfid12345678:"]);
  });

  it("treats getMyInfo status=1 with empty nickname as valid", async () => {
    const accounts = makeAccounts({
      userid: "12345",
      token: "tok_1",
      dfid: "dfid12345678",
      mid: "mid-123",
      nickname: "原昵称",
      autoCheckinEnabled: false,
      credentialRevision: "rev-0",
    });
    const history = makeMemoryHistory();
    const { api, calls, state } = makeScriptedGateway();
    state.myInfoRes = { status: 1, error_code: 0, data: {} };
    state.listenRes = { status: 0, error_code: 130012 };
    state.adHandler = () => ({ status: 0, error_code: 30002 });
    state.vipResponses = [
      { status: 1, data: { busi_vip: [{ product_type: "svip", is_vip: 1, vip_end_time: "2026-12-20 10:00:00" }] } },
    ];

    const runner = new ConceptVipCheckinRunner({ api, accounts, history, clock: () => NOW, sleeper: async () => {} });
    const outcome = await runner.runAccount("12345", () => {});
    expect(outcome.success).toBe(true);
    expect(accounts.getCurrent().nickname).toBe("原昵称");
    expect(calls[0]).toBe("getMyInfo:dfid12345678:mid-123");
  });

  it("treats 130012 / 30002 / active svip / active tvip + 297000 as idempotent success", async () => {
    const accounts = makeAccounts({
      userid: "12345",
      token: "tok_1",
      dfid: "dfid12345678",
      nickname: "u1",
      autoCheckinEnabled: false,
      credentialRevision: "rev-0",
    });
    const history = makeMemoryHistory();
    const { api, calls, state } = makeScriptedGateway();
    state.listenRes = { status: 0, error_code: 130012 };
    state.adHandler = () => ({ status: 0, error_code: 30002 });
    state.vipResponses = [
      { status: 1, data: { busi_vip: [{ product_type: "tvip", is_vip: 1, vip_end_time: "2026-12-13 10:00:00" }] } },
      { status: 1, data: { busi_vip: [{ product_type: "svip", is_vip: 1, vip_end_time: "2026-12-13 10:00:00" }] } },
    ];
    state.upgradeRes = { status: 0, error_code: 297000, msg: "无需升级" };

    const runner = new ConceptVipCheckinRunner({ api, accounts, history, clock: () => NOW, sleeper: async () => {} });
    const outcome = await runner.runAccount("12345", () => {});
    expect(outcome.success).toBe(true);
    expect(outcome.listenStatus).toBe("今日已领取");
    expect(outcome.dayVipStatus).toBe("畅听VIP有效");
    expect(outcome.upgradeStatus).toBe("无需升级");
    expect(calls).not.toContain("receive");
    expect(calls).toContain("upgrade");
  });

  it("syncs server month records safely and persists FileHistoryStore / FileLogArchive", async () => {
    const dir = mkdtempSync(join(tmpdir(), "concept-vip-yixi-"));
    try {
      const history = createFileHistoryStore(dir);
      history.upsert({ userid: "12345", day: "2026-12-01", success: true, summary: "本地已签", updatedAt: NOW - 86_400_000 });
      history.upsert({ userid: "12345", day: "2026-12-20", success: true, summary: "脏数据", updatedAt: NOW });

      const accounts = makeAccounts({
        userid: "12345",
        token: "tok_1",
        dfid: "dfid12345678",
        nickname: "u1",
        autoCheckinEnabled: false,
        credentialRevision: "rev-0",
      });
      const { api, state } = makeScriptedGateway();
      state.monthRecordRes = {
        status: 1,
        data: {
          list: [
            { day: "2026-12-01", is_receive: 1 },
            { day: "2026-12-05", receive_time: "2026-12-05 09:00:00" },
            { day: "2026-12-06", is_receive: 0 },
            { day: "2026-12-13", is_receive: 1 },
            { vip_end_time: "2026-12-10 12:00:00" },
          ],
        },
      };

      const runner = new ConceptVipCheckinRunner({ api, accounts, history, clock: () => NOW });
      const added = await runner.syncServerRecords("12345");
      expect(added).toBe(1);
      expect(history.findDay("12345", "2026-12-01")?.summary).toBe("本地已签");
      expect(history.findDay("12345", "2026-12-05")?.success).toBe(true);
      expect(history.findDay("12345", "2026-12-06")).toBeUndefined();
      expect(history.findDay("12345", "2026-12-13")).toBeUndefined();
      expect(history.findDay("12345", "2026-12-20")).toBeUndefined();

      const archive = new FileLogArchive(join(dir, "logs"));
      archive.append(makeLogEvent("SUCCESS", "测试日志", NOW), NOW);
      const loaded = archive.loadDay("2026-12-12");
      expect(loaded).toHaveLength(1);
      expect(loaded[0].level).toBe("SUCCESS");
      expect(loaded[0].message).toBe("测试日志");
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
