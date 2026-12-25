import { describe, expect, it, vi } from "vitest";
import type { FmSessionMeta } from "@/types/fm";
import type { Song } from "@/types/song";
import { FM_HISTORY_MAX, FmStreamEngine } from "./fmStreamEngine";

function makeSong(source: "wy" | "kg" | "qq", id: string): Song {
  return {
    id,
    urlParam: id,
    name: `Song ${id}`,
    singer: `Artist ${id}`,
    album: `Album ${id}`,
    cover: "",
    duration: 200000,
    source,
    playable: true,
  };
}

describe("FmStreamEngine", () => {
  it("fetches next song automatically in single_fetch mode and supports history replay", async () => {
    const played: Song[] = [];
    const engine = new FmStreamEngine({
      onPlaySong: (song) => {
        played.push(song);
      },
    });

    const pool = [makeSong("wy", "1"), makeSong("wy", "2"), makeSong("wy", "3")];
    let idx = 0;
    const session: FmSessionMeta = {
      sessionKey: "Y:mood:DEFAULT",
      source: "Y",
      mode: "single_fetch",
      title: "私人 FM · 默认",
    };

    await engine.startSession(session, [], async () => [pool[idx++]]);
    expect(engine.getCurrentSong()?.id).toBe("1");
    expect(engine.getHistory()).toHaveLength(0);

    await engine.playNext("next");
    expect(engine.getCurrentSong()?.id).toBe("2");
    expect(engine.getHistory().map((s) => s.id)).toEqual(["1"]);

    await engine.playNext("ended");
    expect(engine.getCurrentSong()?.id).toBe("3");
    expect(engine.getHistory().map((s) => s.id)).toEqual(["2", "1"]);

    const okPrev = await engine.playPrev();
    expect(okPrev).toBe(true);
    expect(engine.getCurrentSong()?.id).toBe("2");
    expect(played.map((s) => s.id)).toEqual(["1", "2", "3", "2"]);
  });

  it("caps single_fetch history at 30 songs", async () => {
    const engine = new FmStreamEngine({ onPlaySong: () => {} });
    let counter = 1;
    const session: FmSessionMeta = {
      sessionKey: "Y:mood:EXPLORE",
      source: "Y",
      mode: "single_fetch",
      title: "私人 FM · 探索",
    };

    await engine.startSession(session, [], async () => [makeSong("wy", String(counter++))]);
    for (let i = 0; i < 35; i++) {
      await engine.playNext("next");
    }
    expect(engine.getHistory().length).toBe(FM_HISTORY_MAX);
  });

  it("silently refills in background when remaining <= 2 in batch_refill mode", async () => {
    const appended: Song[] = [];
    const engine = new FmStreamEngine({
      onPlaySong: () => {},
      onAppendSongs: (songs) => {
        appended.push(...songs);
      },
    });

    const fetcher = vi.fn(async () => [
      makeSong("kg", "4"),
      makeSong("kg", "5"),
      makeSong("kg", "6"),
    ]);

    const session: FmSessionMeta = {
      sessionKey: "K:scene:112807",
      source: "K",
      mode: "batch_refill",
      title: "场景波段 · 专注",
    };

    await engine.startSession(
      session,
      [makeSong("kg", "1"), makeSong("kg", "2"), makeSong("kg", "3")],
      fetcher,
    );

    // Remaining after startIndex=0 is 2 (<= threshold), so background refill triggers
    await Promise.resolve();
    await Promise.resolve();

    expect(fetcher).toHaveBeenCalledTimes(1);
    expect(appended.map((s) => s.id)).toEqual(["4", "5", "6"]);
    expect(engine.getQueue().map((s) => s.id)).toEqual(["1", "2", "3", "4", "5", "6"]);
  });

  it("snowballs with currentSong as next seed in similar_snowball mode", async () => {
    const seenSeedIds: string[] = [];
    const engine = new FmStreamEngine({
      onPlaySong: () => {},
    });

    const session: FmSessionMeta = {
      sessionKey: "Q:similar:s1",
      source: "Q",
      mode: "similar_snowball",
      title: "相似漫游",
    };

    await engine.startSession(
      session,
      [makeSong("qq", "s1"), makeSong("qq", "s2")],
      async ({ currentSong }) => {
        seenSeedIds.push(currentSong?.id ?? "");
        return [makeSong("qq", "s3"), makeSong("qq", "s4")];
      },
    );

    await Promise.resolve();
    await Promise.resolve();
    expect(seenSeedIds).toEqual(["s1"]);
    expect(engine.getQueue().map((s) => s.id)).toEqual(["s1", "s2", "s3", "s4"]);
  });

  it("deactivates FM session when external song is played", async () => {
    const engine = new FmStreamEngine({ onPlaySong: () => {} });
    const session: FmSessionMeta = {
      sessionKey: "Y:mood:DEFAULT",
      source: "Y",
      mode: "single_fetch",
      title: "私人 FM",
    };

    await engine.startSession(session, [makeSong("wy", "10")], null);
    expect(engine.isActive()).toBe(true);

    engine.syncExternalCurrentSong(makeSong("kg", "external_99"));
    expect(engine.isActive()).toBe(false);
  });
});
