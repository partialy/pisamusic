const actions=new Set(["script_init","script_resolve","script_import","script_update","script_test","script_delete","script_enable","script_reorder","script_configure","script_export","script_preview","script_rollback"]);
const codes=new Set(["CANCELLED","SCRIPT_TIMEOUT","SCRIPT_RUNTIME_ERROR","HTTP_NETWORK_ERROR","RUNTIME_EXITED","RUNTIME_START_FAILED","BRIDGE_UNAVAILABLE","INVALID_MEDIA_URL","NO_RESOURCE","RUNTIME_BUSY","CIRCUIT_OPEN","SECURITY_VIOLATION","HOST_ACCESS_DENIED","IMPORT_STALE","IMPORT_EXPIRED","AUTHORIZATION_REQUIRED","ACCESS_DENIED","QUOTA_EXHAUSTED","METADATA_INCOMPLETE","SOURCE_UNSUPPORTED","QUALITY_UNSUPPORTED","ROUTE_CHANGED","DUPLICATE_SCRIPT","SCRIPT_TOO_LARGE","INVALID_METADATA","NOT_INITIALIZED"]);
export function safeCustomSourceFields(outcome:string,details:{customAction?:unknown;customVersion?:unknown;customCode?:unknown}){
 const action=typeof details.customAction==="string"&&actions.has(details.customAction)?details.customAction:"other";
 const versionFingerprint=typeof details.customVersion==="string"&&/^[a-f0-9]{64}$/.test(details.customVersion)?details.customVersion.slice(0,16):undefined;
 const errorCode=outcome==="failed"?(typeof details.customCode==="string"&&codes.has(details.customCode)?details.customCode:"SCRIPT_RUNTIME_ERROR"):outcome==="cancelled"?"CANCELLED":null;
 return {errorCode,payloadJson:JSON.stringify({action,versionFingerprint})};
}
