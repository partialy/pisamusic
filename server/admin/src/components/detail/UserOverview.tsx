import {Avatar,Descriptions,Space,Tag,Typography} from "antd";
import type {AdminUserDetail} from "../../types/config";
import {formatTimestamp} from "../../utils/date";
function formatDuration(ms?: number | null): string {
  if (!ms || ms <= 0) return "0 秒";
  const totalSeconds = Math.floor(ms / 1000);
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  if (hours > 0) {
    return `${hours} 小时 ${minutes} 分`;
  }
  if (minutes > 0) {
    return `${minutes} 分 ${seconds} 秒`;
  }
  return `${seconds} 秒`;
}

export default function UserOverview({user}:{user:AdminUserDetail}){const isVip=Boolean(user.vip);return <Space direction="vertical" style={{width:"100%"}}><Space><Avatar size={48} src={user.avatarUrl||user.avatar}>{user.username?.slice(0,1)}</Avatar><Typography.Title level={5} style={{margin:0}}>{user.nickname?.trim()||user.username}</Typography.Title></Space><Descriptions
          bordered
          size="small"
          column={{ xxl: 4, xl: 4, lg: 2, md: 2, sm: 1, xs: 1 }}
          className="rounded-xl overflow-hidden"
        >
          <Descriptions.Item label="昵称">{user.nickname?.trim() || user.username || "-"}</Descriptions.Item>
          <Descriptions.Item label="账号状态">{user.accountStatus==="banned"?<Tag color="red">已封禁{user.banExpiresAt?"至 "+formatTimestamp(user.banExpiresAt):"（永久）"}</Tag>:<Tag color="green">正常</Tag>}</Descriptions.Item>
          <Descriptions.Item label="登录名">{user.username || "-"}</Descriptions.Item>
          <Descriptions.Item label="邮箱">{user.email || "-"}</Descriptions.Item>
          <Descriptions.Item label="同步版本">
            <Space size={4}>
              <Tag color="cyan">v{user.syncVersion}</Tag>
              <Tag color="default">日志下限 v{user.syncLogFloor ?? 0}</Tag>
            </Space>
          </Descriptions.Item>
          <Descriptions.Item label="VIP 状态">
            {isVip ? (
              <Tag color="gold">
                VIP (至 {formatTimestamp(user.vipExpiresAt)})
              </Tag>
            ) : (
              <Tag color="default">未开通</Tag>
            )}
          </Descriptions.Item>
          <Descriptions.Item label="注册时间">
            {formatTimestamp(user.createdAt)}
          </Descriptions.Item>
          <Descriptions.Item label="最近主动登录">{user.lastInteractiveLoginAt?formatTimestamp(user.lastInteractiveLoginAt):"暂无保留期内记录"}</Descriptions.Item>
          <Descriptions.Item label="最近认证活动">
            {user.lastLoginAt ? formatTimestamp(user.lastLoginAt) : "-"}
          </Descriptions.Item>
          <Descriptions.Item label="资料更新">
            {formatTimestamp(user.updatedAt)}
          </Descriptions.Item>
          <Descriptions.Item label="累计听歌">
            <span className="font-mono pisa-text-primary">
              {formatDuration(user.stats.listeningTotalMs)}
            </span>
            <span className="pisa-text-tertiary text-xs ml-1">
              ({user.stats.listeningTracks ?? 0} 首)
            </span>
          </Descriptions.Item>
          <Descriptions.Item label="收藏歌曲">{user.stats.favoriteSongs}</Descriptions.Item>
          <Descriptions.Item label="收藏歌单">{user.stats.favoritePlaylists}</Descriptions.Item>
          <Descriptions.Item label="自建歌单">{user.stats.userPlaylists}</Descriptions.Item>
        </Descriptions></Space>;}
