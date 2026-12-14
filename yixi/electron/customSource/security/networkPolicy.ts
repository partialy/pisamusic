import {BlockList,isIP} from "node:net";
import {lookup} from "node:dns/promises";

const denied4=new BlockList();
for(const [ip,bits] of [["0.0.0.0",8],["10.0.0.0",8],["100.64.0.0",10],["127.0.0.0",8],["169.254.0.0",16],["172.16.0.0",12],["192.0.0.0",24],["192.0.2.0",24],["192.88.99.0",24],["192.168.0.0",16],["198.18.0.0",15],["198.51.100.0",24],["203.0.113.0",24],["224.0.0.0",3]] as const)denied4.addSubnet(ip,bits,"ipv4");
const allowed6=new BlockList();allowed6.addSubnet("2000::",3,"ipv6");
const denied6=new BlockList();
for(const [ip,bits] of [["2001::",23],["2001:db8::",32],["2002::",16],["3fff::",20]] as const)denied6.addSubnet(ip,bits,"ipv6");
export function isPublicAddress(address:string):boolean{
 const version=isIP(address);
 if(version===4)return !denied4.check(address,"ipv4");
 if(version===6)return !address.includes("%")&&allowed6.check(address,"ipv6")&&!denied6.check(address,"ipv6");
 return false;
}
export function parseNetworkUrl(raw:string,httpsOnly=false):URL{
 if(typeof raw!=="string"||raw.length>8192)throw Error("INVALID_URL");
 const url=new URL(raw);
 if((httpsOnly?url.protocol!=="https:":!["http:","https:"].includes(url.protocol))||url.username||url.password||url.hash)throw Error("INVALID_URL");
 const host=url.hostname.replace(/^\[|\]$/g,"").toLowerCase().replace(/\.$/,"");
 if(!host||host==="localhost"||host.endsWith(".localhost")||host.endsWith(".local")||host.endsWith(".internal")||(!isIP(host)&&!host.includes(".")))throw Error("SECURITY_VIOLATION");
 if(isIP(host)&&!isPublicAddress(host))throw Error("SECURITY_VIOLATION");
 return url;
}
export type Address={address:string;family:number};
export type ResolveAddresses=(host:string)=>Promise<Address[]>;
const dns:ResolveAddresses=host=>lookup(host,{all:true,verbatim:true});
export async function resolvePublicTarget(url:URL,resolve:ResolveAddresses=dns):Promise<Address>{
 const host=url.hostname.replace(/^\[|\]$/g,"");
 const direct=isIP(host);
 const addresses=direct?[{address:host,family:direct}]:await resolve(host);
 if(!addresses.length||addresses.some(a=>isIP(a.address)!==a.family||!isPublicAddress(a.address)))throw Error("SECURITY_VIOLATION");
 return addresses[0];
}
