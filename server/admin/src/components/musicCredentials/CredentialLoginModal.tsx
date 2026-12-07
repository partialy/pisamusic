import { useEffect, useRef, useState } from "react";
import { Alert, Button, Collapse, Input, InputNumber, Modal, Segmented, Space, Spin, Switch, Typography } from "antd";
import { cancelSourceLogin, commitSourceLogin, getSourceLoginSettings, saveSourceLoginSettings, type SourceLoginSettings, pollSourceLogin, sendSourceLoginSms, startSourceLogin, verifySourceLoginSms, type SourceLogin, type LoginSource } from "../../api/musicCredentials";
const labels: Record<string, string> = { READY: "请输入手机号", WAIT_SCAN: "等待扫码", WAIT_CONFIRM: "已扫码，请在手机确认", SMS_SENT: "验证码已发送", ACTION_REQUIRED: "需要官方额外验证，请改用扫码", AUTHORIZED: "授权成功，确认保存", EXPIRED: "二维码已过期", REJECTED: "已拒绝授权", FAILED: "登录失败，请重新开始", SAVED: "已保存" };
const titles = { kg: "酷狗音乐", wy: "网易云音乐", qq: "QQ 音乐" };
export default function CredentialLoginModal({ source, onClose, onSaved }: {
    source: LoginSource;
    onClose: () => void;
    onSaved: () => void;
}) {
    const [method, setMethod] = useState<"qr" | "sms">("qr"), [caps, setCaps] = useState<{
        qr: boolean;
        sms: boolean;
    }>(), [session, setSession] = useState<SourceLogin>(), [busy, setBusy] = useState(false), [err, setErr] = useState(""), [phone, setPhone] = useState(""), [code, setCode] = useState(""), [name, setName] = useState(""), [priority, setPriority] = useState(0);
    const [config, setConfig] = useState<SourceLoginSettings>({baseUrl:"",sms:false});
    const [savedConfig, setSavedConfig] = useState<SourceLoginSettings>();
    const [configOpen, setConfigOpen] = useState<string[]>([]);
    const dirty = !!savedConfig && (config.baseUrl !== savedConfig.baseUrl || config.sms !== savedConfig.sms || !!config.clientContributionEnabled !== !!savedConfig.clientContributionEnabled);
    const alive = useRef(true), current = useRef<string>(), generation = useRef(0), inFlight = useRef(false);
    useEffect(() => { alive.current = true; getSourceLoginSettings(source).then(x => { if (alive.current) {
        setConfig(x); setSavedConfig(x); setCaps({qr:!!x.baseUrl,sms:!!x.baseUrl&&x.sms});
        if(!x.baseUrl) setConfigOpen(["settings"]);
    } }).catch(() => { if (alive.current)
        setErr("无法读取登录配置"); }); return () => { alive.current = false; generation.current++; if (current.current)
        void cancelSourceLogin(current.current).catch(() => { }); }; }, [source]);
    async function run(action: () => Promise<void>) { if (inFlight.current)
        return; inFlight.current = true; setBusy(true); setErr(""); try {
        await action();
    }
    catch (e) {
        if (alive.current)
            setErr(e instanceof Error ? e.message : "操作失败");
    }
    finally {
        inFlight.current = false;
        if (alive.current)
            setBusy(false);
    } }
    function update(s: SourceLogin) { if (!alive.current)
        return; setSession(s); if (s.state === "AUTHORIZED")
        setName(n => n || titles[source] + " " + (s.accountHint || "")); }
    async function start() { await run(async () => { const g = ++generation.current; const old = current.current; if (old) {
        await cancelSourceLogin(old).catch(() => { });
        current.current = undefined;
    } setSession(undefined); setCode(""); const next = await startSourceLogin(source, method); if (!alive.current || g !== generation.current) {
        void cancelSourceLogin(next.sessionId).catch(() => { });
        return;
    } current.current = next.sessionId; update(next); }); }
    useEffect(() => {
        if (dirty || !session || !["WAIT_SCAN", "WAIT_CONFIRM"].includes(session.state))
            return;
        const id = session.sessionId, g = generation.current, controller = new AbortController();
        let timer: ReturnType<typeof setTimeout>;
        const poll = async () => { try {
            const next = await pollSourceLogin(id, controller.signal);
            if (!controller.signal.aborted && alive.current && generation.current === g) {
                update(next);
                if (["WAIT_SCAN", "WAIT_CONFIRM"].includes(next.state))
                    timer = setTimeout(poll, 2000);
            }
        }
        catch (e) {
            if (!controller.signal.aborted && alive.current && generation.current === g)
                setErr(e instanceof Error ? e.message : "查询失败，请重新获取二维码");
        } };
        timer = setTimeout(poll, 2000);
        return () => { clearTimeout(timer); controller.abort(); };
    }, [session?.sessionId, session?.state, dirty]);
    async function saveConfig() {
        await run(async () => {
            const next = await saveSourceLoginSettings(source, config);
            generation.current++;
            const old = current.current; current.current = undefined;
            setSession(undefined); setPhone(""); setCode("");
            if (old) await cancelSourceLogin(old).catch(() => {});
            if (!alive.current) return;
            setConfig(next); setSavedConfig(next); setCaps({qr:!!next.baseUrl,sms:!!next.baseUrl&&next.sms});
            if (!next.sms) setMethod("qr");
            setConfigOpen([]);
        });
    }
    const authorized = session?.state === "AUTHORIZED";
    const finish = () => void run(async () => { if (!session)
        return; await commitSourceLogin(session.sessionId, name, priority); if (alive.current)
        onSaved(); });
    return <Modal open title={titles[source] + " · 接口登录"} onCancel={() => { if (!busy)
        onClose(); }} maskClosable={false} closable={!busy} footer={<Space><Button disabled={busy} onClick={onClose}>取消</Button><Button type="primary" disabled={!authorized || dirty || !name.trim()} loading={busy && authorized} onClick={finish}>保存凭据</Button></Space>}>
 <Space direction="vertical" size="middle" style={{ width: "100%" }}>
 <Alert type="info" showIcon message="仅登录本人或已授权账号；凭据由服务端保存，不返回浏览器。"/>
 {!caps && !err ? <Spin /> : null}
 <Collapse activeKey={configOpen} onChange={keys=>setConfigOpen(typeof keys==="string"?[keys]:keys)} items={[{key:"settings",label:"登录服务配置",children:<Space direction="vertical" style={{width:"100%"}}>
   <Typography.Text type="secondary">配置当前音源的独立可信 API 根地址，保存至服务端数据库，重启后保留。</Typography.Text>
   <Input value={config.baseUrl} placeholder="https://music-api.example.com/" disabled={busy||authorized||!savedConfig} onChange={e=>{const baseUrl=e.target.value;setConfig(v=>({...v,baseUrl,sms:!!baseUrl.trim()&&v.sms,clientContributionEnabled:!!baseUrl.trim()&&!!v.clientContributionEnabled}));}}/>
   <Space><Switch checked={config.sms} disabled={busy||authorized||!savedConfig||!config.baseUrl.trim()} onChange={sms=>setConfig(v=>({...v,sms}))}/>启用手机号验证码登录</Space>
      <Space><Switch checked={!!config.clientContributionEnabled} disabled={busy||authorized||!savedConfig||!config.baseUrl.trim()} onChange={clientContributionEnabled=>setConfig(v=>({...v,clientContributionEnabled}))}/>开放客户端萤火计划投稿</Space>
   {config.clientContributionEnabled&&<Alert type="warning" message="仅开放平台允许且已验证的授权流程；用户授权后凭据用于投稿号池。"/>}
   {config.sms&&<Alert type="warning" message="请确认上游 HTTPS、手机号及验证码日志脱敏，且不使用共享账号池。"/>}
   <Space><Button type="primary" disabled={!dirty||busy||authorized} loading={busy} onClick={()=>void saveConfig()}>保存配置</Button><Button disabled={!dirty||busy} onClick={()=>{if(savedConfig)setConfig(savedConfig);}}>撤销修改</Button></Space>
   {dirty&&<Typography.Text type="warning">配置未保存，保存后重新开始登录。</Typography.Text>}
 </Space>}]}/>
 <Segmented value={method} disabled={busy || authorized || dirty} options={[{ label: "扫码登录", value: "qr", disabled: !caps?.qr }, { label: "手机号验证码", value: "sms", disabled: !caps?.sms }]} onChange={v => { generation.current++; if (current.current)
        void cancelSourceLogin(current.current).catch(() => { }); current.current = undefined; setSession(undefined); setErr(""); setPhone(""); setCode(""); setMethod(v as "qr" | "sms"); }}/>
 {caps && !caps.qr ? <Alert type="warning" message="请先在上方登录服务配置中填写并保存独立 API 地址。"/> : null}
 {caps && !caps.sms ? <Typography.Text type="secondary">短信登录尚未启用，需完成上游传输及日志安全验证。</Typography.Text> : null}
 {err && <Alert type="error" showIcon message={err}/>}
 {session && <Typography.Text strong>{labels[session.state] || "状态未知"}</Typography.Text>}
 {!authorized && method === "qr" && <div style={{ textAlign: "center" }}>{session?.qrImage && !err && <img src={session.qrImage} alt="登录二维码" width={200} height={200} style={{ display: "block", margin: "0 auto 12px", objectFit: "contain" }}/>}<Button loading={busy} disabled={!caps?.qr || dirty} onClick={() => void start()}>{session ? "重新获取二维码" : "获取二维码"}</Button></div>}
 {!authorized && method === "sms" && <Space direction="vertical" style={{ width: "100%" }}>
 {!session || !["READY", "SMS_SENT"].includes(session.state) ? <Button loading={busy} disabled={!caps?.sms || dirty} onClick={() => void start()}>创建短信登录会话</Button> : null}
 <Input placeholder="中国大陆手机号" value={phone} maxLength={11} disabled={busy || session?.state === "SMS_SENT"} onChange={e => setPhone(e.target.value)}/>
 <Button disabled={dirty || session?.state !== "READY" || !/^1\d{10}$/.test(phone)} loading={busy} onClick={() => void run(async () => { if (session)
            update(await sendSourceLoginSms(session.sessionId, phone)); })}>发送验证码</Button>
 <Input placeholder="短信验证码" value={code} maxLength={8} disabled={busy || session?.state !== "SMS_SENT"} onChange={e => setCode(e.target.value)}/>
 <Button disabled={dirty || session?.state !== "SMS_SENT" || !/^\d{4,8}$/.test(code)} loading={busy} onClick={() => void run(async () => { if (session)
            update(await verifySourceLoginSms(session.sessionId, code)); setCode(""); })}>验证并登录</Button></Space>}
 {authorized && <><Alert type="success" message={"账号 " + (session?.accountHint || "") + " 已授权，保存后默认停用，验证通过后可启用。"}/><Input value={name} maxLength={128} placeholder="凭据名称" onChange={e => setName(e.target.value)}/><Space>优先级 <InputNumber min={0} max={100000} precision={0} value={priority} onChange={v => setPriority(v ?? 0)}/></Space></>}
 </Space></Modal>;
}
