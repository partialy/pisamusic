import { Button, DatePicker, Input } from "antd";
import dayjs from "dayjs";
import { useAppBasicsEditor } from "../../hooks/useAppBasicsEditor";
import { BusinessPageLinkPicker } from "../../components/businessPages/BusinessPageLinkPicker";
import SystemSettingsPage, { SystemConfigPanel } from "../../components/system/SystemSettingsPage";

export default function SystemDiscoverPage() {
  const editor = useAppBasicsEditor("discover");
  const updateUrl = (url: string) => editor.change((previous) => ({ ...previous, url }));

  return (
    <SystemSettingsPage embedded title="发现页配置" description="选择客户端发现页加载的本地模板或业务页面。" editor={editor}>
      {(config) => (
        <SystemConfigPanel title="页面来源与更新时间" section="discover-source">
          <div className="space-y-2">
            <label htmlFor="discover-url" className="font-medium pisa-text-primary">发现页加载地址</label>
            <div className="flex flex-wrap gap-2">
              <Input id="discover-url" value={config.url} maxLength={1000}
                onChange={(event) => updateUrl(event.target.value)}
                placeholder="USE_LOCAL_FILE 或 https://pisamusic.partialy.cn"
                className="pisa-mono min-w-[220px] flex-1" />
              <BusinessPageLinkPicker buttonSize="middle" onSelect={(picked) => updateUrl(picked.url)} />
              <Button onClick={() => updateUrl("USE_LOCAL_FILE")}>使用本地模板</Button>
            </div>
            <p className="text-xs pisa-text-secondary">
              正式客户端使用 HTTPS。业务 H5 可从页面清单选取，业务域名由「运营与增长 → H5配置 → 业务页面」维护。
            </p>
          </div>
          <div className="max-w-sm space-y-2">
            <label htmlFor="discover-updated-at" className="font-medium pisa-text-primary">发现页更新时间</label>
            <DatePicker id="discover-updated-at" showTime={{ format: "HH:mm" }} format="YYYY-MM-DD HH:mm"
              value={config.updatedAt ? dayjs(config.updatedAt) : null}
              onChange={(value) => editor.change((previous) => ({ ...previous, updatedAt: value?.valueOf() ?? 0 }))}
              className="w-full" placeholder="选择更新时间" />
          </div>
        </SystemConfigPanel>
      )}
    </SystemSettingsPage>
  );
}
