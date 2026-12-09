import { describe,expect,it,vi } from "vitest";
import { BAND_COUNT,DEFAULT_DSP_CONFIG,DSP_PRESETS,DSP_STORAGE_KEY,LEGACY_EQ_KEY,copyPeqSlot,createDspSnapshot,loadDspState,migrateLegacyState,normalizeDspConfig,saveDspState,selectDspPreset,switchPeqSlot,updateDspConfig } from "./dspConfig";
const storage=()=>{
  const data=new Map<string,string>();
  return {getItem:vi.fn((key:string)=>data.get(key)??null),setItem:vi.fn((key:string,value:string)=>{data.set(key,value);})};
};
describe("DSP V2 config",()=>{
  it("migrates V1 gains, enabled, preamp and preset without altering original storage",()=>{
    const s=storage(),gains=[1,2,3,4,5,6,7,8,9,10],legacy=JSON.stringify({enabled:true,preamp:-2.5,gains,presetKey:"rock"});
    s.setItem(LEGACY_EQ_KEY,legacy);
    const {state,writable}=loadDspState(s);
    expect(writable).toBe(true);
    expect(state.config.enabled).toBe(true);
    expect(state.presetKey).toBe("rock");
    expect(state.config.output.preampDb).toBe(-2.5);
    expect(state.config.output.limiterEnabled).toBe(false);
    expect(state.config.peq.bands.map(b=>b.gainDb)).toEqual(gains);
    expect(state.config.peq.bands.map(b=>b.type)).toEqual(["lowshelf",...Array(8).fill("peaking"),"highshelf"]);
    expect(state.config.peq.bands[1].q).toBe(1.414);
    expect(s.getItem(LEGACY_EQ_KEY)).toBe(legacy);
    expect(loadDspState(s).state).toEqual(state);
  });
  it("clamps invalid values, normalizes length, and freezes deep copies",()=>{
    const raw={schemaVersion:2,peq:{bands:[{frequencyHz:1e9,gainDb:99,q:0,enabled:true,type:"invalid"},{gainDb:NaN,q:Infinity}],hpfHz:-5,lpfHz:99},tone:{bassBoost:2000},spatial:{width:-5,balance:2},reverb:{mode:"broken",damping:9999,preDelayMs:-20},output:{preampDb:-99,loudnessGainDb:99}};
    const c=normalizeDspConfig(raw);
    expect(c.peq.bands).toHaveLength(BAND_COUNT);
    expect(c.peq.bands[0]).toMatchObject({frequencyHz:31*1.8,gainDb:12,q:.3,type:"peaking"});
    expect(c.peq.bands[1]).toMatchObject({gainDb:0,q:1.2});
    expect(c.peq.hpfHz).toBe(20);expect(c.peq.lpfHz).toBe(8000);
    expect(c.tone.bassBoost).toBe(1000);expect(c.spatial.balance).toBe(1);
    expect(c.reverb).toMatchObject({mode:"none",damping:900,preDelayMs:0});
    expect(c.output).toMatchObject({preampDb:-12,loudnessGainDb:15});
    raw.peq.bands[0].gainDb=0;
    expect(c.peq.bands[0].gainDb).toBe(12);
    expect(Object.isFrozen(c.peq.bands[0])).toBe(true);
    expect(Object.isFrozen(c.peq.bands)).toBe(true);
    expect(Object.isFrozen(c)).toBe(true);
  });
  it("protects future schema and damaged data from writes",()=>{
    const s=storage(),unknown=JSON.stringify({schemaVersion:9,newField:"keep"});
    s.setItem(DSP_STORAGE_KEY,unknown);
    const loaded=loadDspState(s);
    expect(loaded.writable).toBe(false);
    expect(saveDspState(s,loaded.state,loaded.writable)).toBe(false);
    expect(saveDspState(s,loaded.state)).toBe(false);
    expect(s.getItem(DSP_STORAGE_KEY)).toBe(unknown);
    expect(()=>normalizeDspConfig({schemaVersion:3})).toThrow();
    s.setItem(DSP_STORAGE_KEY,"bad json");
    expect(loadDspState(s).writable).toBe(false);
    expect(s.getItem(DSP_STORAGE_KEY)).toBe("bad json");
  });
  it("copies independent PEQ slots, saves the active slot, and restores gain without changing other modules",()=>{
    let s=migrateLegacyState({enabled:true,gains:[4,0,0,0,0,0,0,0,0,0],preamp:-3,presetKey:"custom"});
    s=updateDspConfig(s,normalizeDspConfig({...s.config,tone:{bassBoost:200},peq:{...s.config.peq,hpfEnabled:true,hpfHz:40}}));
    s=copyPeqSlot(s,"B");
    s=switchPeqSlot(s,"C");
    expect(s.config.peq.bands[0].gainDb).toBe(0);
    s=updateDspConfig(s,normalizeDspConfig({...s.config,output:{...s.config.output,preampDb:5}}));
    s=switchPeqSlot(s,"B");
    expect(s.config.peq.bands[0].gainDb).toBe(4);
    expect(s.config.peq.hpfHz).toBe(40);
    expect(s.config.output.preampDb).toBe(-3);
    expect(s.config.tone.bassBoost).toBe(200);
    expect(s.config.enabled).toBe(true);
    s=switchPeqSlot(s,"C");expect(s.config.output.preampDb).toBe(5);
    expect(s.slots.A?.peq.bands[0].gainDb).toBe(4);
  });
  it("preserves legacy IDs and new PM scene IDs, with no implicit enable",()=>{
    expect(DSP_PRESETS.map(p=>p.key)).toEqual(["flat","pop","rock","classical","jazz","electronic","vocal","bass","treble","acoustic","mvp_hifi","mvp_headphone","mvp_hall","mvp_warm"]);
    const s=selectDspPreset(migrateLegacyState(null),"mvp_hall");
    expect(s.config.enabled).toBe(false);
    expect(s.config.reverb).toMatchObject({mode:"hall",wet:350,preDelayMs:24,damping:420});
    expect(selectDspPreset(s,"custom").config).toEqual(DEFAULT_DSP_CONFIG);
  });
  it("keeps A/B and revision in runtime snapshots only",()=>{
    const s=migrateLegacyState({enabled:true,gains:Array(10).fill(1),preamp:1,presetKey:"custom"});
    const snapshot=createDspSnapshot(s,7,true),disk=storage();
    expect(snapshot.abBypass).toBe(true);expect(snapshot.revision).toBe(7);
    saveDspState(disk,s);
    const persisted=JSON.parse(disk.getItem(DSP_STORAGE_KEY)!);
    expect(persisted).not.toHaveProperty("abBypass");expect(persisted).not.toHaveProperty("revision");
    expect(loadDspState(disk).state).toEqual(s);
  });
});
