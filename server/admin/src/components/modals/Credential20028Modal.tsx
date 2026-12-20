import { useEffect, useRef, useState } from "react";
import { Alert, Button, Descriptions, Input, Modal, Popconfirm, Space, Tag, Typography, message } from "antd";
import { BugOutlined, CheckCircleOutlined, CopyOutlined, StopOutlined } from "@ant-design/icons";
import {
  checkCredential20028,
  disableCredential20028,
  restoreCredential20028,
  type CredentialRow,
  type Kg20028ProbeAttempt,
} from "../../api/musicCredentials";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";

const DEFAULT_20028_HASH = "93C00897311A513D098463BBE68AA8AC";

function prettyJson(value: unknown): string {
  if (value === undefined || value === null) return "—";
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return String(value);
  }
}

export function Credential20028Modal({
  row,
  configuredHashes,
  onClose,
  onDisabled,
}: {
  row: CredentialRow;
  configuredHashes: string[];
  onClose: () => void;
  onDisabled: () => void;
}) {
  const presets = configuredHashes.length ? configuredHashes.slice(0, 3) : [DEFAULT_20028_HASH];
  const [hash, setHash] = useState<string>(presets[0] ?? DEFAULT_20028_HASH);
  const [checking, setChecking] = useState(false);
  const [disabling, setDisabling] = useState(false);
  const [restoring, setRestoring] = useState(false);
  const [error, setError] = useState("");
  const [result, setResult] = useState<Kg20028ProbeAttempt | null>(null);
  const [isEnabled, setIsEnabled] = useState<boolean>(Boolean(row.enabled));
  const [has20028Error, setHas20028Error] = useState<boolean>(
    row.last_error === "error_20028" || row.contribution?.checkStatus === "error_20028",
  );
  const [msg, contextHolder] = message.useMessage();
  const activeRef = useRef<AbortController>();

  useEffect(() => {
    return () => activeRef.current?.abort();
  }, []);

  const isContributed = Boolean(row.submitted_by_user_id);
  const is20028Disabled = !isEnabled && has20028Error;
  const canRestore = !isEnabled || has20028Error;

  async function handleCheck(targetHash?: string) {
    const useHash = (targetHash ?? hash).trim();
    if (!/^[a-f0-9]{32}$/i.test(useHash)) {
      setError("请输入有效的 32 位十六进制歌曲 Hash");
      return;
    }
    activeRef.current?.abort();
    const controller = new AbortController();
    activeRef.current = controller;
    setChecking(true);
    setError("");
    try {
      const data = await checkCredential20028(row.id, useHash, controller.signal);
      if (!controller.signal.aborted) {
        setResult(data);
      }
    } catch (err) {
      if (!controller.signal.aborted) {
        setError(err instanceof Error ? err.message : "检查 20028 失败");
      }
    } finally {
      if (activeRef.current === controller) activeRef.current = undefined;
      if (!controller.signal.aborted) setChecking(false);
    }
  }

  async function handleDisableAndNotify() {
    if (disabling || restoring) return;
    setDisabling(true);
    setError("");
    try {
      const res = await disableCredential20028(row.id, {
        hash: result?.hash || hash.trim() || undefined,
      });
      setIsEnabled(false);
      setHas20028Error(true);
      if (res.alreadyDisabled) {
        msg.info("该凭据此前已因 20028 短暂禁用");
      } else if (isContributed) {
        msg.success(res.notified ? "已短暂禁用并向投稿者发送站内通知" : "已短暂禁用（通知未重复发送或模板已停用）");
      } else {
        msg.success("已短暂禁用该自建凭据");
      }
      onDisabled();
    } catch (err) {
      setError(err instanceof Error ? err.message : "禁用操作失败");
    } finally {
      setDisabling(false);
    }
  }

  async function handleRestore() {
    if (restoring || disabling) return;
    setRestoring(true);
    setError("");
    try {
      const res = await restoreCredential20028(row.id, {
        hash: result?.hash || hash.trim() || undefined,
      });
      setIsEnabled(true);
      setHas20028Error(false);
      if (res.alreadyNormal) {
        msg.info("该凭据当前已处于正常启用状态");
      } else {
        msg.success("已解除禁用并恢复正常启用");
      }
      onDisabled();
    } catch (err) {
      setError(err instanceof Error ? err.message : "解除禁用操作失败");
    } finally {
      setRestoring(false);
    }
  }

  const rawText = result ? prettyJson(result.rawBody ?? result.body) : "";

  return (
    <Modal
      open
      width={MODAL_WIDTH.lg}
      title={<ModalTitle icon={<BugOutlined />} title={`检查 20028 错误 · ${row.source.toUpperCase()}`} />}
      onCancel={onClose}
      footer={
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Space wrap>
            <Popconfirm
              title={isContributed ? "确认短暂禁用该凭据并通知投稿者？" : "确认短暂禁用该自建凭据？"}
              description={
                isContributed
                  ? "凭据将被短暂禁用（退出号池、暂停自动刷新），并向投稿者发送新版站内通知。"
                  : "自建凭据将被短暂禁用（退出号池、暂停自动刷新），不会发送用户通知。"
              }
              okText={isContributed ? "禁用并通知" : "确认禁用"}
              cancelText="取消"
              okButtonProps={{ danger: true }}
              disabled={disabling || restoring || is20028Disabled}
              onConfirm={() => void handleDisableAndNotify()}
            >
              <Button
                danger
                icon={<StopOutlined />}
                loading={disabling}
                disabled={restoring || is20028Disabled}
              >
                {is20028Disabled ? "已禁用" : isContributed ? "禁用并通知" : "短暂禁用"}
              </Button>
            </Popconfirm>
            <Popconfirm
              title="确认解除该凭据的禁用并恢复正常？"
              description="凭据将重新启用并清除 20028 异常标记，恢复加入号池与自动刷新。"
              okText="解除禁用"
              cancelText="取消"
              disabled={restoring || disabling || !canRestore}
              onConfirm={() => void handleRestore()}
            >
              <Button
                icon={<CheckCircleOutlined />}
                loading={restoring}
                disabled={disabling || !canRestore}
              >
                解除禁用
              </Button>
            </Popconfirm>
          </Space>
          <Space>
            <Button
              type="primary"
              loading={checking}
              onClick={() => void handleCheck()}
            >
              检查
            </Button>
            <Button onClick={onClose}>关闭</Button>
          </Space>
        </div>
      }
    >
      {contextHolder}
      <div className={`${MODAL_BODY_SCROLL_CLASS} space-y-4`}>
        <Alert
          type="info"
          showIcon
          message="本次检测将直接使用该凭据以 128 音质回源取链：绕过缓存、不计入贡献，也不会修改账号成功/失败计数。"
        />

        <Descriptions size="small" bordered column={{ xs: 1, sm: 2 }}>
          <Descriptions.Item label="账号名称">
            <span className="font-medium break-all">{row.name}</span>
          </Descriptions.Item>
          <Descriptions.Item label="凭据 ID">
            <Typography.Text copyable className="pisa-mono text-xs">{row.id}</Typography.Text>
          </Descriptions.Item>
          <Descriptions.Item label="来源">
            {isContributed ? (
              <Tag color="blue">用户投稿（{row.contribution?.displayName || row.contribution?.username || row.submitted_by_user_id}）</Tag>
            ) : (
              <Tag>管理员自建</Tag>
            )}
          </Descriptions.Item>
          <Descriptions.Item label="当前启用状态">
            <Space size={4} wrap>
              <Tag color={isEnabled ? "success" : "default"}>
                {isEnabled ? "已启用" : "已停用"}
              </Tag>
              {has20028Error ? <Tag color="error">20028 异常</Tag> : null}
            </Space>
          </Descriptions.Item>
        </Descriptions>

        <div className="space-y-2">
          <div className="text-xs font-medium pisa-text-secondary">内置测试 Hash（点击快速填入，最多展示前 3 个配置项）：</div>
          <Space wrap size={[6, 6]}>
            {presets.map((item, idx) => (
              <Button
                key={item}
                size="small"
                type={hash.trim().toUpperCase() === item ? "primary" : "default"}
                className="pisa-mono text-xs"
                onClick={() => setHash(item)}
              >
                Hash {idx + 1}: {item}
              </Button>
            ))}
          </Space>
          <Input
            value={hash}
            onChange={(e) => setHash(e.target.value)}
            onPressEnter={() => void handleCheck()}
            placeholder="输入 32 位歌曲 Hash"
            className="pisa-mono"
            maxLength={64}
            allowClear
          />
        </div>

        {error ? <Alert type="error" showIcon message={error} /> : null}

        {result ? (
          <div className="space-y-3">
            <Descriptions size="small" bordered column={{ xs: 1, sm: 2 }} title="检查结果">
              <Descriptions.Item label="20028 判定">
                {result.is20028 ? (
                  <Tag color="error">命中 20028 错误</Tag>
                ) : result.error ? (
                  <Tag color="warning">请求异常</Tag>
                ) : (
                  <Tag color="success">未命中 20028</Tag>
                )}
              </Descriptions.Item>
              <Descriptions.Item label="HTTP / 耗时">
                <span className="pisa-mono">
                  {result.httpStatus ?? "—"} · {result.durationMs}ms
                </span>
              </Descriptions.Item>
              <Descriptions.Item label="测试 Hash">
                <Typography.Text copyable className="pisa-mono text-xs">{result.hash}</Typography.Text>
              </Descriptions.Item>
              <Descriptions.Item label="解析到音频链接">
                {result.mediaUrl ? (
                  <Tag color="success">有链接</Tag>
                ) : (
                  <Tag color="default">无链接</Tag>
                )}
              </Descriptions.Item>
              <Descriptions.Item label="请求地址" span={2}>
                <Typography.Text copyable className="pisa-mono text-xs break-all">
                  {result.method} {result.requestUrl}
                </Typography.Text>
              </Descriptions.Item>
              {result.error ? (
                <Descriptions.Item label="错误信息" span={2}>
                  <span className="text-red-500">{result.error}</span>
                </Descriptions.Item>
              ) : null}
            </Descriptions>

            <div className="space-y-1.5">
              <div className="flex items-center justify-between">
                <span className="text-xs font-medium pisa-text-secondary">完整响应内容</span>
                <Button
                  size="small"
                  icon={<CopyOutlined />}
                  disabled={!rawText || rawText === "—"}
                  onClick={() =>
                    void navigator.clipboard
                      .writeText(rawText)
                      .then(() => msg.success("已复制响应 JSON"))
                      .catch(() => msg.error("复制失败"))
                  }
                >
                  复制响应
                </Button>
              </div>
              <pre
                className="m-0 max-h-72 overflow-auto rounded-md p-2.5 pisa-mono text-xs whitespace-pre-wrap break-all select-text"
                style={{
                  border: "1px solid var(--pisa-page-line)",
                  background: "var(--pisa-page-subtle)",
                }}
              >
                {rawText}
              </pre>
            </div>
          </div>
        ) : null}
      </div>
    </Modal>
  );
}
