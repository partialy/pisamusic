import { Button, Space, Tag } from "antd";
import { useOpenDetail } from "../detail/detailContext";
import type { FileRecordInfo } from "../../types/config";

export default function FileAvatarOwner({ file, onNavigate }: { file: FileRecordInfo; onNavigate?: () => void }) {
  const openDetail = useOpenDetail();
  if (file.usageType === "im-attachment") {
    const ownerId = file.fileOwner?.id || file.ownerUserId || "";
    if (!ownerId) return "—";
    const ownerName = file.fileOwner?.name || ownerId;
    return <Button type="link" size="small" className="!px-0" onClick={() => {
      onNavigate?.();
      openDetail({ type: "user", id: ownerId });
    }}>{ownerName}</Button>;
  }
  if (file.usageType !== "account-avatar") return "—";
  if (file.defaultAvatar) return "系统默认头像";
  const owner = file.avatarOwner;
  if (!owner) return "无可核实的关联用户";
  return <Space size={4} wrap>
    <Button type="link" size="small" className="!px-0" onClick={() => {
      onNavigate?.();
      openDetail({ type: "user", id: owner.id });
    }}>{owner.name || owner.id}</Button>
    <Tag color={owner.current ? "success" : "default"}>{owner.current ? "当前使用" : "历史头像"}</Tag>
  </Space>;
}
