import { Descriptions, Drawer, Space, Tag, Typography } from "antd";
import type { SongDownloadRecordItem } from "../../types/songDownloads";
import { formatDurationMs, resolveSongCoverUrl } from "../../utils/songCover";

const { Text } = Typography;

type Props = {
  record: SongDownloadRecordItem;
  onClose: () => void;
};

export default function SongDownloadRecordDetailDrawer({ record, onClose }: Props) {
  const coverSrc = resolveSongCoverUrl(record.coverUrl, 240);

  return (
    <Drawer open title="下载流水详情" onClose={onClose} width="min(100vw, 560px)">
      <div className="space-y-4">
        <div className="flex items-center gap-4 rounded-md bg-[var(--pisa-page-subtle)] p-3.5">
          {coverSrc ? (
            <img
              src={coverSrc}
              alt={record.songName}
              className="h-16 w-16 shrink-0 rounded-md object-cover"
            />
          ) : (
            <div className="flex h-16 w-16 shrink-0 items-center justify-center rounded-md text-xs pisa-text-secondary">
              无封面
            </div>
          )}
          <div className="min-w-0 flex-1 space-y-1">
            <div className="truncate text-base font-semibold pisa-text-primary">{record.songName || "未知歌曲"}</div>
            <div className="truncate text-xs pisa-text-secondary">
              {record.singer || "未知歌手"}
              {record.album ? ` · ${record.album}` : ""}
            </div>
            <Space size={6} wrap>
              <Tag>{record.source.toUpperCase()}</Tag>
              <Tag color="geekblue" className="font-mono">{record.qualityKey}</Tag>
              <Tag color={record.platform === "android" ? "green" : "blue"}>
                {record.platform === "android" ? "Android" : "PC"}
              </Tag>
            </Space>
          </div>
        </div>

        <Descriptions bordered size="small" column={1}>
          <Descriptions.Item label="歌曲 ID">
            <Text copyable className="font-mono text-xs">{record.songId}</Text>
          </Descriptions.Item>
          <Descriptions.Item label="歌曲时长">{formatDurationMs(record.durationMs)}</Descriptions.Item>
          <Descriptions.Item label="音源 / 音质">
            {record.source.toUpperCase()} / <span className="font-mono text-xs">{record.qualityKey}</span>
          </Descriptions.Item>
          <Descriptions.Item label="下载时间">
            {new Date(record.createdAt).toLocaleString("zh-CN")}
          </Descriptions.Item>

          <Descriptions.Item label="计费主体">
            <Space size={4}>
              <Tag color={record.subjectType === "user" ? "blue" : "purple"} className="!mr-0">
                {record.subjectType === "user" ? "账号配额" : "游客设备配额"}
              </Tag>
              <Text copyable className="font-mono text-xs">{record.subjectKey}</Text>
            </Space>
          </Descriptions.Item>
          <Descriptions.Item label="关联账号">
            {record.userId ? (
              <div className="space-y-0.5 text-xs">
                <div className="font-medium pisa-text-primary">{record.username || "-"}</div>
                {record.userEmail && <div className="pisa-text-secondary">{record.userEmail}</div>}
                <Text copyable className="pisa-mono break-all text-xs">{record.userId}</Text>
              </div>
            ) : (
              <span className="pisa-text-secondary">未登录（游客）</span>
            )}
          </Descriptions.Item>

          <Descriptions.Item label="关联设备">
            <div className="space-y-0.5 text-xs">
              <div className="font-medium pisa-text-primary">
                {record.deviceName || "未命名设备"}（{record.deviceKind === "android" ? "Android" : "PC"}）
              </div>
              <Text copyable className="pisa-mono break-all text-xs">{record.deviceId}</Text>
            </div>
          </Descriptions.Item>
          <Descriptions.Item label="请求 IP">
            <span className="font-mono text-xs">{record.clientIp || "-"}</span>
          </Descriptions.Item>

          <Descriptions.Item label="服务端批次 ID">
            <Text copyable className="font-mono text-xs">{record.batchId}</Text>
          </Descriptions.Item>
          <Descriptions.Item label="本批歌曲数">
            {record.batchItemCount} 首（日期 {record.downloadDay}）
          </Descriptions.Item>

          <Descriptions.Item label="客户端幂等 ID">
            <Text copyable className="font-mono text-xs">{record.clientBatchId || "-"}</Text>
          </Descriptions.Item>
          <Descriptions.Item label="记录 ID">
            <Text copyable className="font-mono text-xs">{record.id}</Text>
          </Descriptions.Item>
        </Descriptions>
      </div>
    </Drawer>
  );
}
