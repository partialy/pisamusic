import { useEffect, useMemo, useRef, useState } from "react";
import { Alert, Button, Divider, Input, InputNumber, Segmented, Skeleton, Space, Switch, Typography } from "antd";
import KgLiteLoginResponseModal from "./KgLiteLoginResponseModal";
import {
  credentialLoginApi, type CredentialLoginResponse, type CredentialLoginSession, type CredentialLoginSource,
} from "../../api/credentialLogin";
import type { CredentialSource, SourceLoginSettings } from "../../api/musicCredentials";

const labels: Record<string, string> = {
  READY: "请输入手机号", WAIT_SCAN: "等待扫码", WAIT_CONFIRM: "已扫码，请在手机确认",
  SMS_SENT: "验证码已发送", ACTION_REQUIRED: "需要官方额外验证，请改用扫码",
  AUTHORIZED: "授权成功，确认保存", EXPIRED: "登录会话已过期", REJECTED: "已拒绝授权",
  FAILED: "登录失败，请重新开始", SAVED: "已保存",
};
const titles = { kg: "酷狗音乐", "kg-lite": "酷狗概念版", wy: "网易云音乐", qq: "QQ 音乐" };
const sourceOptions: { label: string; value: CredentialLoginSource }[] = [
  { label: titles.kg, value: "kg" },
  { label: titles["kg-lite"], value: "kg-lite" },
  { label: titles.wy, value: "wy" },
  { label: titles.qq, value: "qq" },
];
const pendingQr = (state?: string) => state === "WAIT_SCAN" || state === "WAIT_CONFIRM";

export default function CredentialLoginPanel({ onSaved }: { onSaved: (source: CredentialSource) => void }) {
  const [source, setSource] = useState<CredentialLoginSource>("kg");
  return <SourceLoginForm key={source} source={source} onSourceChange={setSource} onSaved={onSaved} />;
}

function SourceLoginForm({ source, onSourceChange, onSaved }: {
  source: CredentialLoginSource;
  onSourceChange: (source: CredentialLoginSource) => void;
  onSaved: (source: CredentialLoginSource) => void;
}) {
  const api = useMemo(() => credentialLoginApi(source), [source]);
  const [method, setMethod] = useState<"qr" | "sms">("qr");
  const [session, setSession] = useState<CredentialLoginSession>();
  const [response, setResponse] = useState<CredentialLoginResponse>();
  const [responseOpen, setResponseOpen] = useState(false);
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
    !!config.clientContributionEnabled !== !!savedConfig.clientContributionEnabled || config.loginMode!==savedConfig.loginMode || config.defaultLoginMode!==savedConfig.defaultLoginMode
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
      if (id) void api.cancel(id).catch(() => {});
    };
  }, [api]);

  useEffect(() => {
    let active = true;
    setLoadingConfig(true);
    setErr("");
    api.getSettings().then(next => {
      if (!active) return;
      setConfig(next);
      setSavedConfig(next);
    }).catch(() => {
      if (active) setErr("无法读取登录配置");
    }).finally(() => {
      if (active) setLoadingConfig(false);
    });
    return () => { active = false; };
  }, [api, configRevision]);

  useEffect(() => {
    if (!pendingQr(session?.state)) return;
    setNow(Date.now());
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [session?.sessionId, session?.state]);

  useEffect(() => {
    if (!session || !["WAIT_SCAN", "WAIT_CONFIRM", "SMS_SENT", "AUTHORIZED"].includes(session.state)) return;
    const { sessionId, expiresAt } = session;
    const timer = setTimeout(() => {
      if (current.current !== sessionId) return;
      generation.current++;
      current.current = undefined;
      setSession({ sessionId, expiresAt, state: "EXPIRED" });
      setResponse(undefined);
      setResponseOpen(false);
      void api.cancel(sessionId).catch(() => {});
    }, Math.max(0, expiresAt - Date.now()));
    return () => clearTimeout(timer);
  }, [api, session]);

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

  function update({ response: rawResponse, ...next }: CredentialLoginSession) {
    if (!alive.current) return;
    setNow(Date.now());
    setSession(previous => ({
      ...next,
      qrImage: next.qrImage ?? (previous?.sessionId === next.sessionId ? previous.qrImage : undefined),
    }));
    if (rawResponse) {
      setResponse(previous => {
        const steps = new Map(previous?.steps.map(step => [step.path, step]));
        for (const step of rawResponse.steps) steps.set(step.path, step);
        return { cookie: rawResponse.cookie, steps: [...steps.values()] };
      });
    }
    if (next.state === "AUTHORIZED") setName(n => n || (titles[source] + " " + (next.accountHint || "")).trim());
  }

  function resetSession(keepPhone = false) {
    generation.current++;
    const id = current.current;
    current.current = undefined;
    setSession(undefined);
    if (!keepPhone) setPhone("");
    setCode("");
    setName("");
    setPriority(0);
    setResponse(undefined);
    setResponseOpen(false);
    return id;
  }

  async function cancel() {
    await run(async () => {
      const id = resetSession();
      if (id) await api.cancel(id).catch(() => {});
    });
  }

  async function startLogin() {
    await run(async () => {
      const next = method === "qr" ? await api.createQr() : await api.sendSms(phone);
      if (!alive.current) {
        void api.cancel(next.sessionId).catch(() => {});
        return;
      }
      const old = resetSession(method === "sms");
      if (old) void api.cancel(old).catch(() => {});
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
        const next = await api.poll(id, controller.signal);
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
  }, [api, session?.sessionId, session?.state, dirty]);

  async function saveConfig() {
    await run(async () => {
      const next = await api.saveSettings(config);
      if (!alive.current) return;
      const old = resetSession();
      if (old) void api.cancel(old).catch(() => {});
      setConfig(next);
      setSavedConfig(next);
      if (!next.sms) setMethod("qr");
    });
  }

  async function finish() {
    await run(async () => {
      if (!session) return;
      await api.commit(session.sessionId, name.trim(), priority);
      if (!alive.current) return;
      const id = resetSession();
      if (id) void api.cancel(id).catch(() => {});
      onSaved(source);
    });
  }

  async function verifySms() {
    await run(async () => {
      if (!session) return;
      const g = generation.current;
      const next = await api.verifySms(session.sessionId, code);
      if (!alive.current || g !== generation.current) return;
      setCode("");
      update(next);
    });
  }

  function changeMethod(next: "qr" | "sms") {
    const id = resetSession();
    if (id) void api.cancel(id).catch(() => {});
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
        <Segmented<CredentialLoginSource>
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
                <Switch size="small" aria-label="开放萤火计划 Server 登录" checked={!!config.clientContributionEnabled}
                  disabled={busy || authorized || !config.baseUrl.trim()}
                  onChange={clientContributionEnabled => setConfig(v => ({ ...v, clientContributionEnabled }))} />
                开放萤火计划 Server 登录
              </Space>
            </div>
            {source==="kg-lite"&&<Space direction="vertical" size={6} className="w-full">
              <Typography.Text>萤火计划登录模式</Typography.Text>
              <Segmented block value={config.loginMode??"server_login"} disabled={busy||authorized} options={[{label:"Server 登录",value:"server_login"},{label:"客户端登录",value:"client_login"},{label:"两种均开放",value:"both"}]} onChange={value=>{const loginMode=value as NonNullable<SourceLoginSettings["loginMode"]>;setConfig(v=>({...v,loginMode,defaultLoginMode:loginMode==="both"?v.defaultLoginMode??"server_login":loginMode}));}} />
              {(config.loginMode==="both")&&<Segmented block value={config.defaultLoginMode??"server_login"} disabled={busy||authorized} options={[{label:"默认 Server 登录",value:"server_login"},{label:"默认客户端登录",value:"client_login"}]} onChange={value=>setConfig(v=>({...v,defaultLoginMode:value as "server_login"|"client_login"}))} />}
            </Space>}
            {dirty && <Typography.Text type="warning" className="text-xs">保存或撤销后可切换音源、重新登录。</Typography.Text>}
          </div>
        ) : <Button onClick={() => setConfigRevision(v => v + 1)}>重新读取配置</Button>}

        <Divider className="!my-3" />
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Segmented<"qr" | "sms"> aria-label="登录方式" value={method}
            disabled={busy || authorized || dirty || !caps.qr}
            options={[{ label: "扫码登录", value: "qr" }, { label: "手机号验证码", value: "sms", disabled: !caps.sms }]}
            onChange={changeMethod} />
          <Space size={4} wrap>
            {!!response?.steps.length && <Button type="text" onClick={() => setResponseOpen(true)}>查看原始响应</Button>}
            {session && <Button type="text" disabled={busy} onClick={() => void cancel()}>取消登录</Button>}
          </Space>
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
              onClick={() => void startLogin()}>{session ? "重新获取二维码" : "获取二维码"}</Button>
          </div>
        )}
        {!authorized && method === "sms" && (
          <div className="space-y-2">
            <Space.Compact block>
              <Input type="tel" aria-label="手机号" placeholder="中国大陆手机号" autoComplete="off" value={phone} maxLength={11}
                disabled={busy || dirty || !caps.sms || session?.state === "SMS_SENT"} onChange={e => setPhone(e.target.value)} />
              <Button disabled={busy || dirty || !caps.sms || !/^1\d{10}$/.test(phone)}
                loading={busy && !session && !dirty}
                onClick={() => void startLogin()}>{session ? "重新发送验证码" : "发送验证码"}</Button>
            </Space.Compact>
            {session?.state === "SMS_SENT" && <Space.Compact block>
              <Input type="tel" aria-label="短信验证码" placeholder="短信验证码" autoComplete="one-time-code" value={code} maxLength={8}
                disabled={busy || dirty} onChange={e => setCode(e.target.value)}
                onPressEnter={() => { if (!busy && !dirty && /^\d{4,8}$/.test(code)) void verifySms(); }} />
              <Button type="primary" disabled={dirty || !/^\d{4,8}$/.test(code)}
                loading={busy} onClick={() => void verifySms()}>验证并登录</Button>
            </Space.Compact>}
          </div>
        )}
        {authorized && (
          <div className="space-y-2">
            <Alert type="success" showIcon message={session?.accountHint
              ? `账号 ${session.accountHint} 已授权，保存后默认停用。`
              : "账号已授权，保存后默认停用。"} />
            <Input aria-label="凭据名称" value={name} maxLength={128} placeholder="凭据名称" disabled={busy} onChange={e => setName(e.target.value)} />
            <Space wrap>优先级 <InputNumber aria-label="优先级" min={0} max={100000} precision={0} value={priority}
              disabled={busy} onChange={v => setPriority(v ?? 0)} />
              <Button type="primary" disabled={dirty || !name.trim()} loading={busy} onClick={() => void finish()}>保存凭据</Button>
            </Space>
          </div>
        )}
      </div>
      {responseOpen && response && <KgLiteLoginResponseModal response={response} onClose={() => setResponseOpen(false)} />}
    </section>
  );
}
