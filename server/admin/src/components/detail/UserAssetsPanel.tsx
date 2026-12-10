import {useState} from "react";
import {Alert,Button,Segmented,Space,Table,Tabs,Tag,Typography} from "antd";
import type {ColumnsType} from "antd/es/table";
import type {AdminUserDetail,AdminUserLibraryItem,AdminUserLibraryKind,AdminUserLibraryStatus,AdminUserSyncLogFilter} from "../../types/config";
import {formatTimestamp} from "../../utils/date";
import {fetchAdminUserLibrary,fetchAdminUserSyncLogs} from "../../api/client";
import {useDetailQuery} from "./useDetailQuery";
import UserSyncLogsPanel from "../user/UserSyncLogsPanel";
const {Text}=Typography;
function sourceText(source: string): string {
  if (source === "kg") return "酷狗";
  if (source === "wy") return "网易";
  if (source === "kw") return "酷我";
  if (source === "cloud") return "云盘";
  if (source === "local") return "本地";
  if (source === "qq") return "QQ";
  if (source === "soda") return "汽水";
  if (source === "migu") return "咪咕";
  return source || "-";
}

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

function LibraryPanel({user,activeKind,playlistIdFilter,onInspectPlaylistTracks,onClearPlaylistFilter}:{user:AdminUserDetail;activeKind:AdminUserLibraryKind;playlistIdFilter?:string;onInspectPlaylistTracks:(id:string)=>void;onClearPlaylistFilter:()=>void}){
const [libraryStatus,setStatus]=useState<AdminUserLibraryStatus>("active");
const [offset,setOffset]=useState(0),[limit,setLimit]=useState(20);
const q=useDetailQuery(JSON.stringify([user.id,activeKind,playlistIdFilter,libraryStatus,offset,limit]),()=>fetchAdminUserLibrary(user.id,activeKind,offset,limit,{status:libraryStatus,playlistId:playlistIdFilter}));
  const libraryColumns: ColumnsType<AdminUserLibraryItem> = activeKind === "listeningHistory"
    ? [
        {
          title: "歌曲名称",
          dataIndex: "name",
          key: "name",
          ellipsis: true,
          render: (name: string) => (
            <Text strong className="pisa-text-primary">
              {name || "-"}
            </Text>
          ),
        },
        {
          title: "歌手 / 专辑",
          dataIndex: "subtitle",
          key: "subtitle",
          ellipsis: true,
          render: (sub: string) => <span className="pisa-text-secondary text-xs">{sub || "-"}</span>,
        },
        {
          title: "来源",
          dataIndex: "source",
          key: "source",
          width: 80,
          align: "center",
          render: (source: string) => <Tag color="blue">{sourceText(source)}</Tag>,
        },
        {
          title: "累计收听",
          key: "listened",
          width: 130,
          render: (_, item) => (
            <Text className="text-xs pisa-text-primary font-mono">
              {formatDuration(item.listenedMs)}
            </Text>
          ),
        },
        {
          title: "播放次数",
          key: "playCounts",
          width: 170,
          render: (_, item) => (
            <Space size={4}>
              <Tag color="cyan">播放 {item.playCount ?? 0}</Tag>
              <Tag color="green">完播 {item.completedCount ?? 0}</Tag>
            </Space>
          ),
        },
        {
          title: "最近收听",
          dataIndex: "lastListenedAt",
          key: "lastListenedAt",
          width: 160,
          render: (ts: number | undefined) => (
            <Text type="secondary" className="text-xs">
              {ts ? formatTimestamp(ts) : "-"}
            </Text>
          ),
        },
      ]
    : [
        {
          title: "名称",
          dataIndex: "name",
          key: "name",
          ellipsis: true,
          render: (name: string, item) => (
            <Space size={6}>
              <Text strong className={item.deleted ? "pisa-text-tertiary line-through" : "pisa-text-primary"}>
                {name || "-"}
              </Text>
              {item.deleted ? <Tag color="red">墓碑</Tag> : null}
            </Space>
          ),
        },
        {
          title: "来源",
          dataIndex: "source",
          key: "source",
          width: 78,
          align: "center",
          render: (source: string) => <Tag color="blue">{sourceText(source)}</Tag>,
        },
        {
          title: "ID / 键值",
          key: "idKey",
          width: 175,
          ellipsis: true,
          render: (_, item) => (
            <Text copyable={{ text: item.itemKey }} className="font-mono text-xs pisa-text-secondary">
              {item.itemId || item.itemKey}
            </Text>
          ),
        },
        {
          title: activeKind === "favoriteSongs" || activeKind === "playlistTracks" ? "歌手 / 专辑" : "描述 / 标签",
          dataIndex: "subtitle",
          key: "subtitle",
          ellipsis: true,
          render: (sub: string, item) => (
            <span className="pisa-text-secondary text-xs">
              {activeKind === "playlistTracks" && item.sortOrder != null ? `#${item.sortOrder} · ` : ""}
              {sub || "-"}
            </span>
          ),
        },
        {
          title: "版本 / 设备",
          key: "syncMeta",
          width: 145,
          ellipsis: true,
          render: (_, item) => (
            <div className="min-w-0">
              <Tag color="cyan" className="mr-1">v{item.serverVersion ?? "-"}</Tag>
              <div className="font-mono text-[11px] pisa-text-tertiary truncate">{item.lastDeviceId || "-"}</div>
            </div>
          ),
        },
        {
          title: "更新时间",
          dataIndex: "serverUpdatedAt",
          key: "serverUpdatedAt",
          width: 155,
          render: (ts: number) => (
            <Text type="secondary" className="text-xs">
              {formatTimestamp(ts)}
            </Text>
          ),
        },
        ...(activeKind === "userPlaylists"
          ? [
              {
                title: "操作",
                key: "playlistAction",
                width: 86,
                align: "center" as const,
                render: (_: unknown, item: AdminUserLibraryItem) => (
                  <Button
                    type="link"
                    size="small"
                    onClick={() => onInspectPlaylistTracks(item.itemId)}
                  >
                    查看曲目
                  </Button>
                ),
              },
            ]
          : []),
      ];

return <Space direction="vertical" style={{width:"100%"}}><Space wrap>{activeKind!=="listeningHistory"&&<Segmented value={libraryStatus} onChange={v=>{setStatus(v as AdminUserLibraryStatus);setOffset(0)}} options={[{label:"仅存活",value:"active"},{label:"仅墓碑",value:"deleted"},{label:"全部",value:"all"}]}/>} {playlistIdFilter&&<Tag closable onClose={()=>{onClearPlaylistFilter();setOffset(0)}}>歌单过滤：{playlistIdFilter}</Tag>}<Button onClick={q.refresh}>刷新</Button></Space>{q.error&&<Alert type="error" message={q.error}/>}<Table<AdminUserLibraryItem> rowKey="itemKey" columns={libraryColumns} dataSource={q.value?.list??[]} loading={q.loading} size="small" bordered scroll={{x:850}} pagination={{current:Math.floor(offset/limit)+1,pageSize:limit,total:q.value?.total??0,showSizeChanger:true,pageSizeOptions:[10,20,50,100],onChange:(page,size)=>{setOffset(size===limit?(page-1)*size:0);setLimit(size)}}}/></Space>;
}
function SyncPanel({id}:{id:string}){
 const [filter,setFilter]=useState<AdminUserSyncLogFilter>({}),[offset,setOffset]=useState(0),[limit,setLimit]=useState(20);
 const q=useDetailQuery(JSON.stringify([id,filter,offset,limit]),()=>fetchAdminUserSyncLogs(id,{...filter,offset,limit}));
 return <>{q.error&&<Alert type="error" message={q.error}/>}<UserSyncLogsPanel page={q.value??{list:[],total:0,offset,limit,hasMore:false,syncVersion:0,syncLogFloor:0}} loading={q.loading} filter={filter} onFilterChange={v=>{setFilter(v);setOffset(0)}} onPageChange={setOffset} onPageSizeChange={size=>{setLimit(size);setOffset(0)}} onRefresh={q.refresh}/></>;
}
export default function UserAssetsPanel({user}:{user:AdminUserDetail}){
const [tab,setTab]=useState("favoriteSongs"),[playlist,setPlaylist]=useState<string>();
const kinds: [AdminUserLibraryKind,string][]=[["favoriteSongs","收藏歌曲"],["favoritePlaylists","收藏歌单"],["userPlaylists","自建歌单"],["playlistTracks","歌单曲目"],["listeningHistory","听歌历史"]];
return <Tabs activeKey={tab} onChange={setTab} items={[...kinds.map(([kind,label])=>({key:kind,label,children:<LibraryPanel key={kind==="playlistTracks"?playlist??"all":kind} user={user} activeKind={kind} playlistIdFilter={kind==="playlistTracks"?playlist:undefined} onInspectPlaylistTracks={id=>{setPlaylist(id);setTab("playlistTracks")}} onClearPlaylistFilter={()=>setPlaylist(undefined)}/>})),{key:"syncLogs",label:"同步日志",children:<SyncPanel id={user.id}/>} ]}/>;
}
