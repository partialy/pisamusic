import type { ReactNode } from "react";
import { Button, Card, Space, Tag } from "antd";
import { SaveOutlined } from "@ant-design/icons";
import { adminCardClasses } from "../../constants/theme";

type Props = {
  title: ReactNode;
  dirty: boolean;
  saving: boolean;
  saveText: string;
  onSave: () => void;
  children: ReactNode;
};

export default function SystemSectionCard({
  title,
  dirty,
  saving,
  saveText,
  onSave,
  children,
}: Props) {
  return (
    <Card
      bordered={false}
      className={adminCardClasses}
      title={title}
      extra={
        <Space>
          {dirty ? (
            <Tag color="warning" className="!mr-0">未保存修改</Tag>
          ) : (
            <Tag color="success" className="!mr-0">已同步</Tag>
          )}
          <Button
            type="primary"
            icon={<SaveOutlined />}
            disabled={!dirty}
            loading={saving}
            onClick={onSave}
          >
            {saveText}
          </Button>
        </Space>
      }
    >
      {children}
    </Card>
  );
}
