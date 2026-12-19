/**
 * 单向 IM 在线状态跟踪器（单实例内存计数）：
 * - 真实在线态仅按普通用户 userId 聚合，仅向当前作者（PM 作者端及 Admin /im-admin）展示与推送。
 * - 普通用户查看当前官方作者永远显示为在线，服务端不向普通用户推送作者在线态。
 */
class ImPresenceRegistry {
  private readonly userSockets = new Map<string, Set<string>>();

  markConnected(userId: string, socketId: string): { becameOnline: boolean; count: number } {
    let set = this.userSockets.get(userId);
    const prev = set?.size ?? 0;
    if (!set) {
      set = new Set<string>();
      this.userSockets.set(userId, set);
    }
    set.add(socketId);
    return { becameOnline: prev === 0 && set.size > 0, count: set.size };
  }

  markDisconnected(userId: string, socketId: string): { becameOffline: boolean; count: number } {
    const set = this.userSockets.get(userId);
    if (!set) return { becameOffline: false, count: 0 };
    const prev = set.size;
    set.delete(socketId);
    if (set.size === 0) {
      this.userSockets.delete(userId);
    }
    return { becameOffline: prev > 0 && set.size === 0, count: set.size };
  }

  isUserOnline(userId: string): boolean {
    const set = this.userSockets.get(userId);
    return Boolean(set && set.size > 0);
  }

  getOnlineUserIds(): string[] {
    return [...this.userSockets.keys()];
  }

  clearAll(): void {
    this.userSockets.clear();
  }
}

export const imPresenceService = new ImPresenceRegistry();
