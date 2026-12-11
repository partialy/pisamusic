import { test } from "node:test";
import assert from "node:assert/strict";
import { defaults, parseSettings, privateIp, workerNode, origin } from "./config";
test("默认主机执行且无从机",()=>{const cfg=defaults();assert.equal(cfg.localEnabled,true);assert.deepEqual(cfg.workers,[]);});
test("组网地址校验",()=>{assert.equal(origin("100.64.0.2",53380),"http://100.64.0.2:53380");assert.equal(privateIp("10.0.0.1"),"10.0.0.1");for(const address of ["127.0.0.1","8.8.8.8","169.254.169.254","https://10.0.0.1","10.0.0.2/"])assert.throws(()=>privateIp(address));});
test("心跳与请求超时限制",()=>{assert.throws(()=>parseSettings({...defaults(),intervalMs:0}));assert.throws(()=>parseSettings({...defaults(),probeTimeoutMs:0}));assert.throws(()=>parseSettings({...defaults(),requestTimeoutMs:50000}));assert.equal(parseSettings({...defaults(),heartbeatEnabled:false}).heartbeatEnabled,false);});
test("从机模块与重复身份校验",()=>{const n=workerNode({id:"w1",name:"w1",ip:"10.0.0.2",port:53380,enabled:true,modules:["music-link"]});assert.throws(()=>parseSettings({...defaults(),workers:[n,n]}));assert.throws(()=>workerNode({...n,modules:["all"]}));assert.equal(parseSettings({...defaults(),localEnabled:false,workers:[n]}).localEnabled,false);});
