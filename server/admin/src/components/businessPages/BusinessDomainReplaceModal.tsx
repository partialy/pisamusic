import { useEffect, useState } from "react";
import { Alert, Button, Checkbox, Form, Input, Modal, Switch, Table, Tag, Typography, message } from "antd";
import { SwapOutlined } from "@ant-design/icons";
import { applyBusinessDomainReplace, previewBusinessDomainReplace } from "../../api/businessPages";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import type {
  BusinessDomainReplaceDiffItem,
  BusinessDomainReplaceResult,
  BusinessDomainReplaceTarget,
} from "../../types/businessPages";
import { ModalTitle } from "../ui/ModalTitle";

const { Text } = Typography;

type Props = {
  open: boolean;
  currentDomain: string;
  onClose: () => void;
  onReplaced: (result: BusinessDomainReplaceResult) => Promise<void> | void;
};

const TARGET_OPTIONS: Array<{ label: string; value: BusinessDomainReplaceTarget }> = [
  { label: "侧栏菜单与九宫格", value: "sidebar" },
  { label: "系统公告（旧版跳转 / V2 前往动作 / 高亮块）", value: "announcements" },
  { label: "动态配置（type = url）", value: "dynamic_configs" },
  { label: "系统配置（发现页 discover.url）", value: "discover" },
];

const MODULE_LABELS: Record<BusinessDomainReplaceTarget, string> = {
  sidebar: "侧栏与九宫格",
  announcements: "系统公告",
  dynamic_configs: "动态配置",
  discover: "发现页",
};

export function BusinessDomainReplaceModal({ open, currentDomain, onClose, onReplaced }: Props) {
  const [oldDomain, setOldDomain] = useState("");
  const [newDomain, setNewDomain] = useState(currentDomain);
  const [targets, setTargets] = useState<BusinessDomainReplaceTarget[]>([
    "sidebar",
    "announcements",
    "dynamic_configs",
    "discover",
  ]);
  const [h5PathOnly, setH5PathOnly] = useState(true);
  const [alsoSaveDomain, setAlsoSaveDomain] = useState(true);
  const [scanning, setScanning] = useState(false);
  const [applying, setApplying] = useState(false);
  const [error, setError] = useState("");
  const [preview, setPreview] = useState<BusinessDomainReplaceResult | null>(null);

  useEffect(() => {
    if (!open) return;
    setNewDomain(currentDomain);
    setError("");
    setPreview(null);
  }, [open, currentDomain]);

  const handleScan = async () => {
    setScanning(true);
    setError("");
    try {
      const res = await previewBusinessDomainReplace({
        oldDomain,
        newDomain,
        targets,
        h5PathOnly,
      });
      setPreview(res);
    } catch (e) {
      setPreview(null);
      setError(e instanceof Error ? e.message : "扫描受影响链接失败");
    } finally {
      setScanning(false);
    }
  };

  const handleApply = async () => {
    setApplying(true);
    setError("");
    try {
      const res = await applyBusinessDomainReplace({
        oldDomain,
        newDomain,
        targets,
        h5PathOnly,
        alsoSaveDomain,
      });
      void message.success(`已完成批量替换，共更新 ${res.totalMatched} 处链接`);
      await onReplaced(res);
      onClose();
    } catch (e) {
      setError(e instanceof Error ? e.message : "批量替换失败");
    } finally {
      setApplying(false);
    }
  };

  const canApply = Boolean(preview && preview.totalMatched > 0 && preview.blockedCount === 0);

  return (
    <Modal
      open={open}
      centered
      width={MODAL_WIDTH.xl}
      title={
        <ModalTitle
          icon={<SwapOutlined className="text-blue-500" />}
          title="批量替换旧业务域名"
        />
      }
      onCancel={applying || scanning ? undefined : onClose}
      closable={!applying && !scanning}
      maskClosable={!applying && !scanning}
      footer={[
        <Button key="cancel" disabled={applying || scanning} onClick={onClose}>
          取消
        </Button>,
        <Button key="scan" loading={scanning} disabled={applying} onClick={() => void handleScan()}>
          扫描并预览变更
        </Button>,
        <Button
          key="apply"
          type="primary"
          danger
          loading={applying}
          disabled={scanning || !canApply}
          onClick={() => void handleApply()}
        >
          确认批量替换
        </Button>,
      ]}
      destroyOnClose
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <Alert
          type="info"
          showIcon
          message="替换前建议先扫描确认 Diff"
          description="系统只会替换 origin 完全匹配的链接（保留后续路径、查询参数与路由锚点），并在公告要求 HTTPS 时自动拦截非 HTTPS 目标域名。"
        />

        {error && <Alert type="error" showIcon message={error} />}

        <Form layout="vertical" component={false}>
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <Form.Item label="旧业务域名（pure origin）" required className="!mb-0">
              <Input
                value={oldDomain}
                onChange={(e) => {
                  setOldDomain(e.target.value);
                  setPreview(null);
                }}
                placeholder="例如 https://old-h5.example.com"
                className="font-mono"
              />
            </Form.Item>
            <Form.Item label="新业务域名（pure origin）" required className="!mb-0">
              <Input
                value={newDomain}
                onChange={(e) => {
                  setNewDomain(e.target.value);
                  setPreview(null);
                }}
                placeholder="例如 https://new-h5.example.com"
                className="font-mono"
              />
            </Form.Item>
          </div>

          <Form.Item label="替换范围" className="!mb-0">
            <Checkbox.Group
              value={targets}
              options={TARGET_OPTIONS}
              onChange={(checked) => {
                setTargets(checked as BusinessDomainReplaceTarget[]);
                setPreview(null);
              }}
            />
          </Form.Item>

          <div className="flex flex-wrap gap-6 pt-1">
            <div className="flex items-center gap-2">
              <Switch
                size="small"
                checked={h5PathOnly}
                onChange={(val) => {
                  setH5PathOnly(val);
                  setPreview(null);
                }}
              />
              <Text className="text-xs">仅替换 `/h5/` 路径开头的业务链接（推荐，防止误改同域名接口/发现页）</Text>
            </div>
            <div className="flex items-center gap-2">
              <Switch size="small" checked={alsoSaveDomain} onChange={setAlsoSaveDomain} />
              <Text className="text-xs">替换成功后同步保存新域名为当前「业务域名」</Text>
            </div>
          </div>
        </Form>

        {preview && (
          <div className="space-y-3 pt-2">
            <div className="flex flex-wrap items-center gap-2">
              <Tag color={preview.totalMatched > 0 ? "blue" : "default"}>
                共匹配 {preview.totalMatched} 处链接
              </Tag>
              {preview.blockedCount > 0 && (
                <Tag color="red">存在 {preview.blockedCount} 处校验冲突（不可提交）</Tag>
              )}
              <Tag>侧栏/九宫格: {preview.updatedCounts.sidebar}</Tag>
              <Tag>公告: {preview.updatedCounts.announcements}</Tag>
              <Tag>动态配置: {preview.updatedCounts.dynamic_configs}</Tag>
              <Tag>发现页: {preview.updatedCounts.discover}</Tag>
            </div>

            <Table<BusinessDomainReplaceDiffItem>
              size="small"
              rowKey={(row, idx) => `${row.module}:${row.itemId}:${row.location}:${idx}`}
              pagination={{ pageSize: 8, hideOnSinglePage: true }}
              dataSource={preview.items}
              columns={[
                {
                  title: "模块",
                  dataIndex: "module",
                  width: 110,
                  render: (val: BusinessDomainReplaceTarget) => <Tag>{MODULE_LABELS[val]}</Tag>,
                },
                {
                  title: "位置与对象",
                  key: "location",
                  width: 220,
                  render: (_, row) => (
                    <div className="space-y-0.5 text-xs">
                      <div className="font-medium text-slate-700 dark:text-slate-200">{row.title}</div>
                      <div className="text-slate-400">{row.location}</div>
                    </div>
                  ),
                },
                {
                  title: "链接变更对照",
                  key: "diff",
                  render: (_, row) => (
                    <div className="space-y-1 font-mono text-xs break-all">
                      <div className="text-slate-400 line-through">{row.beforeUrl}</div>
                      <div className="text-emerald-600 dark:text-emerald-400">{row.afterUrl}</div>
                      {row.blockedReason && (
                        <div className="font-sans text-red-500">拦截原因：{row.blockedReason}</div>
                      )}
                    </div>
                  ),
                },
              ]}
            />
          </div>
        )}
      </div>
    </Modal>
  );
}
