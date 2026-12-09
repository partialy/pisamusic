/** Manual match takes priority over original sidecar and automatic match. */
export async function resolveLocalLyricPriority<T>(manual:T|null|undefined,readOriginal:()=>Promise<T|null|undefined>,readAutomatic:()=>T|null|undefined,empty:()=>T):Promise<T>{
  if(manual)return manual;
  return await readOriginal() ?? readAutomatic() ?? empty();
}
