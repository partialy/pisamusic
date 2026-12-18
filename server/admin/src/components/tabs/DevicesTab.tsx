import { DatabaseOutlined, CopyOutlined } from "@ant-design/icons";
import { useRowContextMenu, menuDivider, copyRowValue } from "../../hooks/useRowContextMenu";
import { useOpenRawRecord } from "../rawRecord/RawRecordProvider";
import { useEffect, useState } from "react";
import {
  Button,
  Input,
  Popconfirm,
  Segmented,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  DownloadOutlined,
  EyeOutlined,
  LaptopOutlined,
  LockOutlined,
  MessageOutlined,
  MobileOutlined,
  ReloadOutlined,
  SearchOutlined,
  UnlockOutlined,
} from "@ant-design/icons";
import type {
  DesktopDeviceInfo,
  DeviceFilter,
  DeviceInfo,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";
import DeviceLockModal from "../modals/DeviceLockModal";
import DeviceExportModal from "../modals/DeviceExportModal";
import type { DirectMessageTarget } from "../user/DirectMessageDrawer";

const { Text } = Typography;

type Props = {
  deviceMode: "android" | "desktop";
  devices: Array<DeviceInfo | DesktopDeviceInfo>;
  totalDevices: number;
  deviceOffset: number;
  deviceLimit: number;
  deviceFilter: DeviceFilter;
  deviceLoading: boolean;
  themeColor: string;
  onModeChange: (mode: "android" | "desktop") => void;
  onFilterChange: (filter: DeviceFilter) => void;
  onPageChange: (offset: number) => void;
  onRefreshDevices: () => void;
  onSelectDevice: (device: DeviceInfo | DesktopDeviceInfo | null) => void;
  onLockDevice: (id: string, locked: boolean, lockEndTime?: number | null) => void | Promise<void>;
  onDeleteDevice: (id: string) => void | Promise<void>;
  onMessage: (target: DirectMessageTarget) => void;
};

function isDesktopDevice(
  device: DeviceInfo | DesktopDeviceInfo,
): device is DesktopDeviceInfo {
  return "hostname" in device;
}

export default function DevicesTab({
  deviceMode,
  devices,
  totalDevices,
  deviceOffset,
  deviceLimit,
  deviceFilter,
  deviceLoading,
  onModeChange,
  onFilterChange,
  onPageChange,
  onRefreshDevices,
  onSelectDevice,
  onLockDevice,
  onDeleteDevice,
  onMessage,
}: Props) {
  const [localSearch, setLocalSearch] = useState(deviceFilter.search ?? "");
  const [localLockedFilter, setLocalLockedFilter] = useState<string>(
    deviceFilter.locked === true
      ? "locked"
      : deviceFilter.locked === false
        ? "unlocked"
        : "all",
  );
  const [localBrand, setLocalBrand] = useState(
    deviceMode === "desktop"
      ? (deviceFilter.platform ?? "")
      : (deviceFilter.brand ?? ""),
  );
  const [lockingDevice, setLockingDevice] = useState<DeviceInfo | DesktopDeviceInfo | null>(null);
  const [exportingDevice, setExportingDevice] = useState<DeviceInfo | DesktopDeviceInfo | null>(null);

  useEffect(() => {
    setLocalSearch(deviceFilter.search ?? "");
    setLocalBrand(
      deviceMode === "desktop"
        ? (deviceFilter.platform ?? "")
        : (deviceFilter.brand ?? ""),
    );
    setLocalLockedFilter(
      deviceFilter.locked === true
        ? "locked"
        : deviceFilter.locked === false
          ? "unlocked"
          : "all",
    );
  }, [deviceFilter, deviceMode]);

  const applyFilter = (overrides?: {
    search?: string;
    brand?: string;
    lockedFilter?: string;
  }) => {
    const searchVal = (overrides?.search ?? localSearch).trim();
    const brandVal = (overrides?.brand ?? localBrand).trim();
    const lockedVal = overrides?.lockedFilter ?? localLockedFilter;

    const nextFilter: DeviceFilter = {};
    if (searchVal) nextFilter.search = searchVal;
    if (brandVal) {
      if (deviceMode === "desktop") nextFilter.platform = brandVal;
      else nextFilter.brand = brandVal;
    }
    if (lockedVal === "locked") nextFilter.locked = true;
    if (lockedVal === "unlocked") nextFilter.locked = false;
    onFilterChange(nextFilter);
  };

  const handleResetFilter = () => {
    setLocalSearch("");
    setLocalBrand("");
    setLocalLockedFilter("all");
    onFilterChange({});
  };

  const hasCustomFilter = Boolean(
    deviceFilter.search ||
      deviceFilter.brand ||
      deviceFilter.platform ||
      deviceFilter.locked !== undefined,
  );

  const openRaw=useOpenRawRecord();
  const context=useRowContextMenu(devices,`devices:${deviceMode}:${deviceOffset}:${deviceLimit}:${JSON.stringify(deviceFilter)}`,deviceLoading,(record)=>{
    const desktop=isDesktopDevice(record);
    const label=isDesktopDevice(record)?record.deviceName||record.hostname||record.id:record.deviceName||`${record.brand} ${record.model}`.trim()||record.id;
    return [
      {key:"detail",label:"设备详情",icon:<EyeOutlined/>,run:()=>onSelectDevice(record)},
      {key:"export",label:"导出设备信息",icon:<DownloadOutlined/>,run:()=>setExportingDevice(record)},
      {key:"message",label:"发送私信",icon:<MessageOutlined/>,run:()=>onMessage({kind:desktop?"desktop_device":"android_device",id:record.id,label})},
      {key:"lock",label:record.locked?"解除设备封禁":"封禁设备",icon:record.locked?<UnlockOutlined/>:<LockOutlined/>,run:()=>{
        if(!record.locked){setLockingDevice(record);return;}
        context.modal.confirm({title:"确认解除封禁？",content:"解封后该设备将恢复正常访问权限。",okText:"确认解封",cancelText:"取消",onOk:()=>onLockDevice(record.id,false,null)});
      }},
      menuDivider("raw-separator"),
      {key:"raw",label:"原始数据",icon:<DatabaseOutlined/>,run:()=>openRaw({entity:desktop?"desktop-device":"android-device",id:record.id})},
      {key:"copy-id",label:"复制设备 ID",icon:<CopyOutlined/>,run:()=>copyRowValue(record.id)},
      {key:"copy-fingerprint",label:"复制设备指纹",icon:<CopyOutlined/>,disabled:!record.fingerprint,run:()=>copyRowValue(record.fingerprint)},
      menuDivider("danger-separator"),
      {key:"delete",label:"删除设备记录",icon:<DeleteOutlined/>,danger:true,run:()=>{context.modal.confirm({title:"确认删除该设备记录？",content:"删除后该设备所有记录将被永久移除，无法恢复。",okText:"确定删除",cancelText:"取消",okButtonProps:{danger:true},onOk:()=>onDeleteDevice(record.id)});}}
    ];
  });
  useEffect(()=>{setLockingDevice(null);setExportingDevice(null);},[deviceMode]);
  const columns: ColumnsType<DeviceInfo | DesktopDeviceInfo> = [
    {
      title: "设备",
      key: "device",
      width: 264,
      render: (_, record) => {
        const desktop = isDesktopDevice(record);
        const title = desktop
          ? record.deviceName || record.hostname || "未知设备"
          : `${record.brand} ${record.model}`.trim() || "未知设备";
        const subtitle = desktop ? record.hostname : record.deviceName;
        return (
          <div className="min-w-0">
            <Text strong ellipsis className="block max-w-[228px]" title={title}>
              {title}
            </Text>
            {subtitle ? (
              <Text type="secondary" className="block text-xs truncate max-w-[228px]" title={subtitle}>
                {subtitle}
              </Text>
            ) : null}
            <Tooltip title={record.id}>
              <span className="pisa-mono pisa-text-tertiary block truncate max-w-[228px]">
                {record.id}
              </span>
            </Tooltip>
          </div>
        );
      },
    },
    {
      title: "系统 / 架构",
      key: "system",
      width: 176,
      render: (_, record) => {
        const desktop = isDesktopDevice(record);
        if (desktop) {
          return (
            <div className="min-w-0">
              <Space size={4} wrap>
                <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                  {record.platform}
                </Tag>
                <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>
                  {record.arch}
                </Tag>
              </Space>
              <div
                className="mt-1 text-xs pisa-text-secondary truncate"
                title={`${record.osName} ${record.osVersion}`}
              >
                {record.osName} {record.osVersion}
              </div>
            </div>
          );
        }
        return (
          <div className="flex flex-wrap items-center gap-1.5">
            <Tag color="green" style={{ marginInlineEnd: 0 }}>
              Android {record.osVersion}
            </Tag>
            <span className="pisa-mono pisa-text-tertiary">SDK {record.sdkVersion}</span>
          </div>
        );
      },
    },
    {
      title: "客户端版本",
      dataIndex: "appVersion",
      key: "appVersion",
      width: 116,
      align: "center",
      render: (ver: string) => (
        <Tag color="cyan" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
          v{ver}
        </Tag>
      ),
    },
    {
      title: "封禁状态",
      key: "lockStatus",
      width: 96,
      align: "center",
      render: (_, record) => {
        if (!record.locked) {
          return (
            <Tag color="success" style={{ marginInlineEnd: 0 }}>
              正常
            </Tag>
          );
        }
        if (record.lockEndTime === null) {
          return (
            <Tag color="error" style={{ marginInlineEnd: 0 }}>
              永久封禁
            </Tag>
          );
        }
        if (record.lockEndTime <= Date.now()) {
          return (
            <Tag color="default" style={{ marginInlineEnd: 0 }}>
              封禁已过期
            </Tag>
          );
        }
        return (
          <Tooltip title={`封禁至 ${formatTimestamp(record.lockEndTime)}`}>
            <Tag color="warning" style={{ marginInlineEnd: 0 }}>
              临时封禁
            </Tag>
          </Tooltip>
        );
      },
    },
    {
      title: "最近活跃时间",
      dataIndex: "lastActiveAt",
      key: "lastActiveAt",
      width: 164,
      render: (ts: number) => (
        <span className="pisa-mono pisa-text-secondary">{formatTimestamp(ts)}</span>
      ),
    },
    {
      title: "首次上报时间",
      dataIndex: "firstSeenAt",
      key: "firstSeenAt",
      width: 164,
      render: (ts: number) => (
        <span className="pisa-mono pisa-text-tertiary">{formatTimestamp(ts)}</span>
      ),
    },
    {
      title: "最近 IP",
      dataIndex: "lastSeenIp",
      key: "lastSeenIp",
      width: 140,
      render: (ip: string | null) =>
        ip ? (
          <span className="pisa-mono pisa-text-secondary">{ip}</span>
        ) : (
          <span className="pisa-text-tertiary">-</span>
        ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 172,
      align: "right",
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="设备详情">
            <Button
              type="link"
              size="small"
              aria-label="设备详情"
              icon={<EyeOutlined />}
              onClick={() => onSelectDevice(record)}
            />
          </Tooltip>

          <Tooltip title="导出设备信息">
            <Button
              type="link"
              size="small"
              aria-label="导出设备信息"
              icon={<DownloadOutlined />}
              onClick={() => setExportingDevice(record)}
            />
          </Tooltip>

          <Tooltip title="发送私信">
            <Button
              type="link"
              size="small"
              aria-label="发送私信"
              icon={<MessageOutlined />}
              onClick={() => {
                const desktop = isDesktopDevice(record);
                const label = desktop
                  ? record.deviceName || record.hostname || record.id
                  : record.deviceName || `${record.brand} ${record.model}`.trim() || record.id;
                onMessage({
                  kind: desktop ? "desktop_device" : "android_device",
                  id: record.id,
                  label,
                });
              }}
            />
          </Tooltip>

          {record.locked ? (
            <Tooltip title="解除设备封禁">
              <Popconfirm
                title="确认解除封禁？"
                description="解封后该设备将恢复正常访问权限。"
                onConfirm={() => onLockDevice(record.id, false, null)}
                okText="确认解封"
                cancelText="取消"
              >
                <Button
                  type="link"
                  size="small"
                  aria-label="解除设备封禁"
                  icon={<UnlockOutlined />}
                  style={{ color: "var(--pisa-page-success)" }}
                />
              </Popconfirm>
            </Tooltip>
          ) : (
            <Tooltip title="封禁设备">
              <Button
                type="link"
                danger
                size="small"
                aria-label="封禁设备"
                icon={<LockOutlined />}
                onClick={() => setLockingDevice(record)}
              />
            </Tooltip>
          )}

          <Tooltip title="删除设备记录">
            <Popconfirm
              title="确认删除该设备记录？"
              description="删除后该设备所有记录将被永久移除，无法恢复。"
              onConfirm={() => onDeleteDevice(record.id)}
              okText="确定删除"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button
                type="link"
                danger
                size="small"
                aria-label="删除设备记录"
                icon={<DeleteOutlined />}
              />
            </Popconfirm>
          </Tooltip>
        </Space>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">设备管理</h1>
            <Tag style={{ marginInlineEnd: 0 }}>账号治理</Tag>
          </div>
          <p className="pisa-page-desc">
            查看 Android 与 PC 桌面端设备上报记录、关联账户、设备留言与封禁状态；切标签自动保留筛选与分页
          </p>
        </div>

        <div className="pisa-page-actions">
          <Segmented
            aria-label="设备端切换"
            options={[
              {
                label: "Android 设备",
                value: "android",
                icon: <MobileOutlined />,
              },
              {
                label: "PC 桌面端",
                value: "desktop",
                icon: <LaptopOutlined />,
              },
            ]}
            value={deviceMode}
            onChange={(val) => onModeChange(val as "android" | "desktop")}
          />
          <Button
            icon={<ReloadOutlined />}
            onClick={onRefreshDevices}
            loading={deviceLoading}
          >
            刷新
          </Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Input
                placeholder={
                  deviceMode === "desktop"
                    ? "搜索设备名、主机名、系统、ID"
                    : "搜索品牌、型号、设备名、ID"
                }
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={localSearch}
                onChange={(e) => setLocalSearch(e.target.value)}
                onPressEnter={() => applyFilter()}
                allowClear
                onClear={() => applyFilter({ search: "" })}
                style={{ width: 256 }}
              />

              <Select
                aria-label="封禁状态"
                value={localLockedFilter}
                onChange={(val) => {
                  setLocalLockedFilter(val);
                  applyFilter({ lockedFilter: val });
                }}
                style={{ width: 120 }}
                options={[
                  { label: "全部状态", value: "all" },
                  { label: "正常", value: "unlocked" },
                  { label: "已封禁", value: "locked" },
                ]}
              />

              <Input
                placeholder={
                  deviceMode === "desktop"
                    ? "平台 (win32 / darwin / linux)"
                    : "品牌 (Xiaomi / Huawei / ...)"
                }
                value={localBrand}
                onChange={(e) => setLocalBrand(e.target.value)}
                onPressEnter={() => applyFilter()}
                allowClear
                onClear={() => applyFilter({ brand: "" })}
                style={{ width: 212 }}
              />

              <Button type="primary" onClick={() => applyFilter()}>
                查询
              </Button>
              {hasCustomFilter ? (
                <Button onClick={handleResetFilter}>重置</Button>
              ) : null}
            </div>

            <div className="pisa-toolbar-extra">
              <span className="text-xs pisa-text-tertiary">共 {totalDevices} 台设备</span>
            </div>
          </div>

          {context.contextHolder}{context.menu}
          <Table<DeviceInfo | DesktopDeviceInfo>
            onRow={context.onRow}
            rowKey="id"
            columns={columns}
            dataSource={devices}
            loading={deviceLoading}
            size="middle"
            scroll={{ x: 1320 }}
            bordered
            pagination={{
              current: Math.floor(deviceOffset / deviceLimit) + 1,
              pageSize: deviceLimit,
              total: totalDevices,
              showTotal: (total) => `共 ${total} 台设备`,
              showQuickJumper: true,
              onChange: (page) => onPageChange((page - 1) * deviceLimit),
            }}
          />
        </div>
      </section>


      <DeviceLockModal
        device={lockingDevice}
        onClose={() => setLockingDevice(null)}
        onLock={onLockDevice}
      />

      {exportingDevice ? (
        <DeviceExportModal
          open
          kind={isDesktopDevice(exportingDevice) ? "desktop" : "android"}
          deviceId={exportingDevice.id}
          deviceLabel={
            isDesktopDevice(exportingDevice)
              ? exportingDevice.deviceName || exportingDevice.hostname
              : `${exportingDevice.brand} ${exportingDevice.model}`.trim() || exportingDevice.deviceName
          }
          onClose={() => setExportingDevice(null)}
        />
      ) : null}
    </div>
  );
}
