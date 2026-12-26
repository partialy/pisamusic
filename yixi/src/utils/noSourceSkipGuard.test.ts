import {describe,it,expect} from "vitest";
import {NoSourceSkipGuard} from "./noSourceSkipGuard";
describe("no-source traversal",()=>{
 it("tries each stable song once even in loop mode",()=>{const g=new NoSourceSkipGuard();expect(g.nextIndex(["a","a","b"],"a","all")).toBe(2);expect(g.nextIndex(["a","a","b"],"b","all")).toBe(-1);g.reset();expect(g.nextIndex(["a","b"],"b","all")).toBe(0);});
 it("respects end of ordered queue",()=>expect(new NoSourceSkipGuard().nextIndex(["a","b"],"b","none")).toBe(-1));
 it("excludes failed tracks in random mode",()=>{const g=new NoSourceSkipGuard();g.markFailed("b");expect(g.nextIndex(["a","b","c"],"a","random",()=>0)).toBe(2);expect(g.nextIndex(["a","b","c"],"c","random")).toBe(-1);});
 it("does not loop one unavailable track",()=>expect(new NoSourceSkipGuard().nextIndex(["a"],"a","single")).toBe(-1));
 it("advances from the failed song even in single repeat",()=>{const g=new NoSourceSkipGuard();expect(g.nextIndex(["a","b","c","d"],"b","single")).toBe(2);expect(g.hasFailed("b")).toBe(true);expect(g.nextIndex(["a","b","c","d"],"c","single")).toBe(3);});
});
