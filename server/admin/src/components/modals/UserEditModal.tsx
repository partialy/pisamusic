import { useEffect, useState } from "react";
import {
  Avatar,
  DatePicker,
  Form,
  Input,
  InputNumber,
  Modal,
  Select,
  Switch,
  Typography,
} from "antd";
import { UserOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { fetchTierPolicies } from "../../api/songDownloads";
import type { AdminUserListItem, AdminUserUpdatePayload } from "../../types/config";
import type { VipTierConfig } from "../../types/songDownloads";

const { Text } = Typography;

type Props = {
  user: AdminUserListItem;
  themeColor: string;
  saving: boolean;
  onClose: () => void;
  onSave: (payload: AdminUserUpdatePayload) => void;
};

type FormValues = {
  nickname: string;
  username: string;
  email: string;
  vipEnabled: boolean;
  vipLevel: number;
  vipExpiresAt?: dayjs.Dayjs | null;
};

const LOGIN_USERNAME_RE = /^[A-Za-z0-9_\-\u4e00-\u9fa5]{2,32}$/;

function validateAdminLoginUsername(_: unknown, value: string): Promise<void> {
  const trimmed = (value || "").trim();
  if (!trimmed) return Promise.reject(new Error("请输入登录名"));
  if (trimmed.includes("@")) return Promise.reject(new Error("登录名不能包含 @ 符号"));
  if (/^\d{11}$/.test(trimmed)) return Promise.reject(new Error("登录名不能为纯 11 位数字"));
  if (!LOGIN_USERNAME_RE.test(trimmed)) {
    return Promise.reject(new Error("登录名需为 2-32 位中文、字母、数字、下划线或短横线"));
  }
  return Promise.resolve();
}

export default function UserEditModal({ user, saving, onClose, onSave }: Props) {
  const [form] = Form.useForm<FormValues>();
  const vipEnabled = Form.useWatch("vipEnabled", form);
  const [tiers, setTiers] = useState<VipTierConfig[]>([]);

  useEffect(() => {
    fetchTierPolicies()
      .then((res) => setTiers(res.vipTiers))
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    form.setFieldsValue({
      nickname: user.nickname?.trim() || user.username,
      username: user.username,
      email: user.email,
      vipEnabled: user.vipEnabled,
      vipLevel: user.vipLevel ?? 1,
      vipExpiresAt: user.vipExpiresAt ? dayjs(user.vipExpiresAt) : undefined,
    });
  }, [user, form]);

  const handleFinish = (values: FormValues) => {
    let vipExpiresAt: number | null = null;
    if (values.vipEnabled) {
      if (!values.vipExpiresAt || values.vipExpiresAt.valueOf() <= Date.now()) {
        form.setFields([
          {
            name: "vipExpiresAt",
            errors: ["启用 VIP 时，请选择晚于当前时间的到期时间"],
          },
        ]);
        return;
      }
      vipExpiresAt = values.vipExpiresAt.valueOf();
    }

    onSave({
      nickname: values.nickname.trim(),
      username: values.username.trim(),
      email: values.email.trim(),
      vipEnabled: Boolean(values.vipEnabled),
      vipLevel: Math.max(1, Math.trunc(Number(values.vipLevel) || 1)),
      vipExpiresAt,
    });
  };

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={
            <Avatar
              size={36}
              src={user.avatarUrl || user.avatar}
              icon={<UserOutlined />}
              className="border border-slate-200 shadow-sm"
            />
          }
          title="编辑用户资料"
          idText={user.id}
        />
      }
      width={MODAL_WIDTH.md}
      onCancel={onClose}
      onOk={() => form.submit()}
      confirmLoading={saving}
      okText="保存修改"
      cancelText="取消"
      destroyOnClose
    >
      <Form
        form={form}
        layout="vertical"
        onFinish={handleFinish}
        className="pt-2 max-h-[calc(85vh-120px)] overflow-y-auto pr-1"
      >
        <Form.Item
          label="昵称"
          name="nickname"
          extra="对外展示名称，允许重复"
          rules={[
            { required: true, whitespace: true, message: "请输入昵称" },
            { max: 32, message: "昵称长度不能超过 32 位" },
          ]}
        >
          <Input placeholder="请输入昵称" maxLength={32} allowClear />
        </Form.Item>

        <Form.Item
          label="登录名"
          name="username"
          extra="全库不区分大小写唯一；禁止包含 @ 或纯 11 位数字；管理员修改不受每日 5 次限制"
          rules={[{ validator: validateAdminLoginUsername }]}
        >
          <Input placeholder="请输入登录名" maxLength={32} allowClear />
        </Form.Item>

        <Form.Item
          label="邮箱地址"
          name="email"
          rules={[
            { required: true, message: "请输入邮箱地址" },
            { type: "email", message: "请输入有效的邮箱格式" },
          ]}
        >
          <Input placeholder="请输入邮箱" allowClear />
        </Form.Item>

        <div
          className="mb-4 rounded-lg p-4"
          style={{
            border: "1px solid var(--pisa-page-line)",
            background: "var(--pisa-page-subtle)",
          }}
        >
          <div className="flex items-center justify-between gap-3">
            <div>
              <Text strong className="text-sm">
                PisaMusic VIP 特权
              </Text>
              <Text type="secondary" className="block text-xs">
                开启后将在到期时间前享有系统账号 VIP 权益与对应等级下载配额（等级对前端隐藏）
              </Text>
            </div>
            <Form.Item name="vipEnabled" valuePropName="checked" className="!mb-0">
              <Switch />
            </Form.Item>
          </div>

          {vipEnabled && (
            <div
              className="mt-4 grid grid-cols-1 sm:grid-cols-2 gap-3 pt-4"
              style={{ borderTop: "1px solid var(--pisa-page-line)" }}
            >
              <Form.Item
                label="隐性 VIP 等级"
                name="vipLevel"
                rules={[{ required: true, message: "请设置 VIP 等级" }]}
                className="!mb-0"
              >
                {tiers.length > 0 ? (
                  <Select
                    options={tiers.map((t) => ({
                      value: t.level,
                      label: `${t.level} 档（${t.name}）`,
                    }))}
                  />
                ) : (
                  <InputNumber min={1} max={1000} precision={0} className="w-full" />
                )}
              </Form.Item>

              <Form.Item
                label="VIP 到期时间"
                name="vipExpiresAt"
                rules={[{ required: true, message: "请选择 VIP 到期时间" }]}
                className="!mb-0"
              >
                <DatePicker
                  showTime
                  format="YYYY-MM-DD HH:mm:ss"
                  placeholder="请选择到期时间"
                  className="w-full"
                  disabledDate={(current) =>
                    current && current.valueOf() < dayjs().startOf("day").valueOf()
                  }
                />
              </Form.Item>
            </div>
          )}
        </div>
      </Form>
    </Modal>
  );
}
