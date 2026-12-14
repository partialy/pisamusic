import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
const here=dirname(fileURLToPath(import.meta.url));
const repo=resolve(here,'../..');
const schema=JSON.parse(readFileSync(resolve(here,'schema.json'),'utf8'));
// Human-facing labels must never fall back to wire keys or untranslated enum values.
const hasChinese=value=>typeof value==='string'&&/[\u3400-\u9fff]/u.test(value);
for(const [cat,label] of Object.entries(schema.categories??{})){
 if(!hasChinese(label))throw Error('Missing Chinese category label: '+cat);
}
for(const [operation,action] of Object.entries(schema.actions)){
 if(!hasChinese(action.label))throw Error('Missing Chinese action label: '+operation);
 if(!action.category||!schema.categories?.[action.category])throw Error('Invalid category on action: '+operation);
 for(const [key,param] of Object.entries(action.params)){
  if(!hasChinese(param.label)||!hasChinese(param.placeholder))throw Error('Missing Chinese field metadata: '+operation+'.'+key);
  for(const [value,label] of Object.entries(param.options??{}))if(!hasChinese(label))throw Error('Missing Chinese option label: '+operation+'.'+key+'.'+value);
 }
 for(const [paramKey,groups] of Object.entries(action.optionGroups??{})){
  const opts=action.params?.[paramKey]?.options??{};
  for(const [groupName,values] of Object.entries(groups)){
   if(!hasChinese(groupName))throw Error('Missing Chinese group label: '+operation+'.'+paramKey+'.'+groupName);
   for(const v of values)if(!Object.prototype.hasOwnProperty.call(opts,v))throw Error('Unknown option in optionGroups: '+operation+'.'+paramKey+'.'+v);
  }
 }
 for(const constraint of action.paramConstraints??[]){
  const targetOpts=action.params?.[constraint.param]?.options??{};
  const parentOpts=action.params?.[constraint.dependsOn]?.options??{};
  for(const [parentVal,allowed] of Object.entries(constraint.allowedValues??{})){
   if(!Object.prototype.hasOwnProperty.call(parentOpts,parentVal))throw Error('Unknown dependsOn value in paramConstraints: '+operation+'.'+constraint.dependsOn+'.'+parentVal);
   for(const v of allowed)if(!Object.prototype.hasOwnProperty.call(targetOpts,v))throw Error('Unknown allowed value in paramConstraints: '+operation+'.'+constraint.param+'.'+v);
  }
 }
}
const template=readFileSync(resolve(here,'protocol.ts.template'),'utf8');
const ts=template.replace('__SCHEMA__',JSON.stringify(schema,null,2));
const kotlin='// Generated from shared/pm-action/schema.json; do not edit.\npackage cn.partialy.pm.action\n\ninternal object PmActionSchema {\n    const val VERSION = '+schema.schemaVersion+'\n    const val MAX_BYTES = '+schema.maxBytes+'\n    val JSON = """'+JSON.stringify(schema)+'"""\n}\n';
const outputs=[
 ['server/src/shared/pmAction/protocol.ts',ts],
 ['server/admin/src/shared/pmAction/protocol.ts',ts],
 ['server/app-h5/src/shared/pmAction/protocol.ts',ts],
 ['yixi/src/action/protocol.ts',ts],
 ['pm/app/src/main/java/cn/partialy/pm/action/PmActionSchema.kt',kotlin]
];
const origins = readFileSync(resolve(here,'trusted-origins.ts.template'),'utf8');
for(const relative of ['server/src/shared/pmAction/trustedOrigins.ts','server/admin/src/shared/pmAction/trustedOrigins.ts','server/app-h5/src/shared/pmAction/trustedOrigins.ts','yixi/src/action/trustedOrigins.ts'])outputs.push([relative,origins]);
const check=process.argv.includes('--check');
for(const [relative,content] of outputs){
 const target=resolve(repo,relative);
 if(check){if(!existsSync(target)||readFileSync(target,'utf8').replace(/\r\n/g,'\n')!==content.replace(/\r\n/g,'\n')){console.error('Stale:',relative);process.exitCode=1;}}
 else {mkdirSync(dirname(target),{recursive:true});writeFileSync(target,content,'utf8');console.log('Generated:',relative);}
}
