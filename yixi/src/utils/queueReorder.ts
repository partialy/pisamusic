/** 移动队列条目，不改变当前播放器实例。索引无效或列表未变化返回 null。 */
export function reorderQueueItems<T>(items:readonly T[],from:number,to:number):T[]|null{
 if(!Number.isInteger(from)||!Number.isInteger(to)||from<0||to<0||from>=items.length||to>=items.length||from===to)return null;
 const list=items.slice();const [item]=list.splice(from,1);list.splice(to,0,item);return list;
}
