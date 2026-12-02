import { Alert, Button, Descriptions, Modal, Space, Tag, Typography } from "antd";
import { ExclamationCircleOutlined } from "@ant-design/icons";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type { AdminOnlineRoomListItem } from "../../api/listenTogetherAdmin";

const { Text } = Typography;

type Props = {
  open: boolean;
  room: AdminOnlineRoomListItem | null;
  loading: boolean;
  onConfirm: (recordId: string) => Promise<void>;
  onCancel: () => void;
};

export default function DissolveRoomModal({
  open,
  room,
  loading,
  onConfirm,
  onCancel,
}: Props) {
  if (!room) return null;

  const handleConfirm = async () => {
    await onConfirm(room.recordId);
  };

  return (
    <Modal
      centered
      width={MODAL_WIDTH.md}
      title={
        <ModalTitle
          icon={
            <ExclamationCircleOutlined
              style={{ color: "var(--pisa-page-danger)" }}
            />
          }
          title="确认安全解散该一起听房间？"
        />
      }
      open={open}
      onCancel={loading ? undefined : onCancel}
      closable={!loading}
      maskClosable={!loading}
      keyboard={!loading}
      footer={[
        <Button key="cancel" disabled={loading} onClick={onCancel}>
          取消
        </Button>,
        <Button
          key="confirm"
          type="primary"
          danger
          loading={loading}
          onClick={() => void handleConfirm()}
        >
          确认解散房间
        </Button>,
      ]}
      destroyOnClose
    >
      <div className="space-y-4 pt-2">
        <Alert
          type="warning"
          showIcon
          message="解散操作不可撤销"
          description="系统将立即向房间内所有在线成员发送房间已解散通知，清理在房成员状态与重连宽限期，并将该房间归档标记为「管理员安全解散」。"
        />

        <Descriptions bordered size="small" column={1}>
          <Descriptions.Item label="房间名称">
            <Text strong>{room.roomName}</Text>
          </Descriptions.Item>
          <Descriptions.Item label="房间号">
            <Text copyable={{ text: room.roomId }} className="pisa-mono">
              {room.roomId}
            </Text>
          </Descriptions.Item>
          <Descriptions.Item label="房主用户">
            <span>{room.host.nickname || room.host.username || "匿名"}</span>
            <Text type="secondary" className="ml-1.5 pisa-mono">
              ({room.host.userId})
            </Text>
          </Descriptions.Item>
          <Descriptions.Item label="当前在房人数">
            <span className="pisa-mono">
              在线 <b>{room.onlinePeople}</b> 人 / 当前入房{" "}
              <b>{room.currentPeople}</b> 人（上限 {room.maxPeople} 人）
            </span>
          </Descriptions.Item>
          <Descriptions.Item label="当前播放曲目">
            {room.song ? (
              <Space>
                <span>
                  {room.song.name} - {room.song.singer}
                </span>
                <Tag
                  color="geekblue"
                  className="pisa-mono"
                  style={{ marginInlineEnd: 0 }}
                >
                  {room.song.source.toUpperCase()}
                </Tag>
              </Space>
            ) : (
              <Text type="secondary">无播放歌曲</Text>
            )}
          </Descriptions.Item>
        </Descriptions>
      </div>
    </Modal>
  );
}
