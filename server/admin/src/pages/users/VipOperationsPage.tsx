import { useState } from "react";
import { Button, Card, message, Typography } from "antd";
import { TrophyOutlined } from "@ant-design/icons";
import BatchVipModal from "../../components/modals/BatchVipModal";
import { adminCardClasses } from "../../constants/theme";

const { Paragraph, Text } = Typography;

export default function VipOperationsPage() {
  const [open, setOpen] = useState(false);

  return (
    <>
      <Card
        bordered={false}
        className={adminCardClasses}
        title={
          <div className="flex items-center gap-2">
            <TrophyOutlined className="text-amber-500 text-lg" />
            <span className="text-lg font-bold text-slate-800">VIP 批量运营</span>
          </div>
        }
      >
        <Paragraph type="secondary">
          按邮箱或账号 ID 批量查询用户，并在确认后叠加 VIP 时长或升档。两步操作：先查询匹配账号，再确认赋予；已存在的 VIP 时长会叠加，不会覆盖。
        </Paragraph>
        <Paragraph>
          <Text type="secondary">提示：</Text>
          单次操作前请核对账号列表；用户资料中的 VIP 档位选择已隐藏，统一通过本页维护。
        </Paragraph>
        <Button type="primary" icon={<TrophyOutlined />} onClick={() => setOpen(true)}>
          打开批量赋予 VIP
        </Button>
      </Card>

      <BatchVipModal
        open={open}
        onClose={() => setOpen(false)}
        onSuccess={() => void message.success("VIP 批量赋予完成")}
      />
    </>
  );
}
