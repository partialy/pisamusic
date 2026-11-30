export interface KWSearchResponse {
    msg: string;
    data: Array<KWSong>;
}
export interface KWSong {
  cover?: string;
    album: string;
    album_id: number | null;
    artist: string;
    duration: number;
    name: string;
    id: number;
    quality: KWQuality;
}
export interface KWQuality {
    hires?: { size: string };
    lossless?: Lossless;
    exhigh?: Exhigh;
    standard?: Standard;
}
interface Lossless {
    size: string;
}
interface Exhigh {
    size: string;
}
interface Standard {
    size: string;
}
export {};
