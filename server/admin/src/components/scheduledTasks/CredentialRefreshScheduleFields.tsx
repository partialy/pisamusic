import { Button, Form, InputNumber, Select, Space, Tooltip } from "antd";
import { copyRowValue } from "../../hooks/useRowContextMenu";

export const HOUR_MS = 3600000;
const HOURS_PER_DAY = 24;
const MAX_HOURS = 180 * HOURS_PER_DAY;
export const refreshWindowHours = {
  kg: [20 * HOURS_PER_DAY, 26 * HOURS_PER_DAY],
  wy: [30 * HOURS_PER_DAY, 170 * HOURS_PER_DAY],
  qq: [40, 70],
} as const;

export function formatRefreshInterval(ms: number | null | undefined) {
  if (ms == null) return "—";
  const hours = Number(ms) / HOUR_MS;
  return hours % HOURS_PER_DAY === 0 ? hours / HOURS_PER_DAY + " 天" : hours + " 小时";
}

export function RefreshHourCopyButtons() {
  return <Space wrap>
    {[25, 175].map(days => {
      const hours = days * HOURS_PER_DAY;
      return <Tooltip key={days} title={`复制小时数 ${hours}`}>
        <Button htmlType="button" size="small" onMouseDown={event => event.preventDefault()}
          onClick={() => copyRowValue(String(hours))}>{days} 天</Button>
      </Tooltip>;
    })}
  </Space>;
}

const intervalRules = [
  { required: true, message: "请填写执行间隔" },
  { type: "number" as const, min: 1, max: MAX_HOURS, message: "执行间隔须为 1～4320 小时（最长 180 天）" },
];

export default function CredentialRefreshScheduleFields({ scheduleType, interval }: {
  scheduleType: "fixed" | "random"; interval?: number;
}) {
  return <>
    <Form.Item name="scheduleType" label="周期类型">
      <Select options={[{ value: "fixed", label: "固定周期" }, { value: "random", label: "随机周期" }]} />
    </Form.Item>
    <Form.Item label="复制小时数">
      <RefreshHourCopyButtons />
    </Form.Item>
    {scheduleType === "random" ? <div className="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
      <Form.Item name="minInterval" label="最小间隔（小时）" rules={intervalRules}>
        <InputNumber min={1} max={MAX_HOURS} precision={0} className="w-full" />
      </Form.Item>
      <Form.Item name="maxInterval" label="最大间隔（小时）" extra="最长 180 天" dependencies={["minInterval"]}
        rules={[...intervalRules, ({ getFieldValue }) => ({
          validator: (_, value) => value == null || value >= getFieldValue("minInterval")
            ? Promise.resolve() : Promise.reject(new Error("最大间隔不能小于最小间隔")),
        })]}>
        <InputNumber min={1} max={MAX_HOURS} precision={0} className="w-full" />
      </Form.Item>
    </div> : <Form.Item name="interval" label="执行间隔（小时）" rules={intervalRules}
      extra={interval && interval >= HOURS_PER_DAY && interval % HOURS_PER_DAY === 0
        ? formatRefreshInterval(interval * HOUR_MS) + " · 最长 180 天" : "最长 180 天"}>
      <InputNumber min={1} max={MAX_HOURS} precision={0} className="w-full" />
    </Form.Item>}
  </>;
}
