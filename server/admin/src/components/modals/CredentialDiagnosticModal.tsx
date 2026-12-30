import { useEffect, useRef, useState } from "react";
import { Alert, Avatar, Button, Collapse, Descriptions, Empty, Modal, Skeleton, Tag } from "antd";
import { ExperimentOutlined, UserOutlined } from "@ant-design/icons";
import {
  getCredentialDiagnostic,
  getCredentialDiagnosticResponse,
  runCredentialDiagnostic,
  type CredentialDiagnosticMode,
  type CredentialDeviceSummary,
  type CredentialAuthorization,
  type CredentialDiagnosticResult,
  type CredentialDiagnosticSnapshotState,
  type CredentialDiagnosticStep,
  type CredentialRow,
} from "../../api/musicCredentials";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import DiagnosticSnapshotPanel from "../musicCredentials/DiagnosticSnapshotPanel";
import VipDetailTable, { formatBeijingTime } from "../musicCredentials/VipDetailTable";

const labels: Record<CredentialDiagnosticResult["status"], { text: string; color: string }> = {
  valid: { text: "有效", color: "success" },
  expired: { text: "已过期", color: "error" },
  invalid: { text: "凭据无效", color: "error" },
  partial: { text: "部分资料已获取", color: "warning" },
  unavailable: { text: "暂无法确认", color: "warning" },
};

function formatResponse(step: CredentialDiagnosticStep) {
  const response = step.response;
  if (!response) return step.error ?? "未收到上游响应";
  return [
    "HTTP " + response.status,
    ...Object.entries(response.headers)
      .filter(([key]) => key.toLowerCase() !== "set-cookie")
      .map(([key, value]) => key + ": " + value),
    ...response.setCookies.map(value => "Set-Cookie: " + value),
    "",
    response.body,
    ...(response.truncated ? ["", "[响应已截断或读取中断]"] : []),
    ...(step.error ? ["", step.error] : []),
  ].join("\n");
}

export function CredentialDiagnosticModal({ row, onClose }: { row: CredentialRow; onClose: () => void }) {
  const [device,setDevice]=useState<CredentialDeviceSummary|null>(null);
  const [authorization,setAuthorization]=useState<CredentialAuthorization|null>(row.authorization??null);
  const [snapshot, setSnapshot] = useState<CredentialDiagnosticSnapshotState>({
    current: row.diagnostic_data_json ?? null,
    previous: row.prev_diagnostic_data_json ?? null,
    updatedAt: row.diagnostic_updated_at ?? null,
  });
  const [result, setResult] = useState<CredentialDiagnosticResult | null>(null);
  const [loading, setLoading] = useState(true);
  const [testing, setTesting] = useState<CredentialDiagnosticMode>();
  const [error, setError] = useState("");
  const [raw, setRaw] = useState<{ checkedAt: number; steps: CredentialDiagnosticStep[]; error: string }>();
  const activeTest = useRef<AbortController>();

  useEffect(() => {
    const request = new AbortController();
    getCredentialDiagnostic(row.id, request.signal)
      .then((data) => {
        if (!request.signal.aborted) {
          setResult(data.lastResult);
          setDevice(data.device??null);
          setAuthorization(data.authorization??null);
          if (data.diagnosticSnapshot) setSnapshot(data.diagnosticSnapshot);
        }
      })
      .catch((err) => { if (!request.signal.aborted) setError(err instanceof Error ? err.message : "读取上次检测结果失败"); })
      .finally(() => { if (!request.signal.aborted) setLoading(false); });
    return () => {
      request.abort();
      activeTest.current?.abort();
    };
  }, [row.id]);

  const checkedAt = result?.checkedAt;
  useEffect(() => {
    if (checkedAt === undefined) return;
    const request = new AbortController();
    getCredentialDiagnosticResponse(row.id, checkedAt, request.signal)
      .then((data) => { if (!request.signal.aborted) setRaw({ checkedAt, steps: data.steps, error: "" }); })
      .catch((err) => {
        if (!request.signal.aborted) setRaw({ checkedAt, steps: [], error: err instanceof Error ? err.message : "读取上游原始响应失败" });
      });
    return () => request.abort();
  }, [row.id, checkedAt]);

  async function test(mode: CredentialDiagnosticMode) {
    if (loading || activeTest.current) return;
    const request = new AbortController();
    activeTest.current = request;
    setTesting(mode);
    setError("");
    try {
      const outcome = await runCredentialDiagnostic(row.id, mode, request.signal);
      if (!request.signal.aborted) {
        setResult(outcome);
        const data = await getCredentialDiagnostic(row.id, request.signal);
        if (!request.signal.aborted) {
          setDevice(data.device??null);
          setAuthorization(data.authorization??null);
          if (data.diagnosticSnapshot) setSnapshot(data.diagnosticSnapshot);
        }
      }
    } catch (err) {
      if (!request.signal.aborted) setError(err instanceof Error ? err.message : "检测请求失败");
    } finally {
      activeTest.current = undefined;
      if (!request.signal.aborted) setTesting(undefined);
    }
  }

  const profile = result?.profile;
  return (
    <Modal
      open
      width={MODAL_WIDTH.md}
      title={<ModalTitle icon={<ExperimentOutlined />} title="账号检测" />}
      onCancel={onClose}
      footer={[
        <Button key="login" type="primary" loading={testing === "login"} disabled={loading || testing === "profile"} onClick={() => void test("login")}>
          立即测试
        </Button>,
        <Button key="profile" loading={testing === "profile"} disabled={loading || testing === "login"} onClick={() => void test("profile")}>
          测试用户信息
        </Button>,
        <Button key="close" onClick={onClose}>关闭</Button>,
      ]}
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <div className="pisa-text-secondary break-all">{row.name}</div>
        {error && <Alert type="error" showIcon message={error} />}
        {loading ? <Skeleton active paragraph={{ rows: 2 }} /> : result ? (
          <Descriptions size="small" column={1} bordered title="上次检测结果">
            <Descriptions.Item label="检测时间">{formatBeijingTime(result.checkedAt)}</Descriptions.Item>
            <Descriptions.Item label="检测项目">{result.mode === "login" ? "登录状态" : "用户信息"}</Descriptions.Item>
            <Descriptions.Item label="结果"><Tag color={labels[result.status].color}>{labels[result.status].text}</Tag>{result.message}</Descriptions.Item>
            {result.httpStatus !== undefined && <Descriptions.Item label="上游状态码">{result.httpStatus}</Descriptions.Item>}
            {profile && (
              <>
                <Descriptions.Item label="账号 ID">{profile.accountId}</Descriptions.Item>
                <Descriptions.Item label="昵称"><span className="break-all">{profile.nickname ?? "未获取"}</span></Descriptions.Item>
                <Descriptions.Item label="头像">
                  {profile.avatarUrl ? <Avatar icon={<UserOutlined />} src={<img alt="账号头像" referrerPolicy="no-referrer" src={profile.avatarUrl} />} /> : "未获取"}
                </Descriptions.Item>
                <Descriptions.Item label="音乐会员">{profile.isVip === null ? "未确认" : profile.isVip ? "VIP" : "非 VIP"}</Descriptions.Item>
                <Descriptions.Item label="VIP 明细"><VipDetailTable items={profile.vipDetails} /></Descriptions.Item>
              </>
            )}
          </Descriptions>
        ) : !error && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无检测结果" />}
        {authorization&&<Descriptions title="授权来源与稳定性" size="small" bordered column={2}>
          <Descriptions.Item label="登录方式">{authorization.loginMode==="client_login"?"客户端登录":authorization.loginMode==="server_login"?"Server 登录":"历史未知"}</Descriptions.Item>
          <Descriptions.Item label="刷新责任方">Server</Descriptions.Item>
          <Descriptions.Item label="投稿来源">{({pm:"Pisa Music手机端",yixi:"Pisa Music桌面端",server:"Server"} as Record<string,string>)[authorization.submissionSource]??"未知"}</Descriptions.Item>
          <Descriptions.Item label="DFID 来源">{({client_provided:"客户端提供",server_session:"Server 授权",server_registered:"Server 注册",existing:"已有绑定"} as Record<string,string>)[authorization.dfidOrigin]??"未知"}</Descriptions.Item>
          <Descriptions.Item label="授权时间">{new Date(authorization.authorizedAt).toLocaleString("zh-CN")}</Descriptions.Item>
          <Descriptions.Item label="最近有效">{authorization.lastValidAt?new Date(authorization.lastValidAt).toLocaleString("zh-CN"):"—"}</Descriptions.Item>
          <Descriptions.Item label="首次确认失效">{authorization.firstInvalidAt?new Date(authorization.firstInvalidAt).toLocaleString("zh-CN"):"—"}</Descriptions.Item>
          <Descriptions.Item label="刷新成功/失败">{authorization.refreshSuccessCount} / {authorization.refreshFailureCount}</Descriptions.Item>
          <Descriptions.Item label="DFID 变更次数">{authorization.dfidChangeCount}</Descriptions.Item>
          <Descriptions.Item label="已观察有效时长">{authorization.observedValidMs===null?"—":(authorization.observedValidMs/86400000).toFixed(1)+" 天"}</Descriptions.Item>
        </Descriptions>}
        {(row.source==="kg"||row.source==="kg-lite") && <Descriptions size="small" column={1} bordered title="账号设备信息">
          <Descriptions.Item label="DFID">{device?.dfid ?? device?.maskedDfid ?? "尚未绑定"}</Descriptions.Item>
          <Descriptions.Item label="绑定状态"><Tag color={device?"success":"default"}>{device?"独立绑定":"待首次注册"}</Tag></Descriptions.Item>
          {device&&<><Descriptions.Item label="注册时间">{new Date(device.registeredAt).toLocaleString("zh-CN",{hour12:false})}</Descriptions.Item><Descriptions.Item label="最近使用">{new Date(device.lastUsedAt).toLocaleString("zh-CN",{hour12:false})}</Descriptions.Item></>}
        </Descriptions>}
        <section className="space-y-2">
          <h3 className="font-semibold">检测识别快照（主表持久化）</h3>
          <DiagnosticSnapshotPanel snapshot={snapshot} />
        </section>
        {result && (
          <section className="space-y-2" aria-label="上游原始响应">
            <h3 className="font-semibold">上游原始响应</h3>
            {!raw || raw.checkedAt !== checkedAt ? <Skeleton active paragraph={{ rows: 1 }} /> : raw.error ? (
              <Alert type="error" showIcon message={raw.error} />
            ) : raw.steps.length ? (
              <Collapse
                key={checkedAt}
                items={raw.steps.map((step, index) => ({
                  key: String(index),
                  label: <span className="break-all">{step.path} · {step.response ? `HTTP ${step.response.status}` : "未收到响应"}</span>,
                  children: <pre className="pisa-mono whitespace-pre-wrap break-all max-h-80 overflow-auto select-text m-0">{formatResponse(step)}</pre>,
                }))}
              />
            ) : <div className="pisa-text-secondary">这条检测记录没有保存原始响应</div>}
          </section>
        )}
      </div>
    </Modal>
  );
}
