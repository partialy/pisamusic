import { getAppDb } from "../../db/appDb";
import { fireflyPublicConfig, fireflyVariables, lockFireflySettings, readFireflySettings, validateFireflySettings, writeFireflySettings } from "../../db/system/fireflyActivitySettingsStore";
import { CredentialAdminError } from "./adminService";

export async function getFireflyActivitySettings() {
  const db = getAppDb(), settings = await readFireflySettings(db);
  return { ...settings, variables: await fireflyVariables(db,settings), preview: await fireflyPublicConfig(db,settings) };
}
export async function saveFireflyActivitySettings(input: unknown) {
  let next;
  try { next = validateFireflySettings(input); }
  catch (e) { throw new CredentialAdminError(e instanceof Error ? e.message : "活动配置无效",400); }
  return getAppDb().transaction(async tx => {
    const old = await lockFireflySettings(tx);
    if (old.revision !== next.revision) throw new CredentialAdminError("配置已变更，请刷新后重试",409);
    const settings = { ...next, revision:old.revision+1 };
    await writeFireflySettings(tx,settings);
    return { ...settings, variables:await fireflyVariables(tx,settings), preview:await fireflyPublicConfig(tx,settings) };
  });
}
