import { useEffect, useRef, useState } from "react";
import { Alert, Button, Divider, Input, InputNumber, Segmented, Skeleton, Space, Switch, Typography } from "antd";
import {
  cancelSourceLogin,
  commitSourceLogin,
  getSourceLoginSettings,
  saveSourceLoginSettings,
  pollSourceLogin,
  sendSourceLoginSms,
  startSourceLogin,
  verifySourceLoginSms,
  type SourceLoginSettings,
  type SourceLogin,
  type LoginSource,
} from "../../api/musicCredentials";

const labels: Record<string, string> = {
  READY: "请输入手机号", WAIT_SCAN: "等待扫码", WAIT_CONFIRM: "已扫码，请在手机确认",
  SMS_SENT: "验证码已发送", ACTION_REQUIRED: "需要官方额外验证，请改用扫码",
  AUTHORIZED: "授权成功，确认保存", EXPIRED: "二维码已过期", REJECTED: "已拒绝授权",
  FAILED: "登录失败，请重新开始", SAVED: "已保存",
};
const titles = { kg: "酷狗音乐", wy: "网易云音乐", qq: "QQ 音乐" };
const sourceOptions: { label: string; value: LoginSource }[] = [
  { label: titles.kg, value: "kg" },
  { label: titles.wy, value: "wy" },
  { label: titles.qq, value: "qq" },
];
const pendingQr = (state?: string) => state === "WAIT_SCAN" || state === "WAIT_CONFIRM";

export default function CredentialLoginPanel({ onSaved }: { onSaved: (source: LoginSource) => void }) {
  const [source, setSource] = useState<LoginSource>("kg");
  return <SourceLoginForm key={source} source={source} onSourceChange={setSource} onSaved={onSaved} />;
}

function SourceLoginForm({ source, onSourceChange, onSaved }: {
  source: LoginSource;
  onSourceChange: (source: LoginSource) => void;
  onSaved: (source: LoginSource) => void;
}) {
  const [method, setMethod] = useState<"qr" | "sms">("qr");
  const [session, setSession] = useState<SourceLogin>();
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState("");
  const [phone, setPhone] = useState("");
  const [code, setCode] = useState("");
  const [name, setName] = useState("");
  const [priority, setPriority] = useState(0);
  const [config, setConfig] = useState<SourceLoginSettings>({ baseUrl: "", sms: false });
  const [savedConfig, setSavedConfig] = useState<SourceLoginSettings>();
  const [loadingConfig, setLoadingConfig] = useState(true);
  const [configRevision, setConfigRevision] = useState(0);
  const [now, setNow] = useState(Date.now());
  const alive = useRef(true), current = useRef<string>(), generation = useRef(0), inFlight = useRef(false);
  const dirty = !!savedConfig && (
    config.baseUrl !== savedConfig.baseUrl || config.sms !== savedConfig.sms ||
    !!config.clientContributionEnabled !== !!savedConfig.clientContributionEnabled
  );
  const caps = { qr: !!savedConfig?.baseUrl, sms: !!savedConfig?.baseUrl && !!savedConfig.sms };
  const authorized = session?.state === "AUTHORIZED";
  const expiresIn = Math.max(0, Math.ceil(((session?.expiresAt ?? 0) - now) / 1000));
  const qrVisible = pendingQr(session?.state) && expiresIn > 0 && !!session?.qrImage && !dirty;

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
      generation.current++;
      const id = current.current;
      current.current = undefined;
      if (id) void cancelSourceLogin(id).catch(() => {});
    };
  }, []);

  useEffect(() => {
    let active = true;
    setLoadingConfig(true);
    setErr("");
    getSourceLoginSettings(source).then(next => {
      if (!active) return;
      setConfig(next);
      setSavedConfig(next);
    }).catch(() => {
      if (active) setErr("无法读取登录配置");
    }).finally(() => {
      if (active) setLoadingConfig(false);
    });
    return () => { active = false; };
  }, [source, configRevision]);

  useEffect(() => {
    if (!pendingQr(session?.state)) return;
    setNow(Date.now());
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [session?.sessionId, session?.state]);

  async function run(action: () => Promise<void>) {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setErr("");
    try {
      await action();
    } catch (e) {
      if (alive.current) setErr(e instanceof Error ? e.message : "操作失败");
    } finally {
      inFlight.current = false;
      if (alive.current) setBusy(false);
    }
  }

  function update(next: SourceLogin) {
    if (!alive.current) return;
    setNow(Date.now());
    setSession(next);
    if (next.state === "AUTHORIZED") setName(n => n || (titles[source] + " " + (next.accountHint || "")).trim());
  }

  function resetSession() {
    generation.current++;
    const id = current.current;
    current.current = undefined;
    setSession(undefined);
    setPhone("");
    setCode("");
    setName("");
    setPriority(0);
    return id;
  }

  async function cancel() {
    await run(async () => {
      const id = resetSession();
      if (id) await cancelSourceLogin(id).catch(() => {});
    });
  }

  async function start() {
    await run(async () => {
      const old = resetSession();
      const g = generation.current;
      if (old) await cancelSourceLogin(old).catch(() => {});
      const next = await startSourceLogin(source, method);
      if (!alive.current || g !== generation.current) {
        void cancelSourceLogin(next.sessionId).catch(() => {});
        return;
      }
      current.current = next.sessionId;
      update(next);
    });
  }

  useEffect(() => {
    if (dirty || !session || !pendingQr(session.state)) return;
    const id = session.sessionId, g = generation.current, controller = new AbortController();
    let timer: ReturnType<typeof setTimeout>;
    const poll = async () => {
      try {
        const next = await pollSourceLogin(id, controller.signal);
        if (!controller.signal.aborted && alive.current && generation.current === g) {
          setErr("");
          update(next);
          if (pendingQr(next.state)) timer = setTimeout(poll, 2000);
        }
      } catch (e) {
        if (!controller.signal.aborted && alive.current && generation.current === g) {
          setErr(e instanceof Error ? e.message : "查询失败，请重新获取二维码");
        }
      }
    };
    timer = setTimeout(poll, 2000);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [session?.sessionId, session?.state, dirty]);

  async function saveConfig() {
    await run(async () => {
      const next = await saveSourceLoginSettings(source, config);
      if (!alive.current) return;
      const old = resetSession();
      if (old) await cancelSourceLogin(old).catch(() => {});
      if (!alive.current) return;
      setConfig(next);
      setSavedConfig(next);
      if (!next.sms) setMethod("qr");
    });
  }

  async function finish() {
    await run(async () => {
      if (!session) return;
      await commitSourceLogin(session.sessionId, name.trim(), priority);
      if (!alive.current) return;
      resetSession();
      onSaved(source);
    });
  }

  function changeMethod(next: "qr" | "sms") {
    const id = resetSession();
    if (id) void cancelSourceLogin(id).catch(() => {});
    setErr("");
    setMethod(next);
  }

  return (
    <section className="pisa-panel min-w-0">
      <div className="pisa-panel-head">
        <h2 className="pisa-panel-title">接口登录</h2>
        <Space wrap>
          <Button type="primary" disabled={!dirty || busy || authorized} loading={busy && dirty} onClick={() => void saveConfig()}>保存配置</Button>
          <Button disabled={!dirty || busy} onClick={() => setConfig(savedConfig!)}>撤销修改</Button>
        </Space>
      </div>
      <div className="pisa-panel-body space-y-3">
        <Segmented<LoginSource>
          block aria-label="接口登录音源" options={sourceOptions} value={source}
          disabled={busy || dirty} onChange={onSourceChange}
        />
        {loadingConfig ? <Skeleton active paragraph={{ rows: 2 }} /> : savedConfig ? (
          <div className="space-y-2.5">
            <Typography.Text strong>登录服务配置</Typography.Text>
            <Input
              aria-label="登录服务 API 根地址" value={config.baseUrl}
              placeholder="https://music-api.example.com/" disabled={busy || authorized}
              onChange={e => {
                const baseUrl = e.target.value;
                setConfig(v => ({ ...v, baseUrl, sms: !!baseUrl.trim() && v.sms,
                  clientContributionEnabled: !!baseUrl.trim() && !!v.clientContributionEnabled }));
              }}
            />
            <div className="flex flex-wrap gap-x-5 gap-y-2">
              <Space size={8}>
                <Switch size="small" aria-label="启用手机号验证码登录" checked={config.sms}
                  disabled={busy || authorized || !config.baseUrl.trim()}
                  onChange={sms => setConfig(v => ({ ...v, sms }))} />
                启用手机号验证码登录
              </Space>
              <Space size={8}>
                <Switch size="small" aria-label="开放客户端萤火计划投稿" checked={!!config.clientContributionEnabled}
                  disabled={busy || authorized || !config.baseUrl.trim()}
                  onChange={clientContributionEnabled => setConfig(v => ({ ...v, clientContributionEnabled }))} />
                开放客户端萤火计划投稿
              </Space>
            </div>
            {dirty && <Typography.Text type="warning" className="text-xs">保存或撤销后可切换音源、重新登录。</Typography.Text>}
          </div>
        ) : <Button onClick={() => setConfigRevision(v => v + 1)}>重新读取配置</Button>}

        <Divider className="!my-3" />
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Segmented<"qr" | "sms"> aria-label="登录方式" value={method}
            disabled={busy || authorized || dirty || !caps.qr}
            options={[{ label: "扫码登录", value: "qr" }, { label: "手机号验证码", value: "sms", disabled: !caps.sms }]}
            onChange={changeMethod} />
          {session && <Button type="text" disabled={busy} onClick={() => void cancel()}>取消登录</Button>}
        </div>

        {savedConfig && !caps.qr && <Alert type="warning" showIcon message="请先填写并保存登录服务 API 地址。" />}
        {err && <Alert type="error" showIcon message={err} />}
        {session && <Typography.Text strong>
          {pendingQr(session.state) && expiresIn === 0 ? "二维码已过期" : labels[session.state] || "状态未知"}
          {qrVisible && " · " + Math.floor(expiresIn / 60).toString().padStart(2, "0") + ":" + (expiresIn % 60).toString().padStart(2, "0")}
        </Typography.Text>}
        {!authorized && method === "qr" && (
          <div className="flex flex-wrap items-center gap-3">
            {qrVisible && <div className="rounded-lg bg-white p-2 shrink-0">
              <img src={session?.qrImage} alt={titles[source] + "登录二维码"} width={160} height={160}
                style={{ display: "block", objectFit: "contain", imageRendering: "pixelated" }} />
            </div>}
            <Button type="primary" loading={busy && !dirty} disabled={!caps.qr || dirty}
              onClick={() => void start()}>{session ? "重新获取二维码" : "获取二维码"}</Button>
          </div>
        )}
        {!authorized && method === "sms" && (
          <div className="space-y-2">
            {(!session || !["READY", "SMS_SENT"].includes(session.state)) &&
              <Button loading={busy} disabled={!caps.sms || dirty} onClick={() => void start()}>创建短信登录会话</Button>}
            <Space.Compact block>
              <Input aria-label="手机号" placeholder="中国大陆手机号" value={phone} maxLength={11}
                disabled={busy || session?.state !== "READY"} onChange={e => setPhone(e.target.value)} />
              <Button disabled={dirty || session?.state !== "READY" || !/^1\d{10}$/.test(phone)}
                loading={busy} onClick={() => void run(async () => {
                  if (session) update(await sendSourceLoginSms(session.sessionId, phone));
                })}>发送验证码</Button>
            </Space.Compact>
            <Space.Compact block>
              <Input aria-label="短信验证码" placeholder="短信验证码" value={code} maxLength={8}
                disabled={busy || session?.state !== "SMS_SENT"} onChange={e => setCode(e.target.value)} />
              <Button type="primary" disabled={dirty || session?.state !== "SMS_SENT" || !/^\d{4,8}$/.test(code)}
                loading={busy} onClick={() => void run(async () => {
                  if (session) update(await verifySourceLoginSms(session.sessionId, code));
                  setCode("");
                })}>验证并登录</Button>
            </Space.Compact>
          </div>
        )}
        {authorized && (
          <div className="space-y-2">
            <Alert type="success" showIcon message={"账号 " + (session?.accountHint || "") + " 已授权，保存后默认停用，验证通过后可启用。"} />
            <Input aria-label="凭据名称" value={name} maxLength={128} placeholder="凭据名称" disabled={busy} onChange={e => setName(e.target.value)} />
            <Space wrap>优先级 <InputNumber aria-label="优先级" min={0} max={100000} precision={0} value={priority}
              disabled={busy} onChange={v => setPriority(v ?? 0)} />
              <Button type="primary" disabled={dirty || !name.trim()} loading={busy} onClick={() => void finish()}>保存凭据</Button>
            </Space>
          </div>
        )}
      </div>
    </section>
  );
}
