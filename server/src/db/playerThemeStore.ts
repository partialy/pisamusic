import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import type { ValidatedThemePackage } from "../services/playerThemes/themePackageValidation";

export type CategoryRow={id:string;label:string;sort_order:number;enabled:number;created_at:number;updated_at:number};
export type ThemeRow={id:string;category_id:string;sort_order:number;published_version:number;enabled:number;created_at:number;updated_at:number};
export type VersionRow={theme_id:string;version:number;manifest_json:string;package_file_id:string;thumbnail_file_id:string;sha256:string;size_bytes:number;min_engine_version:number;min_app_version_code:number;created_at:number};
const lock=(db:DbTransaction)=>db.dialect==="mysql"?" FOR UPDATE":"";
export const themeRow=(id:string,db:DbTransaction=getAppDb(),forUpdate=false)=>db.queryOne<ThemeRow>("SELECT * FROM player_themes WHERE id=?"+(forUpdate?lock(db):""),[id]);
export const categoryRow=(id:string,db:DbTransaction=getAppDb(),forUpdate=false)=>db.queryOne<CategoryRow>("SELECT * FROM player_theme_categories WHERE id=?"+(forUpdate?lock(db):""),[id]);
export const versionRow=(id:string,version:number,db:DbTransaction=getAppDb())=>db.queryOne<VersionRow>("SELECT * FROM player_theme_versions WHERE theme_id=? AND version=?",[id,version]);
export const latestVersion=(id:string,db:DbTransaction=getAppDb())=>db.queryOne<VersionRow>("SELECT * FROM player_theme_versions WHERE theme_id=? ORDER BY version DESC LIMIT 1",[id]);
export const categoryList=(enabledOnly=false,db:DbTransaction=getAppDb())=>db.query<CategoryRow>("SELECT * FROM player_theme_categories"+(enabledOnly?" WHERE enabled=1":"")+" ORDER BY sort_order,id");
export async function saveCategory(tx:DbTransaction,input:{id:string;label:string;sortOrder:number;enabled:boolean}){
  const previous=await categoryRow(input.id,tx,true), now=Date.now();
  if(previous) await tx.execute("UPDATE player_theme_categories SET label=?,sort_order=?,enabled=?,updated_at=? WHERE id=?",[input.label,input.sortOrder,input.enabled?1:0,now,input.id]);
  else await tx.execute("INSERT INTO player_theme_categories(id,label,sort_order,enabled,created_at,updated_at) VALUES(?,?,?,?,?,?)",[input.id,input.label,input.sortOrder,input.enabled?1:0,now,now]);
  return categoryRow(input.id,tx);
}
export async function deleteCategory(tx:DbTransaction,id:string){
  if(!await categoryRow(id,tx,true))return false;
  if(await tx.queryOne("SELECT id FROM player_themes WHERE category_id=? LIMIT 1",[id]))return false;
  return (await tx.execute("DELETE FROM player_theme_categories WHERE id=?",[id])).affectedRows===1;
}
export async function insertVersion(tx:DbTransaction,pkg:ValidatedThemePackage,categoryId:string,packageId:string,thumbnailId:string){
  const now=Date.now();
  if(!await themeRow(pkg.id,tx,true))await tx.execute("INSERT INTO player_themes(id,category_id,sort_order,published_version,enabled,created_at,updated_at) VALUES(?,?,0,0,0,?,?)",[pkg.id,categoryId,now,now]);
  await tx.execute("INSERT INTO player_theme_versions(theme_id,version,manifest_json,package_file_id,thumbnail_file_id,sha256,size_bytes,min_engine_version,min_app_version_code,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
    [pkg.id,pkg.version,JSON.stringify(pkg.manifest),packageId,thumbnailId,pkg.sha256,pkg.sizeBytes,pkg.minEngineVersion,pkg.minAppVersionCode,now]);
  return versionRow(pkg.id,pkg.version,tx);
}
export async function setPublished(tx:DbTransaction,id:string,version:number,enabled:boolean){
  await tx.execute("UPDATE player_themes SET published_version=?,enabled=?,updated_at=? WHERE id=?",[version,enabled?1:0,Date.now(),id]);
  return themeRow(id,tx);
}
export async function editTheme(tx:DbTransaction,id:string,categoryId:string,sortOrder:number){
  await tx.execute("UPDATE player_themes SET category_id=?,sort_order=?,updated_at=? WHERE id=?",[categoryId,sortOrder,Date.now(),id]);
  return themeRow(id,tx);
}
export async function adminThemes(raw:Record<string,unknown>){
  const db=getAppDb(),{offset,limit}=normalizePagination(raw.offset,raw.limit);
  const where:string[]=[],args:(string|number)[]=[];
  if(typeof raw.categoryId==="string"&&raw.categoryId){where.push("category_id=?");args.push(raw.categoryId);}
  if(raw.enabled==="true"||raw.enabled==="false"){where.push("enabled=?");args.push(raw.enabled==="true"?1:0);}
  if(typeof raw.keyword==="string"&&raw.keyword.trim()){where.push("LOWER(id) LIKE ? ESCAPE '!'");args.push("%"+raw.keyword.trim().toLowerCase().replace(/[!%_]/g,s=>"!"+s)+"%");}
  const filter=where.length?" WHERE "+where.join(" AND "):"";
  const count=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM player_themes"+filter,args);
  const rows=await db.query<ThemeRow>("SELECT * FROM player_themes"+filter+" ORDER BY sort_order,updated_at DESC,id LIMIT ? OFFSET ?",[...args,limit,offset]);
  const list=await Promise.all(rows.map(async row=>({...row,latest:await latestVersion(row.id,db),published:Number(row.published_version)>0?await versionRow(row.id,Number(row.published_version),db):null})));
  return buildPaginatedList(list,count?.total,offset,limit);
}
export async function adminVersions(id:string,raw:Record<string,unknown>){
  const db=getAppDb(),{offset,limit}=normalizePagination(raw.offset,raw.limit);
  const count=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM player_theme_versions WHERE theme_id=?",[id]);
  return buildPaginatedList(await db.query<VersionRow>("SELECT * FROM player_theme_versions WHERE theme_id=? ORDER BY version DESC LIMIT ? OFFSET ?",[id,limit,offset]),count?.total,offset,limit);
}
export type PublishedRow=VersionRow & {category_id:string;sort_order:number};
export function publishedThemes(engine:number,app:number,db:DbTransaction=getAppDb()){
  return db.query<PublishedRow>("SELECT v.*,t.category_id,t.sort_order FROM player_themes t JOIN player_theme_versions v ON v.theme_id=t.id AND v.version=t.published_version LEFT JOIN player_theme_categories c ON c.id=t.category_id WHERE t.enabled=1 AND (t.category_id='all' OR c.enabled=1) AND v.min_engine_version<=? AND v.min_app_version_code<=? ORDER BY t.sort_order,t.id",[engine,app]);
}
export function downloadableVersion(id:string,version:number,engine:number,app:number,db:DbTransaction=getAppDb()){
  return db.queryOne<VersionRow>("SELECT v.* FROM player_themes t JOIN player_theme_versions v ON v.theme_id=t.id AND v.version=t.published_version LEFT JOIN player_theme_categories c ON c.id=t.category_id WHERE t.id=? AND t.enabled=1 AND (t.category_id='all' OR c.enabled=1) AND v.version=? AND v.min_engine_version<=? AND v.min_app_version_code<=?",[id,version,engine,app]);
}
