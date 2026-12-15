import { useState } from "react";
import { Alert, Button, Checkbox, Modal, Radio, Space, Typography, message } from "antd";
import { CopyOutlined, DownloadOutlined } from "@ant-design/icons";
import {
  fetchDeviceArchiveExport,
  triggerDeviceArchiveDownload,
  type DeviceExportFormat,
  type DeviceExportSection,
} from "../../api/client";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";

const SECTION_OPTIONS: Array<{ value: DeviceExportSection; label: string; hint: string }> = [
  { value: "overview", label: "基本信息", hint: "设备标识、指纹、型号、系统与扩展字段" },
  { value: "accounts", label: "关联账号", hint: "关联账号列表及本机注册历史" },
  { value: "instances", label: "安装实例", hint: "P-256 验签实例及拆分/合并记录" },
  { value: "legacyBatches", label: "历史批次", hint: "无验签归属下载批次及人工归属操作记录" },
  { value: "auditLogs", label: "审计日志", hint: "近 90 天上报、登录、注册与拦截审计明细" },
];

const CORE_SECTIONS: DeviceExportSection[] = ["overview", "accounts", "instances", "auditLogs"];
const ALL_SECTIONS: DeviceExportSection[] = SECTION_OPTIONS.map((o) => o.value);

type Props = {
  open: boolean;
  kind: "android" | "desktop";
  deviceId: string;
  deviceLabel?: string;
  onClose: () => void;
};

export default function DeviceExportModal({
  open,
  kind,
  deviceId,
  deviceLabel,
  onClose,
}: Props) {
  const [sections, setSections] = useState<DeviceExportSection[]>(ALL_SECTIONS);
  const [format, setFormat] = useState<DeviceExportFormat>("json");
  const [loadingMode, setLoadingMode] = useState<"download" | "copy" | null>(null);

  const runExport = async (mode: "download" | "copy") => {
    if (!sections.length) {
      void message.warning("请至少选择一项导出内容");
      return;
    }
    setLoadingMode(mode);
    try {
      const archive = await fetchDeviceArchiveExport({ kind, id: deviceId, format, sections });
      if (mode === "download") {
        triggerDeviceArchiveDownload(archive);
        void message.success(`已导出 ${archive.fileName}`);
      } else {
        await navigator.clipboard.writeText(archive.content);
        void message.success("设备信息已复制到剪贴板");
      }
      onClose();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "导出设备信息失败");
    } finally {
      setLoadingMode(null);
    }
  };

  return (
    <Modal
      open={open}
      centered
      width={MODAL_WIDTH.md}
      title={
        <ModalTitle
          icon={<DownloadOutlined className="text-blue-500" />}
          title={deviceLabel ? `导出设备信息 · ${deviceLabel}` : "导出设备信息"}
        />
      }
      onCancel={() => {
        if (!loadingMode) onClose();
      }}
      footer={[
        <Button key="cancel" disabled={loadingMode !== null} onClick={onClose}>
          取消
        </Button>,
        <Button
          key="copy"
          icon={<CopyOutlined />}
          disabled={sections.length === 0}
          loading={loadingMode === "copy"}
          onClick={() => void runExport("copy")}
        >
          复制内容
        </Button>,
        <Button
          key="download"
          type="primary"
          icon={<DownloadOutlined />}
          disabled={sections.length === 0}
          loading={loadingMode === "download"}
          onClick={() => void runExport("download")}
        >
          下载文件
        </Button>,
      ]}
      destroyOnClose
    >
      <Space direction="vertical" size="middle" style={{ width: "100%" }}>
        <Alert
          type="info"
          showIcon
          message="导出的设备档案已自动脱敏，不包含账号密码或实例私钥等敏感凭据。"
        />

        <div>
          <div className="mb-2 flex items-center justify-between">
            <Typography.Text strong>选择导出模块</Typography.Text>
            <Space size={4}>
              <Button size="small" type="link" onClick={() => setSections(ALL_SECTIONS)}>
                全选
              </Button>
              <Button size="small" type="link" onClick={() => setSections(CORE_SECTIONS)}>
                仅选核心排查项
              </Button>
            </Space>
          </div>
          <Checkbox.Group
            value={sections}
            onChange={(vals) => setSections(vals as DeviceExportSection[])}
            style={{ width: "100%" }}
          >
            <Space direction="vertical" size={8} style={{ width: "100%" }}>
              {SECTION_OPTIONS.map((item) => (
                <Checkbox key={item.value} value={item.value}>
                  <span className="font-medium">{item.label}</span>
                  <span className="ml-2 text-xs pisa-text-secondary">{item.hint}</span>
                </Checkbox>
              ))}
            </Space>
          </Checkbox.Group>
        </div>

        <div>
          <div className="mb-2">
            <Typography.Text strong>导出格式</Typography.Text>
          </div>
          <Radio.Group value={format} onChange={(e) => setFormat(e.target.value as DeviceExportFormat)}>
            <Space direction="vertical" size={6}>
              <Radio value="json">JSON 结构化数据 (.json) — 适合程序解析或完整存档</Radio>
              <Radio value="csv">CSV 表格 (.csv) — UTF-8 BOM 编码，Excel 直接打开不分乱码</Radio>
              <Radio value="markdown">Markdown 诊断报告 (.md) — 适合直接发送或工单排查</Radio>
            </Space>
          </Radio.Group>
        </div>
      </Space>
    </Modal>
  );
}
