const enums:Record<string,Record<string,string>>={
 vip_enabled:{"0":"未启用","1":"已启用"},locked:{"0":"未封禁","1":"已封禁"},
 account_status:{active:"正常",banned:"封禁"},channel:{email:"邮箱",phone:"手机号"},
 purpose:{register:"注册",login:"登录",reset_password:"重置密码",profile_email:"换绑邮箱",profile_phone:"绑定手机"},
 status:{sent:"已发送",verified:"已验证",expired:"已过期",failed:"发送失败"}
};
export function displayField(name:string,value:unknown):string|undefined{
 const map=Object.hasOwn(enums,name)?enums[name]:undefined; const key=String(value);
 return map&&Object.hasOwn(map,key)?map[key]:undefined;
}
