import { computed, ref } from "vue";
import { describe, expect, it, vi } from "vitest";
import type { ListenTogetherAck, ListenTogetherQueueState, ListenTogetherRoom, ListenTogetherSocketCommand } from "@/types/listenTogether";
import type { Song } from "@/types/song";
import { createListenTogetherQueueEngine } from "./listenTogetherQueueEngine";
import { toListenTogetherSong } from "./listenTogetherSong";

vi.mock("@/utils/errorReporter", () => ({ reportError: vi.fn() }));

function testHost(loadSuccess = true) {
  const makeSong = (id: string): Song => ({ id, source: "kg", urlParam: id, name: id, singer: "test", album: "", cover: "", duration: 180_000 });
  const songs = [makeSong("A"), makeSong("C"), makeSong("D"), makeSong("B")];
  const queue = ref<ListenTogetherQueueState>({
    queueVersion: 5,
    currentItemId: "slot-0",
    items: songs.map((song, i) => ({ queueItemId: `slot-${i}`, song: toListenTogetherSong(song), addedByUserId: "host", addedAt: 1 })),
    syncing: false,
    snapshotId: null,
  });
  const room = ref<ListenTogetherRoom | null>({
    roomId: "room", roomName: "test", hostUserId: "host", song: toListenTogetherSong(songs[0]),
    status: "playing", position: 0, maxPeople: 2, currentPeople: 2, memberOperation: true,
    createdAt: 1, updatedAt: 1, version: 1, members: [],
  });
  const emitted: ListenTogetherSocketCommand[] = [];
  const loadSongGated = vi.fn(async (_song: Song, options: { autoPlay: boolean; seekMs?: number; canApply?: () => boolean }) => loadSuccess && options.canApply?.() !== false);
  const engine = createListenTogetherQueueEngine({
    queue, room, currentUserId: ref("host"), isHost: computed(() => true),
    audio: { currentSong: () => songs[0], playlist: () => songs, pausePlayer: vi.fn(), currentTimeSeconds: () => 0 },
    emitCommand: async <T>(command: ListenTogetherSocketCommand): Promise<ListenTogetherAck<T>> => {
      emitted.push(command);
      return { success: true, code: 0, msg: "", data: { applied: true } as T };
    },
    handleRoomAck: vi.fn(), handleAckFailure: vi.fn(), beginTransition: () => "swap", adoptTransition: vi.fn(), endTransition: vi.fn(),
    loadSongGated, hostPlayback: { activeTransitionId: null }, toast: vi.fn(), toastError: vi.fn(),
  });
  const command = { kind: "QUEUE_COMMAND", fromUserId: "member", command: "SWAP_AND_PLAY" as const, currentItemId: "slot-0", queueItemId: "slot-3", queueVersion: 5, transitionId: "swap" };
  return { engine, queue, emitted, loadSongGated, command };
}

describe("房主换碟队列命令", () => {
  it("成功后只交换两张唱片并按队列更新、切歌顺序广播", async () => {
    const host = testHost();
    host.engine.handleQueueEvent(host.command);
    await vi.waitFor(() => expect(host.emitted).toHaveLength(2));
    expect(host.queue.value.items.map((item) => item.song.id)).toEqual(["B", "C", "D", "A"]);
    expect(host.queue.value.currentItemId).toBe("slot-3");
    expect(host.queue.value.queueVersion).toBe(6);
    expect(host.emitted[0]).toMatchObject({ type: "queue", kind: "QUEUE_DELTA" });
    expect(host.emitted[1]).toMatchObject({ type: "changeSong", queueItemId: "slot-3", transitionId: "swap" });
  });

  it("过期命令和播放失败保持原队列", async () => {
    const host = testHost(false);
    host.engine.handleQueueEvent({ ...host.command, queueVersion: 4 });
    expect(host.loadSongGated).not.toHaveBeenCalled();
    host.engine.handleQueueEvent(host.command);
    await Promise.resolve();
    expect(host.loadSongGated).toHaveBeenCalledOnce();
    expect(host.queue.value.items.map((item) => item.song.id)).toEqual(["A", "C", "D", "B"]);
    expect(host.queue.value.queueVersion).toBe(5);
    expect(host.emitted).toHaveLength(0);
  });
});
