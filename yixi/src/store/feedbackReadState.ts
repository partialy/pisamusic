/** 单账号未读状态机：只有服务端确认才消费单条，旧查询不能覆盖新确认。 */
export class FeedbackReadState {
  revision = 0;
  total = 0;
  private known = new Set<string>();
  private confirmed = new Map<string, string | null | undefined>();

  clear() {
    this.revision++;
    this.total = 0;
    this.known.clear();
    this.confirmed.clear();
  }

  replace(revision: number, total: number, ids: string[]) {
    if (revision !== this.revision) return false;
    this.known = new Set(ids);
    this.total = Math.max(0, Math.trunc(Number(total) || 0));
    this.revision++;
    return true;
  }

  confirm(id: string, repliedAt: string | null | undefined, marked: boolean) {
    if (this.isConfirmed(id, repliedAt)) return;
    const truncated = this.total > this.known.size;
    const known = this.known.delete(id);
    if (known || (marked && truncated)) this.total = Math.max(0, this.total - 1);
    this.confirmed.set(id, repliedAt);
    this.revision++;
  }

  isConfirmed(id: string, repliedAt: string | null | undefined) {
    return this.confirmed.has(id) && this.confirmed.get(id) === repliedAt;
  }
}
