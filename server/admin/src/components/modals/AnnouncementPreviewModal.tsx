import { Button, Modal } from "antd";
import { NotificationOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import AnnouncementPreview from "../announcements/AnnouncementPreview";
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
      footer={[<Button key="close" type="primary" onClick={onClose}>关闭预览</Button>]}
      destroyOnClose
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <AnnouncementPreview announcement={announcement} />
      </div>
    </Modal>
  );
}
