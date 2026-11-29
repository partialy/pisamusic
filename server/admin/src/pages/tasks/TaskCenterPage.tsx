import { Button, Card, Col, Row, Statistic, Typography } from "antd";
import { CloudUploadOutlined, RocketOutlined } from "@ant-design/icons";
import { adminCardClasses } from "../../constants/theme";
import { useCloudMusicUploadQueue } from "../../state/CloudMusicUploadQueueContext";
import { useReleasePublishQueue } from "../../state/ReleasePublishQueueContext";

const { Paragraph, Text } = Typography;

export default function TaskCenterPage() {
  const { stats: uploadStats, openQueueView } = useCloudMusicUploadQueue();
  const { stats: releaseStats, openQueueModal } = useReleasePublishQueue();

  return (
    <div className="space-y-4">
      <Card bordered={false} className={adminCardClasses}>
        <Paragraph type="secondary" className="!mb-0">
          集中查看网盘音乐上传与版本发布的后台任务。队列在切换菜单或关闭弹窗后仍继续执行，右下角悬浮状态条依然保留；本页提供统一入口。
        </Paragraph>
      </Card>

      <Row gutter={[16, 16]}>
        <Col xs={24} lg={12}>
          <Card
            bordered={false}
            className={adminCardClasses}
            title={
              <div className="flex items-center gap-2">
                <CloudUploadOutlined className="text-blue-500 text-lg" />
                <span className="text-lg font-bold text-slate-800">网盘音乐上传任务</span>
              </div>
            }
            extra={
              <Button type="primary" icon={<CloudUploadOutlined />} onClick={openQueueView}>
                查看队列
              </Button>
            }
          >
            <Row gutter={12}>
              <Col span={8}>
                <Statistic title="总任务" value={uploadStats.total} />
              </Col>
              <Col span={8}>
                <Statistic title="进行中" value={uploadStats.active} valueStyle={{ color: "#2563eb" }} />
              </Col>
              <Col span={8}>
                <Statistic title="失败" value={uploadStats.failed} valueStyle={{ color: "#dc2626" }} />
              </Col>
            </Row>
            <Paragraph type="secondary" className="!mb-0 !mt-3 text-xs">
              已完成 {uploadStats.completed} 项。上传任务由浏览器本地解析标签后入队，关闭页面前请确认关键任务已完成。
            </Paragraph>
          </Card>
        </Col>

        <Col xs={24} lg={12}>
          <Card
            bordered={false}
            className={adminCardClasses}
            title={
              <div className="flex items-center gap-2">
                <RocketOutlined className="text-emerald-500 text-lg" />
                <span className="text-lg font-bold text-slate-800">版本发布任务</span>
              </div>
            }
            extra={
              <Button type="primary" icon={<RocketOutlined />} onClick={openQueueModal}>
                查看队列
              </Button>
            }
          >
            <Row gutter={12}>
              <Col span={8}>
                <Statistic title="总任务" value={releaseStats.total} />
              </Col>
              <Col span={8}>
                <Statistic title="进行中" value={releaseStats.active} valueStyle={{ color: "#2563eb" }} />
              </Col>
              <Col span={8}>
                <Statistic title="失败" value={releaseStats.failed} valueStyle={{ color: "#dc2626" }} />
              </Col>
            </Row>
            <Paragraph type="secondary" className="!mb-0 !mt-3 text-xs">
              已完成 {releaseStats.completed} 项。发布任务在后台并发直传并自动启用版本，历史记录仍在「版本发布」页。
            </Paragraph>
          </Card>
        </Col>
      </Row>

      <Text type="secondary" className="text-xs">
        提示：悬浮状态条与任务中心入口指向同一队列，保留悬浮条是为了不打断现有上传/发布流程。
      </Text>
    </div>
  );
}
