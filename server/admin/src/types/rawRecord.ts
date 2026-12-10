export type RawEntity = "user" | "android-device" | "desktop-device" | "verification-code";
export type RawField = {name:string;label:string;type:string;visibility:"visible"|"masked"|"hidden";value?:string|number|boolean|null;displayValue?:string;reason?:string;valueEncoding?:"decimal-string"};
export type RawRecord={entity:RawEntity;table:string;primaryKey:"id";id:string;dialect:"mysql"|"sqlite";queriedAt:number;fields:RawField[]};
export type RawTarget={entity:RawEntity;id:string};
