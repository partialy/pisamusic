import { useEffect, useState } from "react";
import { User } from "lucide-react";

type UserAvatarProps = {
  avatarUrl?: string;
  name?: string;
  size: number;
};

/** 通用圆形用户头像，支持远程图加载失败自动回退为昵称首字或访客图标。 */
export default function UserAvatar({ avatarUrl, name, size }: UserAvatarProps) {
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    setFailed(false);
  }, [avatarUrl]);

  const initial = (name ?? "").trim().slice(0, 1).toUpperCase();
  const hasImage = Boolean(avatarUrl && avatarUrl.trim()) && !failed;

  return (
    <div
      className="flex shrink-0 items-center justify-center overflow-hidden rounded-full bg-surface-secondary text-muted"
      style={{ width: `${size}px`, height: `${size}px` }}
    >
      {hasImage ? (
        <img
          src={avatarUrl}
          alt={name || "用户头像"}
          onError={() => setFailed(true)}
          className="h-full w-full object-cover"
        />
      ) : initial ? (
        <span
          className="font-semibold text-foreground select-none"
          style={{ fontSize: `${Math.max(12, Math.round(size * 0.42))}px` }}
        >
          {initial}
        </span>
      ) : (
        <User style={{ width: `${Math.round(size * 0.48)}px`, height: `${Math.round(size * 0.48)}px` }} />
      )}
    </div>
  );
}
