import { describe, expect, it } from "vitest";
import { normalizeListeningTrack } from "./listeningRules";
import { listeningSourceLabel } from "../../src/types/listening";
describe("听歌足迹封面兼容",()=>{
  it("旧快照和本地、私有地址降级",()=>{
    const legacy={source:"kg",songId:"song",title:"song"};
    expect(normalizeListeningTrack(legacy)?.coverUrl).toBeUndefined();
    expect(normalizeListeningTrack({...legacy,coverUrl:"https://imge.kugou.com/a.jpg?token=secret"})?.coverUrl).toBeUndefined();
    expect(normalizeListeningTrack({...legacy,source:"local",coverUrl:"file:///local/a.jpg"})?.coverUrl).toBeUndefined();
  });
  it("保留安全公开封面和标签",()=>{
    const coverUrl="https://p1.music.126.net/a.jpg?param=240y240";
    expect(normalizeListeningTrack({source:"wy",songId:"song",coverUrl})?.coverUrl).toBe(coverUrl);
    const klCover = "https://imge.kugou.com/a.jpg";
    expect(normalizeListeningTrack({source:"kg-lite",songId:"a".repeat(32),coverUrl:klCover})?.coverUrl).toBe(klCover);
    expect(["kg","kg-lite","wy","kw","cloud","local"].map(listeningSourceLabel)).toEqual(["KG","KL","WY","KW","C","L"]);
  });
});
