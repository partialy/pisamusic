import { Button, Modal } from "antd";
import { NotificationOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { PmDocPreview } from "../pmDoc/PmDocPreview";
import type { Announcement } from "../../types/config";

type Props = {
  announcement: Announcement;
  open: boolean;
  onClose: () => void;
};

export default function AnnouncementPreviewModal({ announcement, open, onClose }: Props) {
  return (
    <Modal
      open={open}
      centered
      width={MODAL_WIDTH.md}
      title={<ModalTitle icon={<NotificationOutlined className="text-indigo-500" />} title="公告预览" />}
      onCancel={onClose}
      footer={[
        <Button key="close" type="primary" onClick={onClose}>
          关闭预览
        </Button>,
      ]}
      destroyOnClose
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <PmDocPreview
          doc={announcement.content}
          title="系统公告"
          subtitle={`${announcement.publisher || "PisaMusic Team"} · ${announcement.time || "刚刚"}`}
          footer={
            <>
              {announcement.showGotoButton && announcement.gotoAction && <Button size="small">前往</Button>}
              <Button size="small" type="primary">
                {announcement.confirmText || "我知道了"}
              </Button>
            </>
          }
        />
      </div>
    </Modal>
  );
}
