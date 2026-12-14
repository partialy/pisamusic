import {app} from "electron";
import {join} from "node:path";
import preload from "../../../shared/custom-source/protocol/lx-preload.js?raw";
import {createCustomSourceService} from "./service.ts";
let workerPath:string|undefined;
let service:ReturnType<typeof createCustomSourceService>|undefined;
export function configureCustomSourceService(path:string){workerPath=path;}
export function getCustomSourceService(){
 if(!workerPath)return undefined;
 return service??=createCustomSourceService(join(app.getPath("userData"),"custom-sources"),preload,workerPath);
}
