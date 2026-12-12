<template>
  <section class="concept-vip-page">
    <header class="page-heading">
      <div><h1>概念会员</h1><p>账号在当前设备独立保存，扫码登录与设备注册不经过 Pisa Music Server。</p></div>
      <n-space><n-button secondary :disabled="busy" @click="openMonitor">状态检查</n-button><n-button type="primary" :disabled="busy" @click="openLogin()">添加账号</n-button></n-space>
    </header>
    <n-alert v-if="error" type="error" :bordered="false">{{error}}</n-alert>
    <n-empty v-if="!accounts.length && !busy && !error" description="暂无概念版账号" />
    <article v-for="account in accounts" :key="account.userid" class="account-card">
      <div class="account-heading">
        <div><strong>{{account.nickname || '概念版账号'}}</strong><p>UID：{{account.userid}}</p></div>
        <n-tag :bordered="false" :type="account.hasDeviceBinding?'success':'warning'">{{account.hasDeviceBinding?'设备已绑定':'设备待绑定'}}</n-tag>
      </div>
      <div v-if="vip[account.userid]?.state==='known'">
        <p v-for="entry in knownEntries(account.userid)" :key="entry.productType">{{entry.productType}} · {{entry.active?'有效':'未生效'}} · {{entry.endAt?formatTime(entry.endAt):'暂无到期时间'}}</p>
        <p v-if="!knownEntries(account.userid).length">未查询到会员权益</p>
      </div>
      <p v-else-if="vip[account.userid]?.state==='unknown'">会员状态暂无法确认</p>
      <n-space>
        <n-button v-if="!account.hasDeviceBinding" secondary :disabled="busy" @click="bindDevice(account.userid)">补绑设备</n-button>
        <n-button secondary :disabled="busy" @click="query(account.userid)">查询会员</n-button>
        <n-button v-if="account.hasDeviceBinding" secondary :disabled="busy" @click="queryHistory(account.userid)">领取记录</n-button>
        <n-button v-if="account.hasDeviceBinding" secondary :disabled="busy" @click="verifyReceipt(account.userid)">核验今日领取</n-button>
        <n-button v-if="account.hasDeviceBinding" secondary :disabled="busy" @click="prepareContribution(account.userid)">投稿萤火</n-button>
        <n-button v-if="account.hasDeviceBinding" secondary :disabled="busy" @click="prepareContribution(account.userid,true)">重新授权投稿</n-button>
        <n-button secondary :disabled="busy" @click="queryContribution(account.userid)">投稿状态</n-button>
        <n-button secondary :disabled="busy" @click="querySync(account.userid)">凭据同步</n-button>
        <n-button secondary :disabled="busy" @click="openLogin(account.userid)">重新登录</n-button>
        <n-popconfirm @positive-click="remove(account.userid)">
          <template #trigger><n-button secondary type="error" :disabled="busy">删除账号</n-button></template>
          仅删除本地账号，不撤回已有萤火投稿。
        </n-popconfirm>
      </n-space>
    </article>
    <AppModal :show="!!monitorDraft" title="会员状态检查" :width="500" :close-disabled="monitorSaving" @update:show="v=>{if(!v)monitorDraft=undefined}">
      <div v-if="monitorDraft" class="contribution-panel monitor-panel">
        <n-alert type="info">仅查询已授权本机账号的会员状态，不执行领取、不换票、不上传凭据。每天最多一次，应用完全退出后不会执行。</n-alert>
        <n-checkbox v-model:checked="monitorDraft.startup">应用启动时检查</n-checkbox>
        <n-checkbox v-model:checked="monitorDraft.daily">每日定时检查</n-checkbox>
        <label>每日检查时间（设备本地时间） <input class="monitor-time" type="time" v-model="monitorTime" :disabled="!monitorDraft.daily"></label>
        <n-checkbox v-model:checked="monitorDraft.notify">检查结束发送系统通知</n-checkbox>
        <strong>检查账号（最多 20 个）</strong>
        <n-checkbox v-for="a in accounts.filter(a=>a.hasDeviceBinding)" :key="a.userid" :checked="monitorDraft.accounts.includes(a.userid)" @update:checked="v=>toggleMonitorAccount(a.userid,v)">{{a.nickname||a.userid}}</n-checkbox>
        <n-empty v-if="!accounts.some(a=>a.hasDeviceBinding)" description="暂无已绑定设备的账号"/>
        <strong>最近检查记录（本机）</strong>
        <p v-if="!monitorRecords.length">暂无记录</p>
        <div v-for="r in monitorRecords.slice(0,monitorLimit)" :key="r.uid+'-'+r.at" class="monitor-record">
          <span>{{accounts.find(a=>a.userid===r.uid)?.nickname||r.uid}} · {{r.trigger==="startup"?"启动":"定时"}}</span>
          <span>{{formatTime(r.at)}} · {{r.state==="known"?"已查询，有效权益 "+r.active+" 项":r.state==="error"?"查询失败":"状态未确认"}}</span>
        </div>
        <n-button v-if="monitorLimit<monitorRecords.length" secondary @click="monitorLimit+=20">查看更多（{{Math.min(monitorLimit,monitorRecords.length)}} / {{monitorRecords.length}}）</n-button>
        <n-alert v-if="monitorError" type="warning">{{monitorError}}</n-alert>
      </div>
      <template #footer><n-button secondary :disabled="monitorSaving" @click="monitorDraft=undefined">取消</n-button><n-button type="primary" :loading="monitorSaving" @click="saveMonitor">保存</n-button></template>
    </AppModal>
    <AppModal :show="!!consent"  :title="consent?.updating ? '重新授权投稿' : '投稿萤火'" :width="460" @update:show="v=>{if(!v)closeContribution()}">
      <div v-if="consent" class="contribution-panel">
        <p>账号 UID：{{consent.userid}}</p>
        <p>确认后将向 Pisa Music Server 提交此账号的完整登录凭据及设备标识。请仅授权本人账号。</p>
        <p v-if="consent.updating">将更新原投稿，自动同步保持关闭；由服务端按审核结果处理。</p>
        <div class="consent-text">{{consent.consentText}}</div>
        <n-checkbox v-model:checked="consentAccepted" :disabled="submitting">我已阅读并同意授权</n-checkbox>
        <n-alert v-if="contributionError" type="warning">{{contributionError}}</n-alert>
      </div>
      <template #footer><n-button secondary :disabled="submitting" @click="closeContribution">取消</n-button><n-button type="primary" :loading="submitting" :disabled="!consentAccepted" @click="submitContribution">确认投稿</n-button></template>
    </AppModal>
    <AppModal :show="!!syncState" title="凭据同步" :width="460" :close-disabled="revoking" :mask-closable="false" @update:show="v=>{if(!v)closeSync()}">
      <div v-if="syncState" class="contribution-panel">
        <p>投稿登录方式：{{syncState.loginMode==="client_login"?"客户端":syncState.loginMode==="server_login"?"Server":"未知"}}</p>
        <p>刷新责任方：{{syncState.refreshOwner==="client"?"客户端":"Server"}}</p>
        <p>自动同步：{{syncState.autoSync?"已启用":"未启用"}}</p>
        <p>当前凭据版本：{{syncState.revision}}</p>
        <n-alert v-if="syncState.refreshOwner==='client'" type="warning">本地自动换票尚未通过联调。撤销客户端同步授权后，不会自动恢复管理员暂停的 Server 刷新任务。</n-alert>
        <n-alert v-else type="info">当前保留 Server 刷新责任；本地自动换票未验证，暂不开放接管。</n-alert>
        <n-alert v-if="syncState.pendingConflict" type="warning">上一笔同步已停止，请核对状态后重新授权投稿。</n-alert>
        <n-alert v-else-if="syncState.pendingSync" type="warning">上一笔同步结果未确认，只允许重试原请求。</n-alert>
        <n-button v-if="syncState.autoSync && syncState.revokeTicket && !syncState.pendingSync" secondary :disabled="revoking" @click="startRenewal">扫码续登并同步</n-button>
        <n-button v-if="syncState.autoSync && syncState.revokeTicket && syncState.pendingSync && !syncState.pendingConflict" secondary :loading="revoking" @click="retryRenewal">重试原同步请求</n-button>
        <p v-if="syncState.autoSync">续登并同步将把本人账号新登录凭据提交至已授权的 Pisa Music Server，不会新建投稿。</p>
        <n-checkbox v-if="syncState.revokeTicket" v-model:checked="revokeAccepted" :disabled="revoking">确认停止客户端同步授权</n-checkbox>
        <n-alert v-if="syncError" type="warning">{{syncError}}</n-alert>
      </div>
      <template #footer><n-button secondary :disabled="revoking" @click="closeSync">关闭</n-button><n-button v-if="syncState?.revokeTicket" type="warning" :loading="revoking" :disabled="!revokeAccepted" @click="revokeSync">撤销授权</n-button></template>
    </AppModal>
    <AppModal :show="!!history" title="本月领取记录" :width="460" @update:show="v=>{if(!v)history=undefined}">
      <div v-if="history" class="contribution-panel">
        <p>{{history.month}} · 北京时间 · 仅显示上游明确返回的状态</p>
        <div class="history-grid">
          <div v-for="day in calendarDays(history.month)" :key="day" class="history-day">
            <strong>{{Number(day.slice(-2))}}</strong><span>{{history.records.find(r=>r.date===day)?.received===true?"已领":history.records.find(r=>r.date===day)?.received===false?"未领":"—"}}</span>
          </div>
        </div>
        <n-alert v-if="history.state==='unknown'" type="warning">暂未取得可确认的领取记录，不代表本月没有领取。</n-alert>
        <p>— 表示状态未确认，不等同于未领取。</p>
      </div>
      <template #footer><n-button secondary @click="history=undefined">关闭</n-button></template>
    </AppModal>
    <AppModal :show="show" title="扫码登录" :width="400" @update:show="v=>{if(!v)closeLogin()}">
      <div class="qr-panel">
        <n-spin v-if="!session&&!loginError" />
        <div v-if="session?.qrUrl" class="qr-quiet"><QrcodeVue :value="session.qrUrl" :size="220" :margin="3" /></div>
        <p v-if="session">{{statusText[session.state]}}</p>
        <n-alert v-if="loginError" type="warning" :bordered="false">{{loginError}}</n-alert>
        <p v-if="renewalMode && (loginError||session?.state==='expired')">请关闭后重新进入凭据同步，重新确认当前授权。</p>
        <n-button v-else-if="loginError||session?.state==='expired'" secondary @click="openLogin(target)">重新获取二维码</n-button>
      </div>
      <template #footer><n-button secondary @click="closeLogin">关闭</n-button></template>
    </AppModal>
  </section>
</template>
<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import { NAlert, NButton, NCheckbox, NEmpty, NPopconfirm, NSpace, NSpin, NTag } from "naive-ui";
import QrcodeVue from "qrcode.vue";
import AppModal from "@/components/common/AppModal.vue";
import electronAPI from "@/utils/electron";
import type { ConceptVipAccountView, ConceptVipQrView, ConceptVipVipView, ConceptContributionConsent, ConceptVipHistoryView, ConceptVipSyncState, ConceptVipMonitorSettings, ConceptVipMonitorData } from "@/types/conceptVip";
defineOptions({name:"ConceptVipView"});
const accounts=ref<ConceptVipAccountView[]>([]), vip=ref<Record<string,ConceptVipVipView>>({});
const busy=ref(false), error=ref(""), show=ref(false), loginError=ref("");
const session=ref<ConceptVipQrView>(),target=ref<string>();
let generation=0, timer:ReturnType<typeof setTimeout>|undefined;
let disposed=false;
const consent=ref<ConceptContributionConsent>();
const history=ref<ConceptVipHistoryView>();
const syncState=ref<ConceptVipSyncState>(),syncUid=ref<string>(),revoking=ref(false),revokeAccepted=ref(false),syncError=ref("");
const renewalMode=ref(false);
const monitorDraft=ref<ConceptVipMonitorSettings>(),monitorRecords=ref<ConceptVipMonitorData["records"]>([]),monitorSaving=ref(false),monitorError=ref(""),monitorTime=ref("08:00"),monitorLimit=ref(20);
async function openMonitor(){
  if(busy.value)return;busy.value=true;
  try{const d=await electronAPI.conceptVipMonitorView();if(disposed)return;
    monitorDraft.value={...d.settings,accounts:[...d.settings.accounts]};monitorRecords.value=d.records;monitorLimit.value=20;
    monitorTime.value=String(Math.floor(d.settings.minute/60)).padStart(2,"0")+":"+String(d.settings.minute%60).padStart(2,"0");monitorError.value="";
  }catch{error.value="无法读取状态检查设置";}finally{busy.value=false;}
}
function toggleMonitorAccount(uid:string,checked:boolean){
  const s=monitorDraft.value;if(!s)return;
  if(checked){if(s.accounts.length>=20){monitorError.value="最多选择 20 个账号";return;}s.accounts=[...new Set([...s.accounts,uid])];}
  else s.accounts=s.accounts.filter(u=>u!==uid);
}
async function saveMonitor(){
  const d=monitorDraft.value;if(!d||monitorSaving.value)return;
  if(!/^([01]\d|2[0-3]):[0-5]\d$/.test(monitorTime.value)){monitorError.value="请输入有效的检查时间";return;}
  if((d.startup||d.daily)&&!d.accounts.length){monitorError.value="请至少选择一个检查账号";return;}
  const [h,m]=monitorTime.value.split(":").map(Number);monitorSaving.value=true;monitorError.value="";
  try{await electronAPI.conceptVipMonitorSettings({...d,minute:h*60+m});monitorDraft.value=undefined;window.$notification?.success({title:"会员状态检查",content:"设置已保存"});}
  catch{monitorError.value="保存失败，请确认账号已绑定设备";}finally{monitorSaving.value=false;}
}
async function querySync(uid:string){
  if(busy.value||syncState.value)return;busy.value=true;error.value="";
  try{
    const state=await electronAPI.conceptVipSyncState(uid);
    if(disposed){if(state?.revokeTicket)await electronAPI.conceptVipSyncCancel(state.revokeTicket);return;}
    if(!state){window.$notification?.info({title:"凭据同步",content:"当前设备暂无可关联的已审核投稿"});return;}
    syncUid.value=uid;syncState.value=state;revokeAccepted.value=false;syncError.value="";
  }catch(e){error.value=e instanceof Error?e.message:"同步状态查询失败";}finally{busy.value=false;}
}
async function closeSync(){
  if(revoking.value)return;const ticket=syncState.value?.revokeTicket;
  syncState.value=undefined;syncUid.value=undefined;revokeAccepted.value=false;syncError.value="";
  if(ticket)try{await electronAPI.conceptVipSyncCancel(ticket);}catch{}
}
async function startRenewal(){
  const uid=syncUid.value,ticket=syncState.value?.revokeTicket;
  if(!uid||!ticket||!syncState.value?.autoSync||syncState.value.pendingSync||revoking.value)return;
  syncState.value=undefined;syncUid.value=undefined;
  await openLogin(uid,ticket);
}
async function retryRenewal(){
  const ticket=syncState.value?.revokeTicket;if(!ticket||revoking.value)return;
  revoking.value=true;syncError.value="";
  try{const result=await electronAPI.conceptVipSyncRetry(ticket);notifyRenewal(result);}
  catch{syncError.value="同步结果未确认，请重新查询状态";}
  finally{revoking.value=false;if(syncState.value)syncState.value={...syncState.value,revokeTicket:undefined};}
}
function notifyRenewal(result:string){
  if(result==="synced")window.$notification?.success({title:"凭据同步",content:"同步已确认"});
  else if(result==="unchanged")window.$notification?.info({title:"凭据同步",content:"凭据未变更，无需同步"});
  else window.$notification?.warning({title:"凭据同步",content:result==="conflict"?"同步已停止，请核对授权或重新授权投稿":"同步未确认，请查询凭据同步状态"});
}
async function revokeSync(){
  const ticket=syncState.value?.revokeTicket;if(!ticket||!revokeAccepted.value||revoking.value)return;
  revoking.value=true;syncError.value="";
  try{syncState.value=await electronAPI.conceptVipSyncRevoke(ticket,true);revokeAccepted.value=false;
    window.$notification?.success({title:"凭据同步",content:"已撤销客户端同步授权"});}
  catch{syncError.value="撤销未确认，请关闭后重新查询状态";revokeAccepted.value=false;await electronAPI.conceptVipSyncCancel(ticket).catch(()=>{});if(syncState.value)syncState.value={...syncState.value,revokeTicket:undefined};}
  finally{revoking.value=false;}
}
function calendarDays(month:string){const [y,m]=month.split("-").map(Number);const count=new Date(y,m,0).getDate();return Array.from({length:count},(_,i)=>month+"-"+String(i+1).padStart(2,"0"));}
async function verifyReceipt(uid:string){
  if(busy.value)return;busy.value=true;error.value="";
  try{const r=await electronAPI.conceptVipVerifyReceipt(uid);if(disposed)return;
    const message=r.state==="claimed"?"上游记录显示今日已领取，已保存本地确认":r.state==="unclaimed"?"上游记录显示今日未领取，领取资格仍需确认":r.state==="conflict"?"本地记录与上游不一致，请在官方客户端核对":"今日领取状态尚未确认，请稍后核对";
    window.$notification?.info({title:"领取结果核验",content:r.day+" · "+message});
  }catch{error.value="领取结果核验失败，请稍后重试";}finally{busy.value=false;}
}
async function queryHistory(uid:string){if(busy.value)return;busy.value=true;error.value="";try{const result=await electronAPI.conceptVipHistory(uid);if(!disposed)history.value=result;}catch{error.value="领取记录查询失败，请稍后重试";}finally{busy.value=false;}}
const consentAccepted=ref(false),submitting=ref(false),contributionError=ref("");
async function queryContribution(uid:string){
  if(busy.value)return;busy.value=true;error.value="";
  try{const r=await electronAPI.conceptVipContributionStatus(uid);const content=!r?"当前设备暂无关联投稿":r.decision==="approved"?(r.enabled?"投稿已通过":"投稿已通过，当前未启用"):r.decision==="pending"?"等待审核":r.decision==="unknown"?"投稿结果尚未确认":r.decision==="expired"?"凭据失效":r.decision==="no_vip"?"会员条件不满足":"投稿未通过";window.$notification?.info({title:"萤火计划",content});}
  catch(e){error.value=e instanceof Error?e.message:"投稿状态查询失败";}finally{busy.value=false;}
}
async function prepareContribution(uid:string,reauthorize=false){
  if(busy.value||consent.value)return;
  busy.value=true;error.value="";
  try{const next=await electronAPI.conceptVipContributionPrepare(uid,reauthorize);if(disposed){await electronAPI.conceptVipContributionCancel(next.id);return;}consent.value=next;consentAccepted.value=false;contributionError.value="";}
  catch(e){error.value=e instanceof Error?e.message:"暂时无法投稿";}finally{busy.value=false;}
}
async function closeContribution(){
  if(submitting.value)return;const old=consent.value;consent.value=undefined;consentAccepted.value=false;contributionError.value="";if(old){try{await electronAPI.conceptVipContributionCancel(old.id);}catch{}}
}
async function submitContribution(){
  const current=consent.value;if(!current||!consentAccepted.value||submitting.value)return;
  submitting.value=true;contributionError.value="";
  try{const result=await electronAPI.conceptVipContributionSubmit(current.id,true);consent.value=undefined;consentAccepted.value=false;
    const text=result.decision==="approved"?(result.enabled?"投稿已通过":"投稿已通过，当前未启用"):result.decision==="pending"?"投稿已提交，等待审核":result.decision==="no_vip"?"会员权益不满足投稿条件":result.decision==="expired"?"账号凭据已失效":"投稿未通过";
    if(result.decision==="approved"||result.decision==="pending")window.$notification?.success({title:"萤火计划",content:text});else window.$notification?.warning({title:"萤火计划",content:text});
  }catch(e){contributionError.value=e instanceof Error?e.message:"投稿结果未确认，请勿重复创建申请";}finally{submitting.value=false;}
}
const statusText={waiting:"请使用酷狗扫码登录",confirming:"已扫码，请在手机上确认",expired:"二维码已过期",unknown:"登录状态暂无法确认",completed:"登录成功",cancelled:"已取消"};
function knownEntries(uid:string){const v=vip.value[uid];return v?.state==="known"?v.entries:[];}
function formatTime(at:number){return new Intl.DateTimeFormat("zh-CN",{timeZone:"Asia/Shanghai",dateStyle:"medium",timeStyle:"short"}).format(at)+"（北京时间）";}
async function refresh(){busy.value=true;error.value="";try{accounts.value=await electronAPI.conceptVipList();}catch{error.value="无法读取本地概念会员账号";}finally{busy.value=false;}}
async function query(uid:string){busy.value=true;error.value="";try{vip.value[uid]=await electronAPI.conceptVipQuery(uid);}catch{error.value="会员状态查询失败，请重试";}finally{busy.value=false;}}
async function remove(uid:string){busy.value=true;try{accounts.value=await electronAPI.conceptVipRemove(uid);delete vip.value[uid];}catch{error.value="删除账号失败，请重试";}finally{busy.value=false;}}
async function bindDevice(uid:string){
  busy.value=true;error.value="";
  try{
    const result=await electronAPI.conceptVipBindDevice(uid);
    if(result==="bound"||result==="already_bound"){await refresh();window.$notification?.success({title:"概念会员",content:"设备绑定成功"});}
    else error.value=result==="busy"?"设备注册正在进行或处于冷却期，请稍后重试":"设备注册未确认，请检查网络后重试";
  }catch{error.value="设备注册失败，请稍后重试";}finally{busy.value=false;}
}
function stopTimer(){if(timer!==undefined)clearTimeout(timer);timer=undefined;}
async function closeLogin(){
  generation++;stopTimer();show.value=false;session.value=undefined;loginError.value="";
  try{await electronAPI.conceptVipCancelQr();}catch{}
}
async function openLogin(uid?:string,ticket?:string){
  await closeLogin();if(disposed){if(ticket)await electronAPI.conceptVipSyncCancel(ticket).catch(()=>{});return;}const attempt=++generation;target.value=uid;renewalMode.value=!!ticket;show.value=true;
  try{
    const value=await electronAPI.conceptVipStartQr(uid,ticket);
    if(attempt!==generation){await electronAPI.conceptVipCancelQr(value.id);return;}
    session.value=value;arm(attempt);
  }catch{if(ticket)await electronAPI.conceptVipSyncCancel(ticket).catch(()=>{});if(attempt===generation)loginError.value="获取二维码或校验同步授权失败，请重试";}
}
function arm(attempt:number){
  stopTimer();if(!session.value||!show.value||attempt!==generation||session.value.state==="expired")return;
  timer=setTimeout(()=>void poll(attempt),Math.max(500,session.value.nextPollAt-Date.now()));
}
async function poll(attempt:number){
  const id=session.value?.id;if(!id||attempt!==generation)return;
  try{
    const value=await electronAPI.conceptVipPollQr(id);
    if(attempt!==generation)return;
    session.value=value;
    if(value.state==="completed"){
      await closeLogin();
      window.$notification?.success({title:"概念会员",content:value.hasDeviceBinding?"账号登录成功":"账号登录成功，设备尚未绑定"});
      if(value.syncResult)notifyRenewal(value.syncResult);
      await refresh();return;
    }
    if(value.state!=="expired")arm(attempt);
  }catch{if(attempt===generation){stopTimer();loginError.value="扫码状态查询失败，请重新获取二维码";}}
}
onMounted(refresh);onBeforeUnmount(()=>{disposed=true;void closeLogin();void closeContribution();void closeSync();});
</script>
<style scoped>
.concept-vip-page{padding:24px;display:flex;flex-direction:column;gap:16px;max-width:960px;margin:0 auto;color:var(--text-primary)}
.page-heading,.account-heading{display:flex;justify-content:space-between;align-items:center;gap:12px}
.page-heading h1{font-size:23px;margin:0 0 6px}.page-heading p,.account-heading p,.account-card p{margin:6px 0;color:var(--text-secondary)}
.account-card{background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:14px;padding:18px;display:flex;flex-direction:column;gap:12px}
.qr-panel{display:flex;flex-direction:column;gap:12px;align-items:center;padding:8px}
.qr-quiet{background:#fff;border-radius:8px;padding:12px;line-height:0}
.history-grid{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:5px}.history-day{border:1px solid var(--border-subtle);border-radius:8px;padding:6px 2px;display:flex;flex-direction:column;align-items:center;gap:4px}.history-day span{font-size:11px;color:var(--text-secondary)}
.monitor-panel{max-height:55vh;overflow:auto}.monitor-time{background:var(--surface-card);color:var(--text-primary);border:1px solid var(--border-subtle);border-radius:6px;padding:6px}.monitor-record{display:flex;flex-direction:column;gap:4px;font-size:12px;color:var(--text-secondary);border-bottom:1px solid var(--border-subtle);padding:6px 0}
.contribution-panel{display:flex;flex-direction:column;gap:12px}.consent-text{white-space:pre-wrap;overflow-wrap:anywhere;max-height:260px;overflow:auto;color:var(--text-secondary)}
</style>
