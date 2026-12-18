import { useEffect, useState } from "react";
import { Button, Slider, Tooltip, Typography } from "antd";
import { CloseOutlined, PauseCircleOutlined, PlayCircleOutlined, ReloadOutlined } from "@ant-design/icons";
import { useCloudMusicPlayer } from "../../state/CloudMusicPlayerContext";
import { DEFAULT_MUSIC_COVER_URL, handleMusicCoverError } from "../../utils/songCover";

function formatTime(seconds: number) {
  const total = Math.floor(seconds);
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, "0")}`;
}

function PlaybackProgress({ audioUrl }: { audioUrl: string }) {
  const { audioRef, reportAudioError, updatePlaying } = useCloudMusicPlayer();
  const [position, setPosition] = useState(0);
  const [duration, setDuration] = useState(0);
  const [draft, setDraft] = useState<number>();
  useEffect(() => {
    const audio = audioRef.current;
    if (!audio) return;
    let current = true;
    void audio.play().catch((error: unknown) => {
      if (current && !(error instanceof DOMException && ["AbortError", "NotAllowedError"].includes(error.name))) {
        reportAudioError();
      }
    });
    return () => { current = false; };
  }, [audioRef, audioUrl, reportAudioError]);

  function seek(value: number) {
    const audio = audioRef.current;
    if (audio && duration > 0) {
      audio.currentTime = Math.min(duration, value);
      setPosition(audio.currentTime);
    }
    setDraft(undefined);
  }

  return <>
    <audio
      ref={audioRef} src={audioUrl} preload="metadata"
      onDurationChange={event => {
        const value = event.currentTarget.duration;
        setDuration(Number.isFinite(value) && value > 0 ? value : 0);
      }}
      onTimeUpdate={event => setPosition(event.currentTarget.currentTime)}
      onPlay={() => updatePlaying(true)} onPause={() => updatePlaying(false)}
      onEnded={() => updatePlaying(false)} onError={reportAudioError}
    />
    <div className="flex items-center gap-2">
      <Slider className="min-w-0 flex-1" range={false} min={0} max={duration || 1} step={0.1}
        value={draft ?? position} disabled={!duration} tooltip={{ formatter: value => formatTime(value ?? 0) }}
        ariaLabelForHandle="试听播放进度" onChange={setDraft} onChangeComplete={seek} />
      <Typography.Text type="secondary" className="shrink-0 text-xs tabular-nums">{formatTime(draft ?? position)} / {formatTime(duration)}</Typography.Text>
    </div>
  </>;
}

export default function CloudMusicMiniPlayer() {
  const { track, audioUrl, loading, playing, error, toggle, retry, stop } = useCloudMusicPlayer();
  if (!track) return null;
  const playLabel = error ? "重试试听" : playing ? "暂停试听" : "播放试听";
  return (
    <section aria-label="网盘音乐播放器" className="pointer-events-auto w-80 max-w-full rounded-xl border p-3 shadow-lg"
      style={{ background: "var(--pisa-page-surface)", borderColor: "var(--pisa-page-line)" }}>
      <div className="flex min-w-0 items-center gap-2">
        <img
          src={track.coverUrl || DEFAULT_MUSIC_COVER_URL}
          alt={track.title || "音乐封面"}
          className="h-10 w-10 shrink-0 rounded-md object-cover border border-[var(--pisa-page-line)]"
          onError={handleMusicCoverError}
        />
        <div className="min-w-0 flex-1">
          <Typography.Text strong ellipsis title={track.title} className="block">{track.title || "未命名"}</Typography.Text>
          {track.artist && <Typography.Text ellipsis type="secondary" className="block text-xs">{track.artist}</Typography.Text>}
        </div>
        <Tooltip title={playLabel}>
          <Button type="text" size="small" aria-label={playLabel} loading={loading}
            disabled={!audioUrl && !error && !loading}
            icon={error ? <ReloadOutlined /> : playing ? <PauseCircleOutlined /> : <PlayCircleOutlined />}
            onClick={error ? retry : toggle} />
        </Tooltip>
        <Tooltip title="关闭播放器">
          <Button type="text" size="small" aria-label="关闭播放器" icon={<CloseOutlined />} onClick={() => stop()} />
        </Tooltip>
      </div>
      {audioUrl && <PlaybackProgress key={audioUrl} audioUrl={audioUrl} />}
      {error && <Typography.Text role="alert" type="danger" className="block text-xs">{error}</Typography.Text>}
    </section>
  );
}
