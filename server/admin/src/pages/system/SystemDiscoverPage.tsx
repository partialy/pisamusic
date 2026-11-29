import { useMemo, useState } from "react";
import { Button, DatePicker, Input } from "antd";
import { CompassOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { useAdminConfigWorkspace } from "../../state/AdminConfigWorkspaceContext";
import { BusinessPageLinkPicker } from "../../components/businessPages/BusinessPageLinkPicker";
import SystemSectionCard from "../../components/system/SystemSectionCard";

export default function SystemDiscoverPage() {
  const { appConfig, appConfigServer, updateSection, saveConfigSections } =
    useAdminConfigWorkspace();
  const [saving, setSaving] = useState(false);

  const dirty = useMemo(
    () => JSON.stringify(appConfig.discover) !== JSON.stringify(appConfigServer.discover),
    [appConfig.discover, appConfigServer.discover],
  );

  const handleSave = async () => {
    await saveConfigSections({ discover: appConfig.discover }, setSaving, "保存发现页配置失败");
  };

  return (
    <SystemSectionCard
      title={
        <div className="flex items-center gap-2">
          <CompassOutlined className="text-cyan-500 text-lg" />
          <span className="text-lg font-bold text-slate-800">发现页配置</span>
        </div>
      }
      dirty={dirty}
      saving={saving}
      saveText="保存发现页"
      onSave={() => void handleSave()}
    >
      <div className="space-y-4">
        <div>
          <label className="block text-xs font-semibold text-slate-700 mb-1.5">
            发现页加载地址
          </label>
          <div className="flex flex-wrap gap-2">
            <Input
              value={appConfig.discover.url}
              onChange={(e) => updateSection("discover", "url", e.target.value)}
              placeholder="USE_LOCAL_FILE 或 https://pisamusic.partialy.cn"
              className="font-mono text-xs flex-1 min-w-[220px]"
            />
            <BusinessPageLinkPicker
              buttonSize="middle"
              onSelect={(picked) => updateSection("discover", "url", picked.url)}
            />
            <Button onClick={() => updateSection("discover", "url", "USE_LOCAL_FILE")}>
              使用本地模板
            </Button>
          </div>
          <span className="text-[11px] text-slate-400 block mt-1">
            填 <code className="text-slate-600 font-mono">USE_LOCAL_FILE</code> 加载内置本地模板；否则填写完整 http/https 地址。
            业务 H5 请从页面清单选取，正式客户端使用 HTTPS，业务域名在「运营与增长 → 业务页面」配置。
          </span>
        </div>

        <div>
          <label className="block text-xs font-semibold text-slate-700 mb-1.5">
            发现页更新时间
          </label>
          <DatePicker
            showTime={{ format: "HH:mm" }}
            format="YYYY-MM-DD HH:mm"
            value={appConfig.discover.updatedAt ? dayjs(appConfig.discover.updatedAt) : null}
            onChange={(val) => updateSection("discover", "updatedAt", val ? val.valueOf() : 0)}
            className="w-full font-mono"
            placeholder="选择更新时间"
          />
        </div>
      </div>
    </SystemSectionCard>
  );
}
