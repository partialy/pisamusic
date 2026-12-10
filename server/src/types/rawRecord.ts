export type RawEntity = "user" | "android-device" | "desktop-device" | "verification-code";
export type RawValue = string | number | boolean | null;
export type RawField = { name:string; label:string; type:string; visibility:"visible"|"masked"|"hidden"; value?:RawValue; displayValue?:string; reason?:string; valueEncoding?:"decimal-string" };
export type RawRecord = {entity:RawEntity;table:string;primaryKey:"id";id:string;dialect:"sqlite"|"mysql";queriedAt:number;fields:RawField[]};
