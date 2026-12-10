import {describe,it,expect} from "vitest";
import {enqueuePlayNext,removePlayNext,reorderPlayNext,clearPlayNext,consumePlayNext,restorePlayNext} from "./playNextQueue";
const a={source:"kg",id:"1"},b={source:"kg",id:"2"},c={source:"wy",id:"1"};
describe("独立插播队列",()=>{
  it("FIFO、跨音源身份、去重、独立排序与清空",()=>{
    const main=[a,b,c];
    const queue=enqueuePlayNext(enqueuePlayNext([a],b)!,c)!;
    expect(enqueuePlayNext(queue,a)).toBeNull();
    const sorted=reorderPlayNext(queue,2,0)!;
    expect(sorted).toEqual([c,a,b]);
    expect(consumePlayNext(sorted)).toEqual({song:c,remaining:[a,b]});
    expect(removePlayNext(sorted,a)).toEqual([c,b]);
    expect(clearPlayNext()).toEqual([]);
    expect(main).toEqual([a,b,c]);
    expect(queue).toEqual([a,b,c]);
  });
  it("恢复时按源和ID保持顺序并过滤失效及重复项",()=>{
    expect(restorePlayNext([a,c],[c,b,a,c])).toEqual([c,a]);
  });
});
