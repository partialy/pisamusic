<template>
  <section class="concept-vip-page">
    <header class="page-heading">
      <div><h1>概念会员</h1><p>账号在当前设备独立保存，扫码登录与设备注册不经过 Pisa Music Server。</p></div>
      <n-button type="primary" :disabled="busy" @click="openLogin()">添加账号</n-button>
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
        <n-button v-if="account.hasDeviceBinding" secondary :disabled="busy" @click="prepareContribution(account.userid)">投稿萤火</n-button>
        <n-button v-if="account.hasDeviceBinding" secondary :disabled="busy" @click="prepareContribution(account.userid,true)">重新授权投稿</n-button>
        <n-button secondary :disabled="busy" @click="queryContribution(account.userid)">投稿状态</n-button>
        <n-button secondary :disabled="busy" @click="openLogin(account.userid)">重新登录</n-button>
        <n-popconfirm @positive-click="remove(account.userid)">
          <template #trigger><n-button secondary type="error" :disabled="busy">删除账号</n-button></template>
          仅删除本地账号，不撤回已有萤火投稿。
        </n-popconfirm>
      </n-space>
    </article>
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
        <n-button v-if="loginError||session?.state==='expired'" secondary @click="openLogin(target)">重新获取二维码</n-button>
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
import type { ConceptVipAccountView, ConceptVipQrView, ConceptVipVipView, ConceptContributionConsent, ConceptVipHistoryView } from "@/types/conceptVip";
defineOptions({name:"ConceptVipView"});
const accounts=ref<ConceptVipAccountView[]>([]), vip=ref<Record<string,ConceptVipVipView>>({});
const busy=ref(false), error=ref(""), show=ref(false), loginError=ref("");
const session=ref<ConceptVipQrView>(),target=ref<string>();
let generation=0, timer:ReturnType<typeof setTimeout>|undefined;
let disposed=false;
const consent=ref<ConceptContributionConsent>();
const history=ref<ConceptVipHistoryView>();
function calendarDays(month:string){const [y,m]=month.split("-").map(Number);const count=new Date(y,m,0).getDate();return Array.from({length:count},(_,i)=>month+"-"+String(i+1).padStart(2,"0"));}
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
async function openLogin(uid?:string){
  await closeLogin();if(disposed)return;const attempt=++generation;target.value=uid;show.value=true;
  try{
    const value=await electronAPI.conceptVipStartQr(uid);
    if(attempt!==generation){await electronAPI.conceptVipCancelQr(value.id);return;}
    session.value=value;arm(attempt);
  }catch{if(attempt===generation)loginError.value="获取二维码失败，请重试";}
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
      await refresh();return;
    }
    if(value.state!=="expired")arm(attempt);
  }catch{if(attempt===generation){stopTimer();loginError.value="扫码状态查询失败，请重新获取二维码";}}
}
onMounted(refresh);onBeforeUnmount(()=>{disposed=true;void closeLogin();void closeContribution();});
</script>
<style scoped>
.concept-vip-page{padding:24px;display:flex;flex-direction:column;gap:16px;max-width:960px;margin:0 auto;color:var(--text-primary)}
.page-heading,.account-heading{display:flex;justify-content:space-between;align-items:center;gap:12px}
.page-heading h1{font-size:23px;margin:0 0 6px}.page-heading p,.account-heading p,.account-card p{margin:6px 0;color:var(--text-secondary)}
.account-card{background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:14px;padding:18px;display:flex;flex-direction:column;gap:12px}
.qr-panel{display:flex;flex-direction:column;gap:12px;align-items:center;padding:8px}
.qr-quiet{background:#fff;border-radius:8px;padding:12px;line-height:0}
.history-grid{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:5px}.history-day{border:1px solid var(--border-subtle);border-radius:8px;padding:6px 2px;display:flex;flex-direction:column;align-items:center;gap:4px}.history-day span{font-size:11px;color:var(--text-secondary)}
.contribution-panel{display:flex;flex-direction:column;gap:12px}.consent-text{white-space:pre-wrap;overflow-wrap:anywhere;max-height:260px;overflow:auto;color:var(--text-secondary)}
</style>
