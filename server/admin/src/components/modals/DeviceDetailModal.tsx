import DeviceInstancePanel from "../user/DeviceInstancePanel";
import UserDeviceAuditPanel from "../user/UserDeviceAuditPanel";
import {
  Avatar,
  Button,
  Descriptions,
  Modal,
  Space,
  Tag,
  Typography,
} from "antd";
import { LaptopOutlined, MobileOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type {
  AdminDirectMessagePage,
  DesktopDeviceInfo,
  DeviceInfo,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";
import UserDeviceRelationsPanel from "../user/UserDeviceRelationsPanel";
import UserDirectMessagesPanel from "../user/UserDirectMessagesPanel";

const { Text } = Typography;

type Props = {
  device: DeviceInfo | DesktopDeviceInfo | null;
  messagesPage: AdminDirectMessagePage;
  messagesLoading: boolean;
  onMessagesPageChange: (offset: number) => void;
  onDeleteMessage: (id: string) => void;
  onClose: () => void;
};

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

export default function DeviceDetailModal({
  device,
  messagesPage,
  messagesLoading,
  onMessagesPageChange,
  onDeleteMessage,
  onClose,
}: Props) {
  if (!device) return null;

  const desktop = isDesktopDevice(device);
  const title = desktop
    ? `${device.deviceName} / ${device.hostname}`
    : `${device.brand} ${device.model}`;
  const subtitle = desktop
    ? `${device.osName} ${device.osVersion} (${device.platform} ${device.arch})`
    : `${device.deviceName} (Android ${device.osVersion} / SDK ${device.sdkVersion})`;

  const extras = Object.entries(device.extraInfo || {});

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={
            <Avatar
              size={34}
              icon={desktop ? <LaptopOutlined /> : <MobileOutlined />}
              style={{ backgroundColor: "var(--pisa-shell-accent, #1677ff)" }}
            />
          }
          title={title}
          idText={device.id}
        />
      }
      width={MODAL_WIDTH.xl}
      onCancel={onClose}
      footer={[
        <Button key="close" type="primary" onClick={onClose}>
          关闭
        </Button>,
      ]}
      destroyOnClose
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <div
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

        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h4 className="pisa-panel-title">关联账户</h4>
          </div>
          <div className="pisa-panel-body">
            <UserDeviceRelationsPanel
              path={`/api/admin/${desktop ? "desktop-device" : "device"}/${encodeURIComponent(device.id)}/users`}
              mode="accounts"
            />
          </div>
        </section>

        <section className="pisa-panel">
          <div className="pisa-panel-head"><h4 className="pisa-panel-title">设备审计日志</h4></div>
          <div className="pisa-panel-body"><DeviceInstancePanel key={device.id} path={`/api/admin/${desktop?"desktop-device":"device"}/${encodeURIComponent(device.id)}/instances`}/></div>
          <div className="pisa-panel-body"><UserDeviceAuditPanel key={device.id} path={`/api/admin/${desktop?"desktop-device":"device"}/${encodeURIComponent(device.id)}/audit-logs`}/></div>
        </section>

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

        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h4 className="pisa-panel-title">留言记录</h4>
          </div>
          <div className="pisa-panel-body">
            <UserDirectMessagesPanel
              page={messagesPage}
              loading={messagesLoading}
              onPageChange={onMessagesPageChange}
              onDelete={onDeleteMessage}
            />
          </div>
        </section>
      </div>
    </Modal>
  );
}
