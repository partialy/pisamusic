import { beginDiagnostic } from "./capture";
import { diagnosticErrorDetails } from "./searchDetails";

/** Only inspect error response bodies, never consume audio/image or successful streams. */
export async function readHttpFailureBody(response: Response): Promise<unknown> {
  const type = response.headers.get("content-type") ?? "";
  if (!/(?:json|text|xml|html|problem)/i.test(type) || !response.body) return "[NON_TEXT_RESPONSE]";
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  const timeout = setTimeout(() => { void reader.cancel().catch(()=>{}); }, 800);
  try {
    while (total < 4096) {
      const {done,value} = await reader.read();
      if (done) break;
      const chunk = value.subarray(0,4096-total);
      chunks.push(chunk);total += chunk.length;
    }
    return Buffer.concat(chunks).toString("utf8");
  } catch { return "[RESPONSE_READ_FAILED]"; }
  finally {clearTimeout(timeout);void reader.cancel().catch(()=>{});}
}
type Fetcher = (url:string,options?:RequestInit)=>Promise<Response>;
export async function diagnosticFetch(url:string,options:RequestInit={},fetcher:Fetcher=fetch,privateBody=false):Promise<Response>{
  const finish=beginDiagnostic("network_gateway");
  const method=options.method??"GET";
  try{
    const response=await fetcher(url,options);
    if(!response.ok){
      let body:unknown;
      if(!privateBody){try{body=await readHttpFailureBody(response.clone());}catch{body="[RESPONSE_UNAVAILABLE]";}}
      finish("failed",{status:response.status,httpFailure:{url,method,headers:options.headers,body:options.body,responseHeaders:response.headers,response:body,privateBody}});
    }else finish("ok",{status:response.status});
    return response;
  }catch(error){
    finish(options.signal?.aborted && options.signal.reason?.name !== "TimeoutError"?"cancelled":"failed",{...diagnosticErrorDetails(error),httpFailure:{url,method,headers:options.headers,body:options.body,privateBody}});
    throw error;
  }
}
