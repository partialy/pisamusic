import { readAppConfig } from "../../db/configStore";
import { signGatewayUrl, type GatewaySignConfig } from "../gatewaySigner";
import { generateWyFingerprint } from "./wyFingerprint";

export type AudioMatchMode = "wy" | "kg" | "dual";

export type AudioMatchTrack = {
  source: "wy" | "kg";
  id: string;
  name: string;
  artist: string;
  artists: string[];
  album: string;
  coverUrl: string;
  durationMs: number | null;
  startTimeMs: number | null;
  kgMixSongId?: string | null;
  dist?: string | null;
};

export type AudioMatchSourceStatus = {
  attempted: boolean;
  matched: boolean;
  count: number;
  error?: string;
};

export type AudioMatchResult = {
  primary: AudioMatchTrack | null;
  candidates: AudioMatchTrack[];
  sources: {
    wy: AudioMatchSourceStatus;
    kg: AudioMatchSourceStatus;
  };
};

export class AudioMatchError extends Error {
  constructor(
    public readonly statusCode: number,
    message: string,
  ) {
    super(message);
  }
}

const SAMPLE_RATE = 8000;
const BYTES_PER_SEC = SAMPLE_RATE * 2; // 16,000 bytes/sec (8kHz mono s16le)
const MIN_PCM_BYTES = BYTES_PER_SEC; // 1s
const MAX_PCM_BYTES = BYTES_PER_SEC * 12; // 12s
const WY_SLICE_BYTES = BYTES_PER_SEC * 3; // 3s
const KG_SLICE_BYTES = BYTES_PER_SEC * 10; // 10s
const UPSTREAM_TIMEOUT_MS = 18_000;

type RawRecord = Record<string, unknown>;

function asRecord(value: unknown): RawRecord {
  return value && typeof value === "object" && !Array.isArray(value) ? (value as RawRecord) : {};
}

function asString(value: unknown): string {
  return typeof value === "string" ? value.trim() : typeof value === "number" && Number.isFinite(value) ? String(value) : "";
}

function asPositiveInt(value: unknown): number | null {
  const num = typeof value === "number" ? value : Number(value);
  return Number.isFinite(num) && num > 0 ? Math.round(num) : null;
}

function normalizeCoverUrl(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return "";
  if (trimmed.startsWith("//")) return `https:${trimmed}`;
  if (trimmed.startsWith("http://")) return `https://${trimmed.slice("http://".length)}`;
  return trimmed;
}

function buildServiceUrl(baseRaw: string | undefined, relativePath: string): URL {
  if (!baseRaw || !URL.canParse(baseRaw)) {
    throw new AudioMatchError(503, "识曲上游服务地址未配置");
  }
  const base = new URL(baseRaw);
  if (!["http:", "https:"].includes(base.protocol) || base.username || base.password) {
    throw new AudioMatchError(503, "识曲上游服务地址无效");
  }
  if (!base.pathname.endsWith("/")) base.pathname += "/";
  return new URL(relativePath, base);
}

export function mapWyMatchResponse(body: unknown): AudioMatchTrack[] {
  const root = asRecord(body);
  if (Number(root.code) !== 200) return [];
  const data = asRecord(root.data);
  const rawList = Array.isArray(data.result) ? data.result : [];
  const out: AudioMatchTrack[] = [];
  const seen = new Set<string>();

  for (const item of rawList) {
    const entry = asRecord(item);
    const song = asRecord(entry.song);
    const id = asString(song.id);
    const name = asString(song.name);
    if (!id || !name || seen.has(id)) continue;
    seen.add(id);

    const rawArtists = Array.isArray(song.artists) ? song.artists : Array.isArray(song.ar) ? song.ar : [];
    const artists = rawArtists
      .map((a) => asString(asRecord(a).name))
      .filter((n) => n.length > 0);
    const albumObj = asRecord(song.album ?? song.al);
    const album = asString(albumObj.name);
    const coverUrl = normalizeCoverUrl(asString(albumObj.picUrl));
    const durationMs = asPositiveInt(song.duration ?? song.dt);
    const startTimeMs = asPositiveInt(entry.startTime);

    out.push({
      source: "wy",
      id,
      name,
      artist: artists.join(" / "),
      artists,
      album,
      coverUrl,
      durationMs,
      startTimeMs,
    });
  }
  return out;
}

export function mapKgMatchResponse(body: unknown): AudioMatchTrack[] {
  const root = asRecord(body);
  if (Number(root.status ?? 1) !== 1 && Number(root.error_code ?? 0) !== 0) return [];
  if (Number(root.error_code ?? 0) !== 0) return [];
  const rawList = Array.isArray(root.data) ? root.data : [];
  const out: AudioMatchTrack[] = [];
  const seen = new Set<string>();

  for (const item of rawList) {
    const row = asRecord(item);
    const hash = (
      asString(row.hash_128) ||
      asString(row.hash_320) ||
      asString(row.hash_flac) ||
      asString(row.hash_hit)
    ).toLowerCase();
    const name = asString(row.songname);
    if (!hash || !name || seen.has(hash)) continue;
    seen.add(hash);

    const rawAuthors = Array.isArray(row.authors) ? row.authors : [];
    const artistsFromAuthors = rawAuthors
      .map((a) => asString(asRecord(a).author_name))
      .filter((n) => n.length > 0);
    const singerName = asString(row.singername);
    const artists = artistsFromAuthors.length > 0
      ? artistsFromAuthors
      : singerName
          .split(/[、/,&]+/)
          .map((s) => s.trim())
          .filter(Boolean);

    const albums = Array.isArray(row.album) ? row.album : [];
    const firstAlbum = asRecord(albums[0]);
    const album = asString(firstAlbum.albumname);

    const resPriv = Array.isArray(row.res_privilege) ? asRecord(row.res_privilege[0]) : {};
    const transParam = asRecord(resPriv.trans_param);
    const rawCover = asString(row.union_cover) || asString(transParam.union_cover);
    const coverUrl = normalizeCoverUrl(rawCover);

    const durationMs =
      asPositiveInt(row.timelength_128) ??
      asPositiveInt(row.timelength_320) ??
      asPositiveInt(row.timelength_flac);
    const mixSongId = asString(row.mixsongid) || null;
    const dist = asString(row.dist) || null;

    out.push({
      source: "kg",
      id: hash,
      name,
      artist: singerName || artists.join(" / "),
      artists,
      album,
      coverUrl,
      durationMs,
      startTimeMs: null,
      kgMixSongId: mixSongId,
      dist,
    });
  }
  return out;
}

export function mergeAudioMatchCandidates(
  wyTracks: AudioMatchTrack[],
  kgTracks: AudioMatchTrack[],
): { primary: AudioMatchTrack | null; candidates: AudioMatchTrack[] } {
  const ordered: AudioMatchTrack[] = [];
  const seenKeys = new Set<string>();

  const pushUnique = (track: AudioMatchTrack) => {
    const key = `${track.source}:${track.id}`;
    if (seenKeys.has(key)) return;
    seenKeys.add(key);
    ordered.push(track);
  };

  // WY 首条通常带精确 startTimeMs，优先置顶，随后交替补充 K 与其余候选
  if (wyTracks.length > 0) pushUnique(wyTracks[0]);
  if (kgTracks.length > 0) pushUnique(kgTracks[0]);
  for (let i = 1; i < wyTracks.length; i++) pushUnique(wyTracks[i]);
  for (let i = 1; i < kgTracks.length; i++) pushUnique(kgTracks[i]);

  return {
    primary: ordered[0] ?? null,
    candidates: ordered,
  };
}

async function fetchJsonWithTimeout(
  url: string,
  init: RequestInit,
  fetcher: typeof fetch = fetch,
): Promise<unknown> {
  const response = await fetcher(url, {
    ...init,
    redirect: "manual",
    signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
  });
  if (response.status >= 300 && response.status < 400) {
    await response.body?.cancel().catch(() => {});
    throw new AudioMatchError(502, "识曲上游返回异常跳转");
  }
  const text = await response.text();
  if (!response.ok) {
    throw new AudioMatchError(502, `识曲上游 HTTP ${response.status}`);
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new AudioMatchError(502, "识曲上游响应格式无效");
  }
}

async function matchWyUpstream(
  pcmBuffer: Buffer,
  wyBaseUrl: string | undefined,
  signing: GatewaySignConfig,
  fetcher: typeof fetch = fetch,
): Promise<AudioMatchTrack[]> {
  // 网易云 3 秒切片（若录制超过 3 秒，取尾部最近 3 秒通常信号更稳定）
  const slice = pcmBuffer.length > WY_SLICE_BYTES
    ? pcmBuffer.subarray(pcmBuffer.length - WY_SLICE_BYTES)
    : pcmBuffer;
  const durationSec = Math.max(1, Math.min(3, Math.round(slice.length / BYTES_PER_SEC)));
  const audioFP = await generateWyFingerprint(slice);
  const target = buildServiceUrl(wyBaseUrl, "audio/match");
  target.search = new URLSearchParams({
    duration: String(durationSec),
    audioFP,
  }).toString();

  const signed = signGatewayUrl("POST", target.href, "", signing);
  const upstreamKey = process.env.MUSIC_PROXY_UPSTREAM_KEY;
  const body = await fetchJsonWithTimeout(
    signed.url,
    {
      method: "POST",
      headers: {
        ...signed.headers,
        "x-apicache-bypass": "1",
        ...(upstreamKey ? { "x-key": upstreamKey } : {}),
      },
    },
    fetcher,
  );
  return mapWyMatchResponse(body);
}

async function matchKgUpstream(
  pcmBuffer: Buffer,
  kgBaseUrl: string | undefined,
  signing: GatewaySignConfig,
  fetcher: typeof fetch = fetch,
): Promise<AudioMatchTrack[]> {
  const slice = pcmBuffer.length > KG_SLICE_BYTES
    ? pcmBuffer.subarray(pcmBuffer.length - KG_SLICE_BYTES)
    : pcmBuffer;
  const target = buildServiceUrl(kgBaseUrl, "audio/match");
  target.search = new URLSearchParams({ t: String(Date.now()) }).toString();

  const signed = signGatewayUrl("POST", target.href, slice, signing);
  const upstreamKey = process.env.MUSIC_PROXY_UPSTREAM_KEY;
  const body = await fetchJsonWithTimeout(
    signed.url,
    {
      method: "POST",
      body: new Uint8Array(slice),
      headers: {
        ...signed.headers,
        "content-type": "application/octet-stream",
        "x-apicache-bypass": "1",
        ...(upstreamKey ? { "x-key": upstreamKey } : {}),
      },
    },
    fetcher,
  );
  return mapKgMatchResponse(body);
}

export async function matchAudioPcm(input: {
  pcmBase64: string;
  mode?: AudioMatchMode;
  fetcher?: typeof fetch;
}): Promise<AudioMatchResult> {
  const rawBase64 = typeof input.pcmBase64 === "string" ? input.pcmBase64.trim() : "";
  if (!rawBase64) {
    throw new AudioMatchError(400, "缺少音频采样数据");
  }
  let pcmBuffer: Buffer;
  try {
    pcmBuffer = Buffer.from(rawBase64, "base64");
  } catch {
    throw new AudioMatchError(400, "音频采样数据编码无效");
  }
  if (pcmBuffer.length < MIN_PCM_BYTES) {
    throw new AudioMatchError(400, "录音时长过短，请至少录制 1 秒");
  }
  if (pcmBuffer.length > MAX_PCM_BYTES) {
    throw new AudioMatchError(400, "音频采样数据超出 12 秒上限");
  }

  const mode: AudioMatchMode = input.mode === "wy" || input.mode === "kg" ? input.mode : "dual";
  const { bootstrap } = await readAppConfig();
  const signing = bootstrap.gatewaySign;
  if (!signing?.secret) {
    throw new AudioMatchError(503, "网关签名未配置");
  }

  const runWy = mode === "wy" || mode === "dual";
  const runKg = mode === "kg" || mode === "dual";
  const fetcher = input.fetcher ?? fetch;

  const wyStatus: AudioMatchSourceStatus = { attempted: runWy, matched: false, count: 0 };
  const kgStatus: AudioMatchSourceStatus = { attempted: runKg, matched: false, count: 0 };

  let wyTracks: AudioMatchTrack[] = [];
  let kgTracks: AudioMatchTrack[] = [];

  await Promise.all([
    runWy
      ? matchWyUpstream(pcmBuffer, bootstrap.endpoints.wyBaseUrl, signing, fetcher)
          .then((list) => {
            wyTracks = list;
            wyStatus.count = list.length;
            wyStatus.matched = list.length > 0;
          })
          .catch((err) => {
            wyStatus.error = err instanceof Error ? err.message : "Y 识曲失败";
          })
      : Promise.resolve(),
    runKg
      ? matchKgUpstream(pcmBuffer, bootstrap.endpoints.kgBaseUrl, signing, fetcher)
          .then((list) => {
            kgTracks = list;
            kgStatus.count = list.length;
            kgStatus.matched = list.length > 0;
          })
          .catch((err) => {
            kgStatus.error = err instanceof Error ? err.message : "K 识曲失败";
          })
      : Promise.resolve(),
  ]);

  const { primary, candidates } = mergeAudioMatchCandidates(wyTracks, kgTracks);
  return {
    primary,
    candidates,
    sources: {
      wy: wyStatus,
      kg: kgStatus,
    },
  };
}
