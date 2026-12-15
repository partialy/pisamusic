/** 仅在拖动期间数据未被播放、同步、搜索或删除改变时提交绝对索引。 */
export function resolveSortableDrop<T>(initial: readonly T[], current: readonly T[], from: number, to: number): T[] | null {
  if (!Number.isInteger(from) || !Number.isInteger(to) || from === to ||
      from < 0 || to < 0 || from >= initial.length || to >= initial.length ||
      initial.length !== current.length || initial.some((row, index) => row !== current[index])) return null;
  const rows = current.slice();
  const [item] = rows.splice(from, 1);
  rows.splice(to, 0, item);
  return rows;
}
