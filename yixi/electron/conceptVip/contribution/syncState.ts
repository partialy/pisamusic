/** Strict, credential-free projection of the server sync contract. */
export type SyncState={credentialId:string;revision:number;enabled:boolean;autoSync:boolean;refreshOwner:"client"|"server";loginMode:"client_login"|"server_login"|"unknown"};
export function readSyncState(raw:unknown,expectedId:string):SyncState{
  if(!raw||typeof raw!=="object"||Array.isArray(raw))throw Error("同步状态不可用");
  const r=raw as Record<string,unknown>;
  if(!/^[a-zA-Z0-9_-]{1,64}$/.test(expectedId)||r.credentialId!==expectedId||r.source!=="kg-lite"||
    typeof r.revision!=="number"||!Number.isSafeInteger(r.revision)||r.revision<1||
    typeof r.enabled!=="boolean"||typeof r.autoSync!=="boolean"||
    (r.refreshOwner!=="client"&&r.refreshOwner!=="server"))throw Error("同步状态不可用");
  const a=r.authorization&&typeof r.authorization==="object"?r.authorization as Record<string,unknown>:{};
  const loginMode=a.loginMode==="client_login"||a.loginMode==="server_login"?a.loginMode:"unknown";
  if(r.autoSync&&(!r.enabled||r.refreshOwner!=="client"||loginMode!=="client_login"))throw Error("同步状态不一致");
  return {credentialId:expectedId,revision:r.revision,enabled:r.enabled,autoSync:r.autoSync,refreshOwner:r.refreshOwner,loginMode};
}
