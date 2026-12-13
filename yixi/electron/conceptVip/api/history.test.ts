import {describe,it,expect} from "vitest";
import {readHistory} from "./history";
const now=Date.parse("2026-12-12T12:00:00+08:00");
describe("concept VIP receipt history",()=>{
  it("keeps only explicit unambiguous current-month records",()=>{
    const raw={status:1,data:{records:[
      {date:"2026-12-01",received:true},{day:"2026-12-02",is_receive:0},
      {date:"2026-12-03"},{vip_end_time:"2026-12-04",received:1},
      {date:"2026-12-13",received:1},{date:"2026-11-30",received:1},
      {date:"2026-12-05",received:1},{date:"2026-12-05",received:0},
      {date:"2026-12-06",received:1,is_get:0},
    ]}};
    expect(readHistory(raw,now)).toEqual({state:"known",month:"2026-12",checkedAt:now,records:[
      {date:"2026-12-01",received:true},{date:"2026-12-02",received:false}
    ]});
  });
  it("does not treat unknown or failure as a confirmed empty month",()=>{
    expect(readHistory({status:1,data:[]},now).state).toBe("unknown");
    expect(readHistory({status:0,data:[{date:"2026-12-01",received:1}]},now).records).toEqual([]);
    expect(readHistory({status:1,data:[{date:"2026-12-00",received:1}]},now).records).toEqual([]);
  });
  it("uses Beijing date across the UTC day boundary",()=>{
    const r=readHistory({status:1,data:[{date:"2026-12-13",received:1}]},Date.parse("2026-12-12T16:01:00Z"));
    expect(r.records).toEqual([{date:"2026-12-13",received:true}]);
  });
});
