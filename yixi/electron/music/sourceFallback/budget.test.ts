import { describe, expect, it } from "vitest";
import { candidateBudget } from "./budget";
describe("original source reserve",()=>{
 it("reserves the full timeout and safety margin",()=>{expect(candidateBudget(7000,5000,true,3500)).toBe(3250);expect(candidateBudget(3000,5000,true,3500)).toBe(0);});
 it("does not reserve for an already tried or disabled original",()=>expect(candidateBudget(7000,5000,false,3500)).toBe(5000));
});