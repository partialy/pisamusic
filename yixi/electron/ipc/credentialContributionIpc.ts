import { ipcMain } from "electron";
import { contributionClient as client } from "../credentialContribution/client";
import type { ContributionStart } from "../../src/types/credentialContribution";

let registered = false;
export function setupCredentialContributionIpc() {
  if (registered) return;
  registered = true;
  ipcMain.handle("contribution:capabilities", () => client.capabilities());
  ipcMain.handle("contribution:leaderboard", () => client.leaderboard());
  ipcMain.handle("contribution:discover-leaderboard", () => client.leaderboard(true));
  ipcMain.handle("contribution:start", (_event, input: ContributionStart) => client.start(input));
  ipcMain.handle("contribution:status", (_event, id: string, retry?:boolean) => client.status(id,retry===true));
  ipcMain.handle("contribution:sms-send", (_event, id: string, phone: string) => client.sendSms(id, phone));
  ipcMain.handle("contribution:sms-verify", (_event, id: string, code: string, selectedUserid?:string) => client.verifySms(id, code, selectedUserid));
  ipcMain.handle("contribution:cancel", (_event, id: string) => client.cancel(id));
  ipcMain.handle("contribution:rewards", (_event, offset: number, source?: string) => client.rewards(offset, source));
}
