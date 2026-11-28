import { useEffect, useState } from "react";
import { User } from "lucide-react";

export default function DesktopAvatar({ avatarUrl, name, size }: { avatarUrl?: string; name?: string; size: number }) {
  const [failed, setFailed] = useState(false);
  useEffect(() => { setFailed(false); }, [avatarUrl]);
  const initial = name?.trim().slice(0, 1).toUpperCase();
  return (
    <div className="flex shrink-0 items-center justify-center overflow-hidden rounded-full bg-[var(--yixi-surface-subtle)] text-[var(--yixi-text-secondary)]" style={{ width: size, height: size }}>
      {avatarUrl?.trim() && !failed
        ? <img src={avatarUrl} alt={name || "用户头像"} onError={() => setFailed(true)} className="h-full w-full object-cover" />
        : initial ? <span className="font-semibold" style={{ fontSize: Math.max(12, Math.round(size * 0.42)) }}>{initial}</span>
        : <User size={Math.round(size * 0.48)} />}
    </div>
  );
}
