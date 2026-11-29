import { useCallback, useEffect, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { Button, Card, Empty, Segmented, Select, Typography } from "antd";
import { MessageOutlined, SendOutlined } from "@ant-design/icons";
import {
  deleteDirectMessage,
  fetchAdminUsers,
  fetchDesktopDevices,
  fetchDevices,
  fetchDirectMessages,
} from "../../api/client";
import type { AdminDirectMessagePage, DirectMessageTargetKind } from "../../types/config";
import { adminCardClasses } from "../../constants/theme";
import UserDirectMessagesPanel from "../../components/user/UserDirectMessagesPanel";
import DirectMessageComposeModal from "../../components/modals/DirectMessageComposeModal";
import { useDirectMessageComposer } from "../../hooks/useDirectMessageComposer";

const { Text } = Typography;

const EMPTY_PAGE: AdminDirectMessagePage = {
  list: [],
  total: 0,
  offset: 0,
  limit: 30,
  hasMore: false,
};

type Option = { value: string; label: string };

export default function MessagesPage() {
  const [searchParams] = useSearchParams();
  const [targetKind, setTargetKind] = useState<DirectMessageTargetKind>("user");
  const [targetId, setTargetId] = useState<string | undefined>(
    searchParams.get("userId") ?? undefined,
  );
  const [options, setOptions] = useState<Option[]>([]);
  const [optionsLoading, setOptionsLoading] = useState(false);
  const [page, setPage] = useState<AdminDirectMessagePage>(EMPTY_PAGE);
  const [offset, setOffset] = useState(0);
  const [loading, setLoading] = useState(false);

  const loadOptions = useCallback(async () => {
    setOptionsLoading(true);
    try {
      if (targetKind === "user") {
        const result = await fetchAdminUsers({ offset: 0, limit: 100 });
        setOptions(
          result.list.map((user) => ({
            value: user.id,
            label: `${user.username || "未命名账号"}${user.email ? ` · ${user.email}` : ""}`,
          })),
        );
      } else if (targetKind === "android_device") {
        const result = await fetchDevices({ offset: 0, limit: 100 });
        setOptions(
          result.list.map((device) => ({
            value: device.id,
            label: `${device.deviceName || device.model || "Android 设备"}${device.fingerprint ? ` · ${device.fingerprint.slice(0, 8)}` : ""}`,
          })),
        );
      } else {
        const result = await fetchDesktopDevices({ offset: 0, limit: 100 });
        setOptions(
          result.list.map((device) => ({
            value: device.id,
            label: `${device.hostname || device.deviceName || "PC 设备"}${device.fingerprint ? ` · ${device.fingerprint.slice(0, 8)}` : ""}`,
          })),
        );
      }
    } finally {
      setOptionsLoading(false);
    }
  }, [targetKind]);

  useEffect(() => {
    void loadOptions();
  }, [loadOptions]);

  const handleTargetKindChange = (kind: DirectMessageTargetKind) => {
    if (kind === targetKind) return;
    setTargetKind(kind);
    setTargetId(undefined);
    setPage(EMPTY_PAGE);
    setOffset(0);
  };

  const loadMessages = useCallback(async () => {
    if (!targetId) {
      setPage(EMPTY_PAGE);
      return;
    }
    setLoading(true);
    try {
      setPage(
        await fetchDirectMessages({ targetKind, targetId, offset, limit: 30 }),
      );
    } finally {
      setLoading(false);
    }
  }, [targetKind, targetId, offset]);

  useEffect(() => {
    void loadMessages();
  }, [loadMessages]);

  const handleDelete = async (id: string) => {
    await deleteDirectMessage(id);
    await loadMessages();
  };

  const composer = useDirectMessageComposer(async () => {
    await loadMessages();
  });

  const selectedLabel = options.find((option) => option.value === targetId)?.label ?? targetId ?? "";

  return (
    <>
      <Card
        bordered={false}
        className={adminCardClasses}
        title={
          <div className="flex items-center gap-2">
            <MessageOutlined className="text-blue-500 text-lg" />
            <span className="text-lg font-bold text-slate-800">私信中心</span>
          </div>
        }
      >
        <div className="space-y-4">
          <div className="flex flex-wrap items-center gap-3">
            <Segmented<DirectMessageTargetKind>
              value={targetKind}
              onChange={handleTargetKindChange}
              options={[
                { label: "用户", value: "user" },
                { label: "Android 设备", value: "android_device" },
                { label: "PC 设备", value: "desktop_device" },
              ]}
            />
            <Select
              allowClear
              showSearch
              placeholder="选择目标"
              value={targetId}
              loading={optionsLoading}
              options={options}
              optionFilterProp="label"
              style={{ width: 340, maxWidth: "100%" }}
              onChange={(value) => {
                setTargetId(value);
                setOffset(0);
              }}
            />
            <Button
              type="primary"
              icon={<SendOutlined />}
              disabled={!targetId}
              onClick={() =>
                targetId &&
                composer.openComposer({ kind: targetKind, id: targetId, label: selectedLabel })
              }
            >
              发送私信
            </Button>
            <Text type="secondary" className="text-xs">
              按目标查询已有私信，不新增后端接口。
            </Text>
          </div>

          {targetId ? (
            <UserDirectMessagesPanel
              page={page}
              loading={loading}
              onPageChange={setOffset}
              onDelete={(id) => void handleDelete(id)}
            />
          ) : (
            <Empty description="请先选择私信目标" />
          )}
        </div>
      </Card>

      {composer.target && (
        <DirectMessageComposeModal
          target={composer.target}
          sending={composer.sending}
          onCancel={composer.closeComposer}
          onSubmit={composer.submit}
        />
      )}
    </>
  );
}
