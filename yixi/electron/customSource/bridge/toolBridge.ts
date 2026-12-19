import {createHash,createCipheriv,createPublicKey,publicEncrypt,constants,randomBytes} from "node:crypto";
import {deflateSync,inflateSync} from "node:zlib";
const max=1024*1024;
function bytes(value:unknown):Buffer{
 if(!Array.isArray(value)||value.length>max||value.some(v=>!Number.isInteger(v)||v<0||v>255))throw Error("INVALID_BYTES");
 return Buffer.from(value);
}
function encoding(value:unknown):BufferEncoding{
 if(value===undefined)return "utf8";
 if(typeof value!=="string"||!["utf8","utf-8","hex","base64","binary","latin1","ascii","base64url","utf16le","ucs2"].includes(value))throw Error("INVALID_ENCODING");
 return value as BufferEncoding;
}
const out=(b:Buffer)=>{if(b.length>max)throw Error("TOOL_LIMIT");return Array.from(b);};
export function callTool(method:string,args:unknown[]):unknown{
 switch(method){
  case "buffer.from":{
   if(typeof args[0]==="string"){if(args[0].length>max*2)throw Error("TOOL_LIMIT");return out(Buffer.from(args[0],encoding(args[1])));}
   return out(bytes(args[0]));
  }
  case "buffer.toString":return bytes(args[0]).toString(encoding(args[1]));
  case "crypto.md5":{
   if(typeof args[0]==="string"&&args[0].length<=max)return createHash("md5").update(args[0]).digest("hex");
   return createHash("md5").update(bytes(args[0])).digest("hex");
  }
  case "crypto.randomBytes":{
   const n=args[0];if(typeof n!=="number"||!Number.isInteger(n)||n<0||n>65536)throw Error("TOOL_LIMIT");
   return out(randomBytes(n));
  }
  case "crypto.aesEncrypt":{
   const mode=args[1];if(typeof mode!=="string"||!/^aes-(128|192|256)-(cbc|ecb|ctr|cfb|ofb)$/.test(mode))throw Error("INVALID_MODE");
   const key=bytes(args[2]),iv=args[3]==null?null:bytes(args[3]);
   const cipher=createCipheriv(mode,key,iv);return out(Buffer.concat([cipher.update(bytes(args[0])),cipher.final()]));
  }
  case "crypto.rsaEncrypt":{
   if(typeof args[1]!=="string"||args[1].length>16384)throw Error("INVALID_KEY");
   const key=createPublicKey(args[1]),bits=key.asymmetricKeyDetails?.modulusLength;
   if(key.asymmetricKeyType!=="rsa"||!bits||bits<1024||bits>4096)throw Error("INVALID_KEY");
   const data=bytes(args[0]),size=Math.ceil(bits/8);if(data.length>size)throw Error("INVALID_BYTES");
   return out(publicEncrypt({key,padding:constants.RSA_NO_PADDING},Buffer.concat([Buffer.alloc(size-data.length),data])));
  }
  case "zlib.inflate":return out(inflateSync(bytes(args[0]),{maxOutputLength:max}));
  case "zlib.deflate":return out(deflateSync(bytes(args[0]),{maxOutputLength:max}));
  default:throw Error("UNSUPPORTED_TOOL");
 }
}
