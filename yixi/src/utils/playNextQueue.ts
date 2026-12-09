import { reorderQueueItems } from "./queueReorder";
export type QueueSongIdentity = { source:string; id:string };
export const queueSongKey = (song: QueueSongIdentity) => JSON.stringify([song.source,song.id]);
export function enqueuePlayNext<T extends QueueSongIdentity>(queue:readonly T[],song:T):T[]|null {
  return queue.some(item=>queueSongKey(item)===queueSongKey(song))?null:[...queue,song];
}
export function removePlayNext<T extends QueueSongIdentity>(queue:readonly T[],song:T):T[] {
  return queue.filter(item=>queueSongKey(item)!==queueSongKey(song));
}
export const reorderPlayNext = reorderQueueItems;
export function clearPlayNext<T>():T[] {return [];}
export function consumePlayNext<T>(queue:readonly T[]):{song:T|undefined;remaining:T[]} {
  const [song,...remaining]=queue;return {song,remaining};
}
export function restorePlayNext<T extends QueueSongIdentity>(main:readonly T[],pending:readonly QueueSongIdentity[]):T[] {
  const byKey=new Map(main.map(song=>[queueSongKey(song),song]));
  return [...new Set(pending.map(queueSongKey))].map(key=>byKey.get(key)).filter((song):song is T=>song!==undefined);
}
