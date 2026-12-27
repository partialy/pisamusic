import assert from "node:assert/strict";
import { test } from "node:test";
import { buildKgVipDetails, buildQqVipDetails, buildWyVipDetails } from "./vipDetails";

const now = 1798274388701; // 2026-12-26 16:39:48 北京时间
const bj = (value: string) => Date.parse(value.replace(" ", "T") + "+08:00");

test("网易云 vip/info/v2 逐项列出会员产品与等级，按服务端当前时间判定过期", () => {
  const data = {
    relationType: 0, relationOtherUserId: 0, redVipLevel: 4, now, redVipAnnualCount: -1,
    musicPackage: { vipCode: 220, expireTime: 1797523199000, vipLevel: 4, isSign: false },
    associator: { vipCode: 100, expireTime: 1797523199000, vipLevel: 4, isSign: false },
    oldCacheProtocol: false, relationOtherUserRedVipExpireTime: 0, userId: 103065938,
    voiceBookVip: { vipCode: 500, expireTime: 1703606399000, vipLevel: 0, isSign: false },
  };
  const details = buildWyVipDetails(data, now);
  assert.equal(details.length, 3);
  assert.deepEqual(details[0], {
    label: "黑胶 VIP", status: "expired", expiresAt: 1797523199000,
    rawExpire: 1797523199000, note: "黑胶等级 Lv.4",
  });
  assert.deepEqual(details[1], { label: "音乐包", status: "expired", expiresAt: 1797523199000, rawExpire: 1797523199000 });
  assert.deepEqual(details[2], { label: "有声书会员", status: "expired", expiresAt: 1703606399000, rawExpire: 1703606399000 });
});

test("KG/KL user/vip/detail 分别提取顶层与 busi_vip 多项会员", () => {
  const data = {
    is_vip: 0, vip_type: 0, vip_begin_time: "2026-11-18 10:48:56", vip_end_time: "2026-12-19 10:48:56",
    userid: 1369796889, svip_level: 1, svip_score: 600,
    busi_vip: [
      { is_vip: 0, product_type: "tvip", vip_begin_time: "2026-12-18 20:06:01", vip_end_time: "2026-12-19 20:06:01",
        userid: 1369796889, vip_limit_quota: {}, paid_vip_expire_time: "", busi_type: "concept" },
      { is_vip: 0, product_type: "svip", vip_begin_time: "2026-12-18 20:06:01", vip_end_time: "2026-12-19 20:06:01",
        userid: 1369796889, vip_limit_quota: { total: 500 }, paid_vip_expire_time: "", busi_type: "concept" },
    ],
    m_begin_time: "2026-11-18 10:48:56", m_end_time: "2026-12-19 10:48:56", m_is_old: 0, m_type: 0,
    su_vip_begin_time: "", su_vip_end_time: "", roam_end_time: "",
  };
  const details = buildKgVipDetails(data, now);
  assert.equal(details.length, 4);
  assert.deepEqual(details[0], {
    label: "基础会员", status: "expired", startAt: bj("2026-11-18 10:48:56"),
    expiresAt: bj("2026-12-19 10:48:56"), rawExpire: "2026-12-19 10:48:56",
    note: "SVIP 等级 1；成长积分 600",
  });
  assert.equal(details[1].label, "移动端会员");
  assert.equal(details[1].status, "expired");
  assert.equal(details[2].label, "概念版 · TVIP");
  assert.equal(details[2].expiresAt, bj("2026-12-19 20:06:01"));
  assert.deepEqual(details[3], {
    label: "概念版 · SVIP", status: "expired", startAt: bj("2026-12-18 20:06:01"),
    expiresAt: bj("2026-12-19 20:06:01"), rawExpire: "2026-12-19 20:06:01", note: "配额 500",
  });
});

test("QQ get_vip_info 逐项列出会员标志与起止日期", () => {
  const data = {
    code: 0, msg: "ok",
    data: {
      svip: 1, star: 0, star_start: "", star_end: "", ystar: 0, ystar_start: "", ystar_end: "",
      identity: {
        vip: 1, huge_vip: 0, huge_vip_start: "2025-06-14 15:34:37", huge_vip_end: "2026-05-22 08:21:34",
        year_flag: 0, huge_year_flag: 0, twelve: 0, twelve_start: "", twelve_end: "", child_vip: 0, exp_vip: 1,
        group_vip_flag: 0, group_vip_start: "", group_vip_end: "", cp_lover_flag: 0, cp_lover_start: "", cp_lover_end: "",
        ad_vip_flag: 0, eight: 1, eight_start: "2026-12-26", eight_end: "2027-01-02", level: 6, next_level: 7,
      },
      userinfo: { score: 12739, expire: 0, music_level: 9 },
    },
  };
  const details = buildQqVipDetails(data.data, now);
  assert.equal(details.length, 6);
  assert.deepEqual(details[0], { label: "绿钻 SVIP", status: "active", expiresAt: null, note: "上游未提供到期时间" });
  assert.deepEqual(details[1], { label: "QQ 会员", status: "active", expiresAt: null, note: "上游未提供到期时间" });
  assert.deepEqual(details[2], {
    label: "豪华绿钻", status: "expired", expiresAt: bj("2026-05-22 08:21:34"), rawExpire: "2026-05-22 08:21:34",
  });
  assert.deepEqual(details[3], {
    label: "8 天会员", status: "active", startAt: bj("2026-12-26 00:00:00"),
    expiresAt: bj("2027-01-02 23:59:59"), rawExpire: "2027-01-02",
  });
  assert.deepEqual(details[4], { label: "体验会员", status: "active", expiresAt: null, note: "上游未提供到期时间" });
  assert.equal(details[5].label, "等级与积分");
  assert.equal(details[5].status, "unknown");
  assert.equal(details[5].note, "会员等级 Lv.6；音乐等级 Lv.9；积分 12739");
});

test("开通标记与到期时间冲突时标注提示且时间语义优先", () => {
  const details = buildKgVipDetails({ is_vip: 1, vip_end_time: "2026-12-01 00:00:00", busi_vip: [] }, now);
  assert.equal(details.length, 1);
  assert.equal(details[0].status, "expired");
  assert.match(details[0].note ?? "", /不一致/);
});
