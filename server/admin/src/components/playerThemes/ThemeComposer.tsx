import { useEffect,useState } from "react";
import { Alert,Button,Card,ColorPicker,Form,Input,InputNumber,Select,Slider,Space,Tabs,Typography,Upload } from "antd";
import { UploadOutlined } from "@ant-design/icons";
import { zipSync,strToU8 } from "fflate";
import type { ThemeCategory } from "../../api/playerThemes";

const opts=(values:Record<string,string>)=>Object.entries(values).map(([value,label])=>({value,label}));
const shapes=opts({"moon-full":"满月","moon-crescent":"弯月","star-chubby":"胖星","sun":"太阳","planet-mercury":"水星","planet-venus":"金星","planet-earth":"地球","planet-mars":"火星","planet-jupiter":"木星","planet-saturn":"土星","planet-uranus":"天王星","planet-neptune":"海王星"});
export const defaults={
  schemaVersion:1,id:"",name:"",description:"",categoryId:"all",badgeText:"在线",source:"remote",version:1,minEngineVersion:1,minAppVersionCode:545,
  config:{background:{rendererId:"cosmic",colors:["#070B1A","#111633","#060812"],cosmicColors:["#070B1A","#111633","#060812"],scrimAlpha:.18},
    particles:{preset:"stardust",density:36,speed:1,wind:0},coverStage:{type:"classic-disc",vinylFrame:"none"},
    progress:{rendererId:"planet",planetShape:"planet-saturn",bodyTint:"realistic",particleColor:"#F6D38B",particleSubColor:"#7C9CF5",orbColor:"#FFD98A",sizeDp:11.5,glow:1.05,haloScale:1,shockwave:.7},
    buttons:{shell:"none",scope:"lower",iconPack:"pm",iconTint:"#FFFFFF",shellTint:"#BCE8FF"},surfaceTone:"dark"}
};
type Manifest=typeof defaults;
type AssetSlot="background"|"sprite"|"frame"|"thumb"|"preview";
const ASSET_PATHS:Record<AssetSlot,string>={background:"background",sprite:"sprite",frame:"frame",thumb:"thumb",preview:"preview"};
function ColorField({value,onChange}:{value?:string;onChange?:(v:string)=>void}){
  return <ColorPicker value={value||"#FFFFFF"} onChange={c=>onChange?.(c.toHexString())} disabledAlpha showText/>;
}
function AssetInput({label,value,onChange,bitmap=false}:{label:string;value?:File;onChange:(f?:File)=>void;bitmap?:boolean}){
  return <Space direction="vertical" size={4}><Typography.Text>{label}</Typography.Text><Space wrap><Upload accept={bitmap?".png,.webp,.jpg,.jpeg":".svg,.png,.webp,.jpg,.jpeg"} maxCount={1} showUploadList={false} beforeUpload={f=>{onChange(f);return false;}}><Button size="small" icon={<UploadOutlined/>}>{value?"重新选择":"选择文件"}</Button></Upload>{value&&<><Typography.Text type="secondary" className="text-xs">{value.name}</Typography.Text><Button type="link" size="small" onClick={()=>onChange(undefined)}>移除</Button></>}</Space></Space>;
}
function ThemePreview({config,background}:{config:Manifest["config"];background?:File}){
  const [url,setUrl]=useState("");
  useEffect(()=>{if(!background){setUrl("");return;}const u=URL.createObjectURL(background);setUrl(u);return()=>URL.revokeObjectURL(u);},[background]);
  const b=config.background,p=config.progress,btn=config.buttons,cols=b.rendererId==="cosmic"?b.cosmicColors:b.colors;
  const bg=b.rendererId==="black"?"#000":b.rendererId==="winter"?"linear-gradient(145deg,#647e96,#142538)":b.rendererId==="underwater"?"linear-gradient(145deg,#1b9aad,#092742)":"linear-gradient(145deg,"+(cols||[]).join(",")+")";
  const symbol=p.planetShape==="star-chubby"?"★":p.planetShape==="moon-crescent"?"☾":p.planetShape==="sun"?"☀":"●";
  return <div style={{width:250,maxWidth:"100%",aspectRatio:"9/16",background:bg,borderRadius:20,overflow:"hidden",position:"relative",padding:18,color:btn.iconTint,display:"flex",flexDirection:"column",justifyContent:"space-between",boxShadow:"0 10px 26px #0003"}}>
    {url&&b.rendererId==="image"&&<img src={url} style={{position:"absolute",inset:0,width:"100%",height:"100%",objectFit:"cover"}}/>}
    <div style={{position:"absolute",inset:0,background:"rgba(0,0,0,"+b.scrimAlpha+")"}}/>
    {config.particles.preset!=="none"&&Array.from({length:Math.min(config.particles.density,75)},(_,i)=><span key={i} style={{position:"absolute",left:((i*73)%100)+"%",top:((i*41)%100)+"%",fontSize:i%5===0?8:3,opacity:.45,color:"#fff"}}>{config.particles.preset==="snow"?"❄":config.particles.preset==="bubbles"?"○":"✦"}</span>)}
    <div style={{position:"relative",display:"flex",justifyContent:"space-between"}}><span>⌄</span><span>•••</span></div>
    <div style={{position:"relative",width:"95%",aspectRatio:"1",borderRadius:"50%",background:"repeating-radial-gradient(circle,#101624 0px,#101624 4px,#263347 5px,#101624 6px)",display:"grid",placeItems:"center",border:config.coverStage.type==="vinyl-player"?"4px solid "+btn.shellTint:"none",alignSelf:"center"}}><div style={{width:"48%",aspectRatio:"1",borderRadius:"50%",background:"linear-gradient(135deg,#abd5ff,#48539b,#d0b797)",display:"grid",placeItems:"center",fontSize:32}}>♪</div></div>
    <div style={{position:"relative"}}><strong style={{fontSize:18}}>Pisa Music</strong><div style={{opacity:.65}}>主题预览 · 歌手</div></div>
    <div style={{position:"relative",display:"flex",justifyContent:"space-between"}}>{["♡","↓","♫","⋯","≋","☷"].map(x=><span key={x} style={{borderRadius:"50%",padding:5,background:btn.shell!=="none"&&btn.scope!=="controls"?btn.shellTint+"33":"transparent"}}>{x}</span>)}</div>
    <div style={{position:"relative",height:4,borderRadius:4,background:"#ffffff55"}}><div style={{width:"62%",height:"100%",background:"linear-gradient(90deg,"+p.particleSubColor+","+p.particleColor+")"}}/><span style={{position:"absolute",left:"62%",top:"50%",transform:"translate(-50%,-50%)",color:p.orbColor,fontSize:p.rendererId==="planet"?p.sizeDp*1.7:12,textShadow:"0 0 "+p.glow*p.haloScale*12+"px "+p.orbColor}}>{p.rendererId==="planet"?symbol:"●"}</span></div>
    <div style={{position:"relative",display:"flex",justifyContent:"space-around",alignItems:"center"}}>{["↻","◀","▶","▶","☷"].map((x,i)=><span key={i} style={{fontSize:i===2?26:16,borderRadius:"50%",padding:8,background:btn.shell!=="none"?btn.shellTint+"33":"transparent"}}>{x}</span>)}</div>
  </div>;
}
export function ThemeComposer({categories,onCreate,busy}:{categories:ThemeCategory[];onCreate:(file:File,category:string)=>Promise<void>;busy:boolean}){
  const [form]=Form.useForm<Manifest>();const [value,setValue]=useState<Manifest>(defaults);
  const [assets,setAssets]=useState<Partial<Record<AssetSlot,File>>>({});
  const [error,setError]=useState("");
  const field=(group:string,key:string,label:string,control:React.ReactNode)=><Form.Item label={label} name={["config",group,key]} key={key}>{control}</Form.Item>;
  const select=(values:Record<string,string>)=><Select options={opts(values)}/>;
  const slider=(min:number,max:number,step=1)=><Slider min={min} max={max} step={step}/>;
  const asset=(key:AssetSlot,label:string,bitmap=false)=><AssetInput label={label} bitmap={bitmap} value={assets[key]} onChange={f=>setAssets(old=>({...old,[key]:f}))}/>;
  async function generate(){
    try{
      const validated=await form.validateFields();const manifest=JSON.parse(JSON.stringify(validated)) as Manifest & {thumbnailAsset?:string};
      const files:Record<string,Uint8Array>={};let total=0;
      for(const [slot,file] of Object.entries(assets) as [AssetSlot,File|undefined][]){
        if(!file)continue;const ext=file.name.split(".").pop()!.toLowerCase();
        if(!["svg","webp","png","jpg","jpeg"].includes(ext))throw new Error("资源格式非法");
        if(slot==="preview"&&ext==="svg")throw new Error("缩略图只支持位图");
        total+=file.size;if(total>24*1024*1024)throw new Error("资源总大小超过 24 MiB");
        const path="assets/"+ASSET_PATHS[slot]+"."+ext;files[path]=new Uint8Array(await file.arrayBuffer());
        if(slot==="preview")manifest.thumbnailAsset=path;
        else if(slot==="background")Object.assign(manifest.config.background,{imageAsset:path});
        else if(slot==="sprite")Object.assign(manifest.config.particles,{spriteAsset:path});
        else if(slot==="frame")Object.assign(manifest.config.coverStage,{frameAsset:path});
        else if(slot==="thumb")Object.assign(manifest.config.progress,{thumbAsset:path});
      }
      if(manifest.config.background.rendererId==="image"&&!assets.background)throw new Error("图片背景必须选择背景图");
      // Form 保留隐藏字段，完整默认值由浅层各槽合并，避免切换 tab 丢失配置。
      const c=manifest.config;manifest.config={...defaults.config,...c,background:{...defaults.config.background,...c.background},particles:{...defaults.config.particles,...c.particles},coverStage:{...defaults.config.coverStage,...c.coverStage},progress:{...defaults.config.progress,...c.progress},buttons:{...defaults.config.buttons,...c.buttons}};
      files["theme.json"]=strToU8(JSON.stringify({...defaults,...manifest},null,2));
      const bytes=zipSync(files,{level:6});if(bytes.length>12*1024*1024)throw new Error("ZIP 超过 12 MiB");
      await onCreate(new File([bytes],manifest.id+"-v"+manifest.version+".zip",{type:"application/zip"}),manifest.categoryId);
      setError("");
    }catch(e){setError(e instanceof Error?e.message:"请检查主题配置");}
  }
  return <div style={{display:"grid",gridTemplateColumns:"minmax(0,1fr) minmax(210px,270px)",gap:20}}>
    <Form form={form} layout="vertical" initialValues={defaults} onValuesChange={(_,all)=>setValue({...defaults,...all,config:{...defaults.config,...all.config}})}>
      {error&&<Alert type="error" message={error} showIcon style={{marginBottom:12}}/>}
      <Space wrap align="start"><Form.Item label="主题 ID" name="id" rules={[{required:true,pattern:/^[a-z0-9][a-z0-9_-]{0,47}$/,message:"1–48 位小写字母、数字、下划线或连字符"}]}><Input placeholder="dream-galaxy"/></Form.Item>
        <Form.Item label="主题名称" name="name" rules={[{required:true,max:100}]}><Input/></Form.Item>
        <Form.Item label="版本" name="version" rules={[{required:true}]}><InputNumber min={1} precision={0}/></Form.Item>
        <Form.Item label="分类" name="categoryId"><Select style={{minWidth:120}} options={[{value:"all",label:"全部"},...categories.map(c=>({value:c.id,label:c.label}))]}/></Form.Item></Space>
      <Form.Item label="主题介绍" name="description"><Input.TextArea rows={2} maxLength={500}/></Form.Item>
      <Space><Form.Item label="最低 App VersionCode" name="minAppVersionCode"><InputNumber min={1} precision={0}/></Form.Item><Form.Item label="最低引擎版本" name="minEngineVersion"><InputNumber min={1} precision={0}/></Form.Item></Space>
      <Tabs destroyInactiveTabPane={false} items={[
        {key:"background",label:"背景",forceRender:true,children:<>{field("background","rendererId","背景样式",select({flowing:"动态流光",blur:"动态封面",black:"纯黑",gradient:"渐变",image:"图片",underwater:"水下",cosmic:"星空",winter:"冰雪"}))}<Space wrap>{[0,1,2].map(i=><Form.Item key={i} label={"星空色 "+(i+1)} name={["config","background","cosmicColors",i]}><ColorField/></Form.Item>)}</Space><Space wrap>{[0,1,2].map(i=><Form.Item key={i} label={"渐变色 "+(i+1)} name={["config","background","colors",i]}><ColorField/></Form.Item>)}</Space>{field("background","scrimAlpha","遮罩浓度",slider(0,.85,.01))}{asset("background","自定义背景",true)}</>},
        {key:"cover",label:"封面",forceRender:true,children:<>{field("coverStage","type","舞台形态",select({"classic-disc":"经典圆盘","vinyl-player":"黑胶唱片机"}))}{field("coverStage","vinylFrame","黑胶装饰框",select({none:"无","water-ring":"水环","ice-crystal":"冰晶","gold-ring":"金色星环"}))}{asset("frame","自定义装饰框")}</>},
        {key:"particles",label:"粒子",forceRender:true,children:<>{field("particles","preset","粒子样式",select({none:"无",bubbles:"气泡",snow:"雪花",leaves:"落叶",rain:"雨滴",stardust:"星尘"}))}{field("particles","density","密度",slider(0,75))}{field("particles","speed","速度",slider(.4,2,.05))}{field("particles","wind","风向",slider(-2,2,.1))}{asset("sprite","自定义粒子资源")}</>},
        {key:"icons",label:"图标",forceRender:true,children:<>{field("buttons","iconPack","图标风格",select({pm:"经典",bubble:"气泡",frost:"冰霜"}))}{field("buttons","iconTint","图标颜色",<ColorField/>)}</>},
        {key:"buttons",label:"按钮",forceRender:true,children:<>{field("buttons","shell","材质",select({none:"无",liquid:"流体",frosted:"磨砂",frozen:"冰冻"}))}{field("buttons","scope","应用范围",select({all:"全部 13 个",lower:"下方 11 个",controls:"播放控制 5 个"}))}{field("buttons","shellTint","底壳颜色",<ColorField/>)}</>},
        {key:"progress",label:"进度条",forceRender:true,children:<>{field("progress","rendererId","进度条样式",select({classic:"经典",water:"水波",winter:"冰雪",planet:"星球星轨",stylized:"自定义"}))}{field("progress","planetShape","滑块形态",<Select options={shapes}/>)}{field("progress","bodyTint","星体着色",select({realistic:"真实",custom:"自定义"}))}<Space wrap>{field("progress","orbColor","星体颜色",<ColorField/>)}{field("progress","particleColor","星轨主色",<ColorField/>)}{field("progress","particleSubColor","星轨辅色",<ColorField/>)}</Space>{field("progress","sizeDp","星体尺寸",slider(8,15.5,.1))}{field("progress","glow","发光强度",slider(.4,1.7,.05))}{field("progress","haloScale","光晕大小",slider(.5,1.5,.05))}{field("progress","shockwave","震波强度",slider(0,1.5,.05))}{asset("thumb","自定义滑块")}</>}
      ]}/>
      {asset("preview","主题卡片缩略图（可选）",true)}
      <div style={{marginTop:16}}><Button type="primary" loading={busy} onClick={()=>void generate()}>生成 ZIP 并上传草稿</Button></div>
    </Form>
    <Card size="small" title="实时示意预览"><ThemePreview config={value.config} background={assets.background}/><Typography.Paragraph type="secondary" style={{marginTop:12}}>预览为 Web 示意，实际动效以 PM 原生渲染为准。</Typography.Paragraph></Card>
  </div>;
}
