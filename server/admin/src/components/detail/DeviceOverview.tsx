import {
  Descriptions,
  Space,
  Tag,
  Typography,
} from "antd";
import type {
  DesktopDeviceInfo,
  DeviceInfo,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";

const { Text } = Typography;

function isDesktopDevice(
  device: DeviceInfo | DesktopDeviceInfo,
): device is DesktopDeviceInfo {
  return "hostname" in device;
}

function LockStatusTag({
  locked,
  lockEndTime,
}: {
  locked: boolean;
  lockEndTime: number | null;
}) {
  if (!locked) {
    return (
      <Tag color="success" style={{ marginInlineEnd: 0 }}>
        正常
      </Tag>
    );
  }
  if (lockEndTime === null) {
    return (
      <Tag color="error" style={{ marginInlineEnd: 0 }}>
        永久封禁
      </Tag>
    );
  }
  if (lockEndTime <= Date.now()) {
    return (
      <Tag color="default" style={{ marginInlineEnd: 0 }}>
        封禁已过期
      </Tag>
    );
  }
  return (
    <Tag color="warning" style={{ marginInlineEnd: 0 }}>
      临时封禁至 {formatTimestamp(lockEndTime)}
    </Tag>
  );
}

export default function DeviceOverview({device}:{device:DeviceInfo|DesktopDeviceInfo}){
  const desktop = isDesktopDevice(device);
  const title = desktop
    ? `${device.deviceName} / ${device.hostname}`
    : `${device.brand} ${device.model}`;
  const subtitle = desktop
    ? `${device.osName} ${device.osVersion} (${device.platform} ${device.arch})`
    : `${device.deviceName} (Android ${device.osVersion} / SDK ${device.sdkVersion})`;

  const extras = Object.entries(device.extraInfo || {});

return <Space direction="vertical" style={{width:"100%"}}><Typography.Title level={5}>{title}</Typography.Title>        <div
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg p-3"
          style={{
            border: "1px solid var(--pisa-page-line)",
            background: "var(--pisa-page-subtle)",
          }}
        >
          <div className="text-xs pisa-text-secondary">
            <span className="font-semibold pisa-text-primary">系统信息：</span>
            {subtitle}
          </div>
          <Space size={6} wrap>
            <LockStatusTag locked={device.locked} lockEndTime={device.lockEndTime} />
            {!desktop && device.extraInfo?.identityMode === "keystore_fallback" ? (
              <Tag color="purple" style={{ marginInlineEnd: 0 }}>
                系统隐藏设备号 · 密钥隔离
              </Tag>
            ) : !desktop && device.extraInfo?.identityMode === "legacy_placeholder" ? (
              <Tag color="orange" style={{ marginInlineEnd: 0 }}>
                系统隐藏设备号
              </Tag>
            ) : null}
            <Tag color="cyan" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
              客户端 v{device.appVersion}
            </Tag>
          </Space>
        </div>

        <Descriptions
          bordered
          size="small"
          column={{ xxl: 3, xl: 3, lg: 2, md: 2, sm: 1, xs: 1 }}
        >
          <Descriptions.Item label="设备 ID">
            <Text copyable={{ text: device.id }} className="pisa-mono">
              {device.id}
            </Text>
          </Descriptions.Item>
          <Descriptions.Item label="设备指纹">
            <Text copyable={{ text: device.fingerprint }} className="pisa-mono">
              {device.fingerprint}
            </Text>
          </Descriptions.Item>
          {desktop ? (
            <Descriptions.Item label="客户端 ID">
              {typeof device.extraInfo?.clientId === "string" && device.extraInfo.clientId ? (
                <Text copyable={{ text: device.extraInfo.clientId }} className="pisa-mono">
                  {device.extraInfo.clientId}
                </Text>
              ) : (
                <Text type="secondary">待下次上报记录</Text>
              )}
            </Descriptions.Item>
          ) : (
            <Descriptions.Item label="Android ID">
              {typeof device.extraInfo?.androidId === "string" && device.extraInfo.androidId ? (
                <Text copyable={{ text: device.extraInfo.androidId }} className="pisa-mono">
                  {device.extraInfo.androidId}
                </Text>
              ) : (
                <Text type="secondary">待下次上报记录</Text>
              )}
            </Descriptions.Item>
          )}
          <Descriptions.Item label="设备名称">
            {device.deviceName || "-"}
          </Descriptions.Item>

          {desktop ? (
            <>
              <Descriptions.Item label="主机名">
                {device.hostname || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="操作系统名称">
                {device.osName || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="系统版本">
                {device.osVersion || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="平台">
                <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                  {device.platform}
                </Tag>
              </Descriptions.Item>
              <Descriptions.Item label="架构">
                <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>
                  {device.arch}
                </Tag>
              </Descriptions.Item>
            </>
          ) : (
            <>
              <Descriptions.Item label="品牌">
                {device.brand || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="型号">
                {device.model || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="Android 版本">
                {device.osVersion || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="SDK 版本">
                {device.sdkVersion || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="版本编号">
                {device.appVersionCode || "-"}
              </Descriptions.Item>
              <Descriptions.Item label="国家/地区代码">
                {device.lastCountryCode || "未知"}
              </Descriptions.Item>
              <Descriptions.Item label="时区">
                {device.lastTimezone || "未知"}
              </Descriptions.Item>
              <Descriptions.Item label="语言区域">
                {device.lastLocale || "未知"}
              </Descriptions.Item>
            </>
          )}

          <Descriptions.Item label="首次上报时间">
            <span className="pisa-mono">{formatTimestamp(device.firstSeenAt)}</span>
          </Descriptions.Item>
          <Descriptions.Item label="最近活跃时间">
            <span className="pisa-mono">{formatTimestamp(device.lastActiveAt)}</span>
          </Descriptions.Item>
          <Descriptions.Item label="首次上报 IP">
            <span className="pisa-mono">{device.firstSeenIp || "未知"}</span>
          </Descriptions.Item>
          <Descriptions.Item label="最近上报 IP">
            <span className="pisa-mono">{device.lastSeenIp || "未知"}</span>
          </Descriptions.Item>
        </Descriptions>

        {extras.length > 0 ? (
          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h4 className="pisa-panel-title">扩展字段</h4>
            </div>
            <div className="pisa-panel-body">
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                {extras.map(([k, v]) => (
                  <div
                    key={k}
                    className="flex items-center justify-between gap-3 rounded-md px-3 py-2 text-xs"
                    style={{
                      border: "1px solid var(--pisa-page-line)",
                      background: "var(--pisa-page-subtle)",
                    }}
                  >
                    <span className="font-medium pisa-text-secondary">{k}</span>
                    <Text copyable={{ text: String(v) }} className="pisa-mono">
                      {String(v)}
                    </Text>
                  </div>
                ))}
              </div>
            </div>
          </section>
        ) : null}

  </Space>;
}
