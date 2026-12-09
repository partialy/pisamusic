export const GROWTH_SCALE = 10000;
export type ContributorLevel = {level:number; name:string; requiredGrowth:number};
export const defaultContributorLevels: ContributorLevel[] = [0,100,500,1500,5000,10000,25000,50000,100000,200000].map((requiredGrowth,i)=>({level:i+1,name:"萤火",requiredGrowth}));
export function growthInt(value: unknown): number {
  const n=Number(value);
  if (!Number.isSafeInteger(n) || n<0) throw new Error("成长值数值超出安全范围");
  return n;
}
export function growthProduct(a:number,b:number) { return growthInt(growthInt(a)*growthInt(b)); }
export function validateContributorLevels(input: unknown): ContributorLevel[] {
  if (!Array.isArray(input) || !input.length || input.length>100) throw new Error("等级数量须为 1–100");
  let previous=-1;
  return input.map((r,i)=>{
    if (!r || typeof r!=="object" || r.level!==i+1 || typeof r.name!=="string" || !r.name.trim() || r.name.trim().length>32 || typeof r.requiredGrowth!=="number" || !Number.isSafeInteger(r.requiredGrowth) || r.requiredGrowth<=previous || (i===0 && r.requiredGrowth!==0)) throw new Error("等级必须连续且门槛严格递增，一级为零");
    growthProduct(r.requiredGrowth,GROWTH_SCALE);
    previous=r.requiredGrowth;
    return {level:i+1,name:r.name.trim(),requiredGrowth:previous};
  });
}
export function resolveContributorLevel(units:number, levels:ContributorLevel[]) {
  const growthValue=growthInt(units)/GROWTH_SCALE;
  let index=0;
  while(index+1<levels.length && units>=growthProduct(levels[index+1].requiredGrowth,GROWTH_SCALE)) index++;
  const current=levels[index], next=levels[index+1];
  return {level:current.level,levelName:current.name,maxLevel:levels.length,currentLevelGrowth:current.requiredGrowth,
    nextLevelGrowth:next?.requiredGrowth??null,nextLevel:next?.level??null,
    remainingGrowth:next?(growthProduct(next.requiredGrowth,GROWTH_SCALE)-units)/GROWTH_SCALE:0,
    progress:next?(units-growthProduct(current.requiredGrowth,GROWTH_SCALE))/growthProduct(next.requiredGrowth-current.requiredGrowth,GROWTH_SCALE):1,
    isMaxLevel:!next};
}
