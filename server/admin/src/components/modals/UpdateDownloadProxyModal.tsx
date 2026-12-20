import { useEffect, useState } from "react";
import {
  Alert,
  Button,
  Form,
  Input,
  InputNumber,
  Modal,
  Space,
  Spin,
  Switch,
  Tag,
  Typography,
  message,
} from "antd";
import { CopyOutlined, KeyOutlined, ThunderboltOutlined } from "@ant-design/icons";
import { MODAL_WIDTH } from "../../constants/theme";
import type {
  SaveUpdateDownloadProxyPayload,
  UpdateDownloadProxyConfig,
} from "../../types/config";
import { ModalTitle } from "../ui/ModalTitle";

const { Text } = Typography;

type Props = {
  open: boolean;
  loading: boolean;
  saving: boolean;
  config: UpdateDownloadProxyConfig | null;
  error?: string;
  onRetry: () => void;
  onClose: () => void;
  onSave: (payload: SaveUpdateDownloadProxyPayload) => Promise<void>;
};

function generateRandomSecretHex(bytes = 32): string {
  const arr = new Uint8Array(bytes);
  crypto.getRandomValues(arr);
  return Array.from(arr, (b) => b.toString(16).padStart(2, "0")).join("");
}

export default function UpdateDownloadProxyModal({
  open,
  loading,
  saving,
  config,
  error,
  onRetry,
  onClose,
  onSave,
}: Props) {
  const [enabled, setEnabled] = useState(false);
  const [baseUrl, setBaseUrl] = useState("");
  const [secretInput, setSecretInput] = useState("");
  const [clearSecret, setClearSecret] = useState(false);
  const [ttlSeconds, setTtlSeconds] = useState<number>(900);

  useEffect(() => {
    if (!open || !config) return;
    setEnabled(config.enabled);
    setBaseUrl(config.baseUrl);
    setSecretInput("");
    setClearSecret(false);
    setTtlSeconds(config.ttlSeconds || 900);
  }, [open, config]);

  const hasEffectiveSecret = Boolean(
    secretInput.trim() || (config?.hasSecret && !clearSecret),
  );

  async function handleCopySecret() {
    const val = secretInput.trim();
    if (!val) return;
    try {
      await navigator.clipboard.writeText(val);
      void message.success("已复制新密钥到剪贴板，请同步填入国外机 Nginx 配置");
    } catch {
      void message.warning("复制失败，请手动选中输入框内容复制");
    }
  }

  function handleGenerateSecret() {
    const generated = generateRandomSecretHex(32);
    setSecretInput(generated);
    setClearSecret(false);
    void message.info("已生成 64 位随机密钥，保存后请同步更新 Nginx 验签密钥");
  }

  async function handleSubmit() {
    const trimmedUrl = baseUrl.trim().replace(/\/+$/, "");
    const trimmedSecret = secretInput.trim();
    if (trimmedUrl) {
      try {
        const parsed = new URL(trimmedUrl);
        if (parsed.protocol !== "https:" && parsed.protocol !== "http:") {
          void message.error("代理地址仅支持 http:// 或 https:// 协议");
          return;
        }
        if ((parsed.pathname && parsed.pathname !== "/") || parsed.search || parsed.hash) {
          void message.error("代理地址只需填写纯域名（如 https://proxy.download.yixivip.top）");
          return;
        }
      } catch {
        void message.error("请输入合法的代理服务器地址");
        return;
      }
    }

    if (enabled) {
      if (!trimmedUrl) {
        void message.error("开启加速代理前请先填写代理服务器地址");
        return;
      }
      if (!hasEffectiveSecret) {
        void message.error("开启加速代理前请先填写签名共享密钥");
        return;
      }
    }

    const normalizedTtl = Number.isFinite(ttlSeconds) ? Math.trunc(ttlSeconds) : 900;
    if (normalizedTtl < 60 || normalizedTtl > 86400) {
      void message.error("签名有效期需在 60 ~ 86400 秒之间");
      return;
    }

    await onSave({
      enabled,
      baseUrl: trimmedUrl,
      ...(clearSecret
        ? { clearSecret: true }
        : trimmedSecret
          ? { secret: trimmedSecret }
          : {}),
      ttlSeconds: normalizedTtl,
    });
  }

  return (
    <Modal
      open={open}
      centered
      width={MODAL_WIDTH.md}
      destroyOnClose
      maskClosable={!saving}
      title={
        <ModalTitle
          icon={<ThunderboltOutlined />}
          title="加速代理配置"
          extra={
            config ? (
              <Tag color={config.ready ? "success" : "default"}>
                {config.ready ? "已开启" : "未开启"}
              </Tag>
            ) : null
          }
        />
      }
      onCancel={() => {
        if (!saving) onClose();
      }}
      footer={[
        <Button key="cancel" disabled={saving} onClick={onClose}>
          取消
        </Button>,
        <Button
          key="save"
          type="primary"
          loading={saving}
          disabled={loading || Boolean(error)}
          onClick={() => void handleSubmit()}
        >
          保存配置
        </Button>,
      ]}
    >
      <Spin spinning={loading}>
        <div className="space-y-4 pt-2">
          {error ? (
            <Alert
              type="error"
              showIcon
              message={error}
              action={
                <Button size="small" onClick={onRetry}>
                  重试
                </Button>
              }
            />
          ) : (
            <>
              <Alert
                type="info"
                showIcon
                message="开启后，Android / PC 更新弹窗才会显示备用加速下载入口（仅对 R2 安装包生效）。代理域名与签名密钥仅保留在服务端，客户端仅获取短时效签名链接。"
              />

              <Form layout="vertical">
                <Form.Item
                  label="开启加速代理"
                  extra="关闭后客户端将自动隐藏备用加速按钮，并拒绝签发代理链接。"
                >
                  <Switch
                    checked={enabled}
                    onChange={setEnabled}
                    checkedChildren="开启"
                    unCheckedChildren="关闭"
                  />
                </Form.Item>

                <Form.Item
                  label="代理服务器地址"
                  required={enabled}
                  extra="填写国外 Nginx 缓存代理的纯域名 origin，不含末尾斜杠和路径，例如 https://proxy.download.yixivip.top"
                >
                  <Input
                    value={baseUrl}
                    onChange={(e) => setBaseUrl(e.target.value)}
                    placeholder="https://proxy.download.yixivip.top"
                    allowClear
                    disabled={saving}
                  />
                </Form.Item>

                <Form.Item
                  label={
                    <Space size={8}>
                      <span>签名共享密钥</span>
                      {config?.hasSecret && !clearSecret && (
                        <Tag color="cyan" className="!m-0">
                          已配置：{config.secretPreview}
                        </Tag>
                      )}
                      {clearSecret && (
                        <Tag color="warning" className="!m-0">
                          保存后将清空密钥
                        </Tag>
                      )}
                    </Space>
                  }
                  required={enabled}
                  extra="须与国外机 Nginx 验签配置中的 secret 完全一致。留空保存将保留原密钥不变。"
                >
                  <Space.Compact className="w-full">
                    <Input.Password
                      value={secretInput}
                      onChange={(e) => {
                        setSecretInput(e.target.value);
                        if (e.target.value) setClearSecret(false);
                      }}
                      placeholder={
                        config?.hasSecret && !clearSecret
                          ? "留空保持现有密钥不变，输入新值则覆盖"
                          : "输入与 Nginx 一致的共享密钥"
                      }
                      disabled={saving}
                    />
                    <Button
                      icon={<KeyOutlined />}
                      onClick={handleGenerateSecret}
                      disabled={saving}
                    >
                      随机生成
                    </Button>
                    {secretInput.trim() && (
                      <Button
                        icon={<CopyOutlined />}
                        onClick={() => void handleCopySecret()}
                        disabled={saving}
                      >
                        复制
                      </Button>
                    )}
                  </Space.Compact>
                  {config?.hasSecret && !secretInput && !clearSecret && (
                    <div className="mt-1.5 flex items-center justify-between text-xs">
                      <Text type="secondary">出于安全考虑，后台不回显已保存的明文密钥。</Text>
                      <Button
                        type="link"
                        size="small"
                        danger
                        className="!px-0"
                        disabled={saving}
                        onClick={() => {
                          setClearSecret(true);
                          setEnabled(false);
                        }}
                      >
                        清空已存密钥
                      </Button>
                    </div>
                  )}
                </Form.Item>

                <Form.Item
                  label="签名链接有效期（秒）"
                  extra="推荐 900 秒（15 分钟），覆盖弱网断点续传与 PC 增量分块请求，范围 60 ~ 86400 秒。"
                >
                  <InputNumber
                    value={ttlSeconds}
                    onChange={(val) => setTtlSeconds(typeof val === "number" ? val : 900)}
                    min={60}
                    max={86400}
                    step={60}
                    addonAfter="秒"
                    className="w-48"
                    disabled={saving}
                  />
                </Form.Item>
              </Form>
            </>
          )}
        </div>
      </Spin>
    </Modal>
  );
}
