import {useOpenDetail} from "../components/detail/detailContext";
import { useCallback, useEffect, useRef, useState } from "react";
import { message } from "antd";
import type {
  DesktopDeviceInfo,
  DeviceFilter,
  DeviceInfo,
} from "../types/config";
import {
  deleteDesktopDevice,
  deleteDevice,
  fetchDesktopDevices,
  fetchDevices,
  lockDesktopDevice,
  lockDevice,
} from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import DevicesTab from "../components/tabs/DevicesTab";
import DirectMessageDrawer, {
  type DirectMessageTarget,
} from "../components/user/DirectMessageDrawer";

type DevicesTabState = {
  deviceMode: "android" | "desktop";
  deviceFilter: DeviceFilter;
  deviceOffset: number;
};


export default function DevicesPage() {
  const { themeColor, registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<DevicesTabState>("devices");

  const [deviceMode, setDeviceMode] = useState<"android" | "desktop">(
    () => savedState?.deviceMode ?? "android",
  );
  const [devices, setDevices] = useState<Array<DeviceInfo | DesktopDeviceInfo>>([]);
  const [deviceTotal, setDeviceTotal] = useState(0);
  const [deviceOffset, setDeviceOffset] = useState<number>(() => savedState?.deviceOffset ?? 0);
  const [deviceLimit] = useState(20);
  const [deviceFilter, setDeviceFilter] = useState<DeviceFilter>(
    () => savedState?.deviceFilter ?? {},
  );
  const [deviceLoading, setDeviceLoading] = useState(false);
  const activeMode=useRef(deviceMode);
  const requestId=useRef(0);
  const activeLoad=useRef<()=>Promise<void>>(async()=>{});
  const openDetail=useOpenDetail();
  const [messageTarget, setMessageTarget] = useState<DirectMessageTarget | null>(null);

  useEffect(() => {
    setTabState<DevicesTabState>("devices", {
      deviceMode,
      deviceFilter,
      deviceOffset,
    });
  }, [deviceFilter, deviceMode, deviceOffset, setTabState]);

  const loadDevices = useCallback(async () => {
    const seq=++requestId.current;
    setDeviceLoading(true);
    try {
      const fetcher = deviceMode === "desktop" ? fetchDesktopDevices : fetchDevices;
      const result = await fetcher({ ...deviceFilter, offset: deviceOffset, limit: deviceLimit });
      if(seq!==requestId.current||activeMode.current!==deviceMode)return;
      setDevices(result.list);
      setDeviceTotal(result.total);
    } catch (e) {
      if(seq===requestId.current)void message.error(e instanceof Error ? e.message : "加载设备列表失败");
    } finally {
      if(seq===requestId.current)setDeviceLoading(false);
    }
  }, [deviceFilter, deviceOffset, deviceLimit, deviceMode]);

  activeLoad.current=loadDevices;
  useEffect(()=>()=>{requestId.current++;},[]);
  useEffect(() => {
    registerPageActions({ refresh: loadDevices });
    return () => registerPageActions(null);
  }, [loadDevices, registerPageActions]);

  useEffect(() => {
    void loadDevices();
  }, [loadDevices]);

  const handleFilterChange = (filter: DeviceFilter) => {
    setDeviceFilter(filter);
    setDeviceOffset(0);
  };

  const handleDevicePageChange = (offset: number) => {
    setDeviceOffset(Math.max(0, offset));
  };

  const handleDeviceModeChange = (mode: "android" | "desktop") => {
    if(mode===activeMode.current)return;
    activeMode.current=mode;
    requestId.current++;
    setDevices([]);setDeviceTotal(0);setDeviceLoading(true);
    setDeviceMode(mode);
    setDeviceFilter({});
    setDeviceOffset(0);
  };

  const handleSelectDevice=(device:DeviceInfo|DesktopDeviceInfo|null)=>{if(device)openDetail({type:"device",id:device.id,kind:"hostname" in device?"desktop":"android"})};

  const handleLockDevice = async (id: string, locked: boolean, lockEndTime?: number | null) => {
    try {
      const updated =
        deviceMode === "desktop"
          ? await lockDesktopDevice(id, locked, lockEndTime)
          : await lockDevice(id, locked, lockEndTime);
      if(activeMode.current===deviceMode)setDevices((prev) => prev.map((d) => (d.id === id ? updated : d)));
      void message.success(locked ? "设备已封禁" : "已解除设备封禁");
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "操作失败");
    }
  };

  const handleDeleteDevice = async (id: string) => {
    try {
      if (deviceMode === "desktop") await deleteDesktopDevice(id);
      else await deleteDevice(id);
        void message.success("设备记录已删除");
      if(activeMode.current===deviceMode)await activeLoad.current();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "删除失败");
    }
  };

  return (
    <>
      <DevicesTab
        deviceMode={deviceMode}
        devices={devices}
        totalDevices={deviceTotal}
        deviceOffset={deviceOffset}
        deviceLimit={deviceLimit}
        deviceFilter={deviceFilter}
        deviceLoading={deviceLoading}
        themeColor={themeColor}
        onModeChange={handleDeviceModeChange}
        onFilterChange={handleFilterChange}
        onPageChange={handleDevicePageChange}
        onRefreshDevices={() => void loadDevices()}
        onSelectDevice={handleSelectDevice}
        onLockDevice={handleLockDevice}
        onDeleteDevice={handleDeleteDevice}
        onMessage={setMessageTarget}
      />

      <DirectMessageDrawer
        target={messageTarget}
        onClose={() => setMessageTarget(null)}
      />
    </>
  );
}
