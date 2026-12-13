import { useEffect, useState } from "react";
import { Alert, message, Button, Empty, Input, Modal, Space, Spin, Tooltip, Typography, theme } from "antd";
import { ApiOutlined, CopyOutlined, ReloadOutlined, SettingOutlined } from "@ant-design/icons";
import { fetchInterfaceManagementConfig, saveInterfaceManagementConfig } from "../api/interfaceManagement";
import { ModalTitle } from "../components/ui/ModalTitle";
import { copyRowValue } from "../hooks/useRowContextMenu";

function validateAddress(value: string): string | null {
  const trimmed = value.trim();
  if (!trimmed) return null;
  try {
    if (!/^https?:\/\//i.test(trimmed) || trimmed.length > 2048 || /[\s\\]/.test(trimmed)) throw new Error();
    const url = new URL(trimmed);
    if (!["http:", "https:"].includes(url.protocol) || url.username || url.password || url.search || url.hash) throw new Error();
    if (url.origin === window.location.origin) return "请使用独立的面板域名或端口，不要与当前后台同源";
    if (window.location.protocol === "https:" && url.protocol === "http:") return "当前后台使用 HTTPS，请填写 HTTPS 面板地址";
    return null;
  } catch { return "请输入不含账号密码、查询参数或锚点的完整 HTTP/HTTPS 地址"; }
}

export default function InterfaceManagementPage() {
  const [messageApi, messageHolder] = message.useMessage();
  const { token } = theme.useToken();
  const [url, setUrl] = useState("");
  const [draft, setDraft] = useState("");
  const [editing, setEditing] = useState(false);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState("");
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [loadVersion, setLoadVersion] = useState(0);
  const [frameVersion, setFrameVersion] = useState(0);
  const [help, setHelp] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setLoadError("");
    void fetchInterfaceManagementConfig(controller.signal).then(result => {
      if (!controller.signal.aborted) setUrl(result.url);
    }).catch(e => {
      if (!controller.signal.aborted) setLoadError(e instanceof Error ? e.message : "读取地址失败");
    }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [loadVersion]);

  const openSettings = () => { setDraft(url); setSaveError(""); setEditing(true); };
  const save = async () => {
    if (saving) return;
    const error = validateAddress(draft);
    if (error) { setSaveError(error); return; }
    setSaving(true); setSaveError("");
    try {
      const result = await saveInterfaceManagementConfig(draft.trim());
      setUrl(result.url); setFrameVersion(v => v + 1); setEditing(false);
      messageApi.success("面板地址已保存");
    } catch (e) { setSaveError(e instanceof Error ? e.message : "保存失败，请重试"); }
    finally { setSaving(false); }
  };
  const addressError = validateAddress(url);

  return (
    <section style={{height:"100%", minHeight:420, display:"flex", flexDirection:"column", gap:12}}>
      {messageHolder}
      <div style={{display:"flex", alignItems:"center", justifyContent:"space-between", gap:8, flexWrap:"wrap"}}>
        <Space style={{minWidth:0, flex:"1 1 220px"}} size={8}>
          <ApiOutlined />
          <Typography.Text strong>接口管理</Typography.Text>
          {url && <Typography.Text type="secondary" ellipsis={{tooltip:url}} style={{maxWidth:"min(48vw, 480px)"}}>{url}</Typography.Text>}
        </Space>
        <Space wrap>
          {url && <Tooltip title="复制面板地址"><Button icon={<CopyOutlined />} onClick={()=>void copyRowValue(url)} /></Tooltip>}
          <Button icon={<ReloadOutlined />} disabled={loading || !!loadError || !url || !!addressError} onClick={()=>setFrameVersion(v=>v+1)}>刷新面板</Button>
          <Button icon={<SettingOutlined />} disabled={loading || !!loadError} onClick={openSettings}>设置地址</Button>
          <Button type="link" onClick={()=>setHelp(v=>!v)}>接入说明</Button>
        </Space>
      </div>
      {help && <Alert type="info" showIcon message="嵌入访问要求" description={<div>
        面板须可被当前浏览器访问，且 music-service 的 ADMIN_EMBED_ALLOW_ORIGINS 包含当前 Origin：<Typography.Text copyable>{window.location.origin}</Typography.Text>。
        HTTPS 后台请使用 HTTPS 面板，反向代理的 frame-ancestors 白名单也须允许该 Origin。若显示空白或拒绝访问，请检查浏览器网络、白名单与网关鉴权。
      </div>} />}
      <div style={{flex:1, minHeight:0, overflow:"hidden", border:"1px solid "+token.colorBorderSecondary, borderRadius:token.borderRadiusLG, background:token.colorBgContainer, display:"flex", flexDirection:"column"}}>
        {loading ? <div style={{margin:"auto"}}><Spin tip="读取面板地址…"><div style={{width:160,height:64}} /></Spin></div>
          : loadError ? <Alert style={{margin:16}} type="error" showIcon message="读取配置失败" description={loadError} action={<Button onClick={()=>setLoadVersion(v=>v+1)}>重试</Button>} />
          : addressError ? <Alert style={{margin:16}} type="warning" showIcon message="面板地址不可用" description={addressError} action={<Button onClick={openSettings}>修改地址</Button>} />
          : !url ? <div style={{margin:"auto",padding:20}}><Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="尚未配置 music-service 管理面板"><Button type="primary" icon={<SettingOutlined />} onClick={openSettings}>设置面板地址</Button></Empty></div>
          : <iframe key={url+":"+frameVersion} title="music-service 接口管理面板" src={url} referrerPolicy="strict-origin"
              sandbox="allow-scripts allow-same-origin allow-forms allow-downloads allow-popups" allow="clipboard-write"
              style={{display:"block", width:"100%", flex:1, minHeight:0, border:0}} />}
      </div>
      <Modal open={editing} title={<ModalTitle icon={<SettingOutlined/>} title="接口管理面板地址"/>}
        width={640} okText="保存" cancelText="取消" confirmLoading={saving} closable={!saving} maskClosable={!saving}
        onCancel={()=>{if(!saving)setEditing(false);}} onOk={()=>void save()}>
        <Space direction="vertical" size={12} style={{width:"100%"}}>
          <Typography.Text>输入 music-service 管理面板完整访问地址。保存至服务器，重新登录或重启后仍有效。</Typography.Text>
          <Input aria-label="面板地址" value={draft} disabled={saving} allowClear maxLength={2048} placeholder="https://music-service.example.com/"
            onChange={e=>{setDraft(e.target.value);setSaveError("");}} onPressEnter={()=>{if(!saving)void save();}} status={saveError?"error":undefined}/>
          {saveError && <Alert type="error" showIcon message={saveError}/>}
          <Typography.Text type="secondary">留空保存可清除配置。使用受信任、独立 Origin 的管理面板；不会自动传递本站登录凭证。</Typography.Text>
        </Space>
      </Modal>
    </section>
  );
}
