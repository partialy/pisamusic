import { useEffect, useState } from "react";
import { Alert, Button, Collapse, Descriptions, Modal, Skeleton, Tag } from "antd";
import { ExperimentOutlined } from "@ant-design/icons";
import { runSubmissionDiagnostic, type SubmissionDiagnostic } from "../../api/musicCredentials";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";

const loginLabels = {
  valid: { text: "有效", color: "success" },
  expired: { text: "已过期", color: "error" },
  invalid: { text: "凭据无效", color: "error" },
  unavailable: { text: "暂无法确认", color: "warning" },
};
const membershipLabels = {
  passed: { text: "VIP 有效", color: "success" },
  no_vip: { text: "非 VIP", color: "error" },
  expired: { text: "已过期", color: "error" },
  unknown: { text: "暂无法确认", color: "warning" },
};
const time = (value: number) => new Date(value).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false });

export default function SubmissionDiagnosticModal({ id, onClose }: { id: string; onClose: () => void }) {
  const [result, setResult] = useState<SubmissionDiagnostic>();
  const [error, setError] = useState("");
  const [checking, setChecking] = useState(true);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const request = new AbortController();
    void runSubmissionDiagnostic(id, request.signal)
      .then(data => { if (!request.signal.aborted) setResult(data); })
      .catch((err: unknown) => {
        if (!request.signal.aborted) setError(err instanceof Error ? err.message : "投稿检查失败");
      })
      .finally(() => { if (!request.signal.aborted) setChecking(false); });
    return () => request.abort();
  }, [id, attempt]);

  function retry() {
    setChecking(true);
    setResult(undefined);
    setError("");
    setAttempt(value => value + 1);
  }

  const membership = result && membershipLabels[result.loginStatus === "valid" ? result.membershipStatus : "unknown"];

  return (
    <Modal open width={MODAL_WIDTH.md} onCancel={onClose}
      title={<ModalTitle title="投稿凭据检查" icon={<ExperimentOutlined />} />}
      footer={[
        <Button key="retry" disabled={result?.autoApproved} loading={checking} onClick={retry}>重新检查</Button>,
        <Button key="close" type="primary" onClick={onClose}>关闭</Button>,
      ]}>
      <div className={MODAL_BODY_SCROLL_CLASS}>
        {error && <Alert type="error" showIcon message={error} />}
        {checking && <Skeleton active paragraph={{ rows: 3 }} />}
        {result && membership && <>
          {result.autoApproved&&<Alert type="success" showIcon message="复检通过，已按当前策略自动审核入库" />}
          <Descriptions title="实时检查结果" bordered size="small" column={1}>
            <Descriptions.Item label="账号登录">
              <Tag color={loginLabels[result.loginStatus].color}>{loginLabels[result.loginStatus].text}</Tag>
              {result.loginMessage}
            </Descriptions.Item>
            <Descriptions.Item label="VIP 校验">
              <Tag color={membership.color}>{membership.text}</Tag>
              {result.loginStatus === "valid" ? result.membershipReason : "需先确认登录有效"}
            </Descriptions.Item>
            <Descriptions.Item label="账号 ID">{result.accountId ?? "未获取"}</Descriptions.Item>
            {result.vipExpiresAt !== null && <Descriptions.Item label="会员到期">{time(result.vipExpiresAt)}</Descriptions.Item>}
            <Descriptions.Item label="检查时间">{time(result.checkedAt)} · {result.durationMs} ms</Descriptions.Item>
          </Descriptions>
          <section className="mt-3 space-y-2" aria-label="上游原始响应">
            <h3 className="font-semibold">上游原始响应</h3>
            {result.steps.length ? (
              <Collapse
                defaultActiveKey={result.steps.flatMap((step, index) =>
                  step.httpStatus === null || step.httpStatus >= 400 || result.loginStatus === "expired" ? [String(index)] : [])}
                items={result.steps.map((step, index) => ({
                  key: String(index),
                  label: <span className="break-all">{step.path} · {step.httpStatus === null ? "未收到响应" : `HTTP ${step.httpStatus}`}</span>,
                  children: <>
                    {step.error && <div className="pisa-text-secondary">{step.error}</div>}
                    {(() => {
                      const headerLines = [
                        ...Object.entries(step.headers ?? {}).filter(([k]) => k.toLowerCase() !== "set-cookie").map(([k, v]) => k + ": " + v),
                        ...(step.setCookies ?? []).map(v => "Set-Cookie: " + v),
                      ];
                      const bodyText = step.body == null ? "" : typeof step.body === "string" ? step.body : JSON.stringify(step.body, null, 2);
                      const fullText = [headerLines.join("\n"), bodyText].filter(Boolean).join("\n\n");
                      return fullText ? (
                        <pre className="pisa-mono m-0 max-h-80 overflow-auto whitespace-pre-wrap break-all">{fullText}</pre>
                      ) : <div className="pisa-text-secondary">{step.truncated ? "响应已截断" : "无响应内容"}</div>;
                    })()}
                  </>,
                }))}
              />
            ) : <div className="pisa-text-secondary">本次检查没有发出上游请求</div>}
          </section>
        </>}
      </div>
    </Modal>
  );
}
