import type { FmSessionMeta } from "@/types/fm";
import type { Song } from "@/types/song";

export const FM_HISTORY_MAX = 30;
export const FM_REFILL_THRESHOLD = 2;
export const FM_SINGLE_FETCH_MAX_RETRIES = 2;

export type FmFetcher = (context: {
  session: FmSessionMeta;
  currentSong: Song | null;
}) => Promise<Song[]>;

export interface FmEngineCallbacks {
  onStateChange?: () => void;
  onPlaySong: (song: Song, playlistSnapshot: Song[]) => Promise<void> | void;
  onAppendSongs?: (songs: Song[]) => Promise<void> | void;
}

export function fmSongKey(song: Pick<Song, "source" | "id">): string {
  return `${song.source}:${song.id}`;
}

export class FmStreamEngine {
  private active = false;
  private session: FmSessionMeta | null = null;
  private fetcher: FmFetcher | null = null;
  private currentSong: Song | null = null;
  private queue: Song[] = [];
  private cursor = -1;
  private history: Song[] = [];
  private seenKeys = new Set<string>();
  private inFlight = false;
  private fetchingNext = false;
  private generation = 0;
  private readonly callbacks: FmEngineCallbacks;

  constructor(callbacks: FmEngineCallbacks) {
    this.callbacks = callbacks;
  }

  isActive(): boolean {
    return this.active;
  }

  getSession(): FmSessionMeta | null {
    return this.session;
  }

  getCurrentSong(): Song | null {
    return this.currentSong;
  }

  getQueue(): Song[] {
    return [...this.queue];
  }

  getHistory(): Song[] {
    return [...this.history];
  }

  isFetchingNext(): boolean {
    return this.fetchingNext;
  }

  getRemainingCount(): number {
    if (this.cursor < 0) return this.queue.length;
    return Math.max(0, this.queue.length - 1 - this.cursor);
  }

  deactivate(): void {
    if (!this.active && !this.fetchingNext) return;
    this.active = false;
    this.fetchingNext = false;
    this.inFlight = false;
    this.generation++;
    this.notify();
  }

  async startSession(
    session: FmSessionMeta,
    initialSongs: Song[],
    fetcher: FmFetcher | null,
    options?: { autoPlay?: boolean; startIndex?: number },
  ): Promise<Song | null> {
    const gen = ++this.generation;
    this.active = true;
    this.session = session;
    this.fetcher = fetcher;
    this.inFlight = false;
    this.fetchingNext = false;
    this.seenKeys.clear();
    this.queue = [];
    this.cursor = -1;

    const deduped = this.dedupeAppend(initialSongs, false);
    if (!deduped.length && fetcher) {
      this.fetchingNext = true;
      this.notify();
      try {
        const fetched = await fetcher({ session, currentSong: null });
        if (gen !== this.generation) return null;
        this.dedupeAppend(fetched, false);
      } finally {
        if (gen === this.generation) {
          this.fetchingNext = false;
        }
      }
    }

    if (gen !== this.generation) return null;

    if (!this.queue.length) {
      this.currentSong = null;
      this.notify();
      return null;
    }

    const startIndex = Math.max(
      0,
      Math.min(options?.startIndex ?? 0, this.queue.length - 1),
    );
    this.cursor = startIndex;
    this.currentSong = this.queue[startIndex];
    this.notify();

    if (options?.autoPlay !== false) {
      await this.callbacks.onPlaySong(this.currentSong, this.getQueue());
    }
    void this.maybeRefillInBackground(gen);
    return this.currentSong;
  }

  async playNext(reason: "next" | "skip" | "ended" = "next"): Promise<boolean> {
    if (!this.active || !this.session) return false;
    const gen = this.generation;
    const session = this.session;

    if (session.mode === "single_fetch") {
      if (this.inFlight) return true;
      this.inFlight = true;
      this.fetchingNext = true;
      this.notify();
      try {
        const previous = this.currentSong;
        const nextSong = await this.fetchNextSingleSong(session, previous, gen);
        if (gen !== this.generation || !this.active) return false;
        if (!nextSong) return false;

        if (previous) {
          this.pushHistory(previous);
        }
        this.currentSong = nextSong;
        this.queue = [nextSong];
        this.cursor = 0;
        this.notify();
        await this.callbacks.onPlaySong(nextSong, this.getQueue());
        return true;
      } finally {
        if (gen === this.generation) {
          this.inFlight = false;
          this.fetchingNext = false;
          this.notify();
        }
      }
    }

    // Queue-backed modes: batch_refill, similar_snowball, fixed_batch
    if (this.cursor + 1 < this.queue.length) {
      const prevSong = this.currentSong;
      if (prevSong && reason !== "skip") {
        this.pushHistory(prevSong);
      }
      this.cursor += 1;
      this.currentSong = this.queue[this.cursor];
      this.notify();
      await this.callbacks.onPlaySong(this.currentSong, this.getQueue());
      void this.maybeRefillInBackground(gen);
      return true;
    }

    if (session.mode === "fixed_batch" || !this.fetcher) {
      if (!this.queue.length) return false;
      this.cursor = 0;
      this.currentSong = this.queue[0];
      this.notify();
      await this.callbacks.onPlaySong(this.currentSong, this.getQueue());
      return true;
    }

    // Need immediate refill at tail
    if (this.inFlight) return true;
    this.inFlight = true;
    this.fetchingNext = true;
    this.notify();
    try {
      const fetched = await this.fetcher({
        session,
        currentSong: this.currentSong,
      });
      if (gen !== this.generation || !this.active) return false;
      const added = this.dedupeAppend(fetched, true);
      if (!added.length) return false;
      if (this.currentSong) this.pushHistory(this.currentSong);
      this.cursor = this.queue.length - added.length;
      this.currentSong = this.queue[this.cursor];
      this.notify();
      await this.callbacks.onPlaySong(this.currentSong, this.getQueue());
      return true;
    } finally {
      if (gen === this.generation) {
        this.inFlight = false;
        this.fetchingNext = false;
        this.notify();
      }
    }
  }

  async playPrev(): Promise<boolean> {
    if (!this.active || !this.session) return false;
    if (this.session.mode === "single_fetch") {
      if (!this.history.length) return false;
      const prevSong = this.history.shift()!;
      this.currentSong = prevSong;
      this.queue = [prevSong];
      this.cursor = 0;
      this.notify();
      await this.callbacks.onPlaySong(prevSong, this.getQueue());
      return true;
    }

    if (this.cursor > 0) {
      this.cursor -= 1;
      this.currentSong = this.queue[this.cursor];
      this.notify();
      await this.callbacks.onPlaySong(this.currentSong, this.getQueue());
      return true;
    }

    if (this.history.length) {
      const prevSong = this.history.shift()!;
      this.currentSong = prevSong;
      this.notify();
      await this.callbacks.onPlaySong(prevSong, this.getQueue());
      return true;
    }
    return false;
  }

  async playHistorySong(song: Song): Promise<boolean> {
    if (!this.active) return false;
    const key = fmSongKey(song);
    const idx = this.history.findIndex((item) => fmSongKey(item) === key);
    if (idx >= 0) {
      this.history.splice(idx, 1);
    }
    if (this.currentSong && fmSongKey(this.currentSong) !== key) {
      this.pushHistory(this.currentSong);
    }
    this.currentSong = song;
    if (this.session?.mode === "single_fetch") {
      this.queue = [song];
      this.cursor = 0;
    } else {
      const qIdx = this.queue.findIndex((item) => fmSongKey(item) === key);
      if (qIdx >= 0) {
        this.cursor = qIdx;
      } else {
        this.queue.unshift(song);
        this.cursor = 0;
      }
    }
    this.notify();
    await this.callbacks.onPlaySong(song, this.getQueue());
    return true;
  }

  syncExternalCurrentSong(song: Song | null): void {
    if (!this.active || !song) return;
    const key = fmSongKey(song);
    const idx = this.queue.findIndex((item) => fmSongKey(item) === key);
    if (idx >= 0) {
      this.cursor = idx;
      this.currentSong = this.queue[idx];
      this.notify();
      void this.maybeRefillInBackground(this.generation);
      return;
    }
    const inHistory = this.history.some((item) => fmSongKey(item) === key);
    if (inHistory) {
      this.currentSong = song;
      this.notify();
      return;
    }
    // User switched to an external playlist/search song; yield FM control.
    this.deactivate();
  }

  private async fetchNextSingleSong(
    session: FmSessionMeta,
    previous: Song | null,
    gen: number,
  ): Promise<Song | null> {
    if (!this.fetcher) return null;
    const prevKey = previous ? fmSongKey(previous) : "";
    let fallback: Song | null = null;

    for (let attempt = 0; attempt <= FM_SINGLE_FETCH_MAX_RETRIES; attempt++) {
      const batch = await this.fetcher({ session, currentSong: previous });
      if (gen !== this.generation) return null;
      for (const candidate of batch) {
        const key = fmSongKey(candidate);
        if (!fallback && key !== prevKey) {
          fallback = candidate;
        }
        if (!this.seenKeys.has(key) && key !== prevKey) {
          this.seenKeys.add(key);
          return candidate;
        }
      }
      if (!fallback && batch.length > 0) {
        fallback = batch[0];
      }
    }
    if (fallback) {
      this.seenKeys.add(fmSongKey(fallback));
    }
    return fallback;
  }

  private async maybeRefillInBackground(gen: number): Promise<void> {
    if (!this.active || !this.session || !this.fetcher) return;
    if (
      this.session.mode !== "batch_refill" &&
      this.session.mode !== "similar_snowball"
    ) {
      return;
    }
    if (this.inFlight) return;
    if (this.getRemainingCount() > FM_REFILL_THRESHOLD) return;

    this.inFlight = true;
    const session = this.session;
    try {
      const batch = await this.fetcher({
        session,
        currentSong: this.currentSong,
      });
      if (gen !== this.generation || !this.active) return;
      const added = this.dedupeAppend(batch, true);
      if (added.length) {
        this.notify();
        await this.callbacks.onAppendSongs?.(added);
      }
    } catch {
      // Silent background refill failure; user can still retry on next.
    } finally {
      if (gen === this.generation) {
        this.inFlight = false;
      }
    }
  }

  private dedupeAppend(songs: Song[], appendToQueue: boolean): Song[] {
    const added: Song[] = [];
    for (const song of songs) {
      const key = fmSongKey(song);
      if (this.seenKeys.has(key)) continue;
      this.seenKeys.add(key);
      added.push(song);
      if (appendToQueue || this.queue.length >= 0) {
        this.queue.push(song);
      }
    }
    return added;
  }

  private pushHistory(song: Song): void {
    const key = fmSongKey(song);
    const existing = this.history.findIndex((item) => fmSongKey(item) === key);
    if (existing >= 0) {
      this.history.splice(existing, 1);
    }
    this.history.unshift(song);
    if (this.history.length > FM_HISTORY_MAX) {
      this.history.length = FM_HISTORY_MAX;
    }
  }

  private notify(): void {
    this.callbacks.onStateChange?.();
  }
}
