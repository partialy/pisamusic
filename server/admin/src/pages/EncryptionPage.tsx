import { useCallback } from "react";
import { fetchEncryptionConfig, saveEncryptionConfig } from "../api/client";
import SystemSettingsPage from "../components/system/SystemSettingsPage";
import EncryptionTab from "../components/tabs/EncryptionTab";
import { useSystemSettingsEditor } from "../hooks/useSystemSettingsEditor";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { DEFAULT_PLAINTEXT_PATHS, type AppConfigJson } from "../types/config";

async function loadPlaintextPaths() {
  return (await fetchEncryptionConfig()).plaintextPaths;
}

export default function EncryptionPage() {
  const { setAppConfig, setAppConfigServer } = useAdminConfigWorkspace();
  const persist = useCallback(async (paths: string[]) => {
    const { plaintextPaths } = await saveEncryptionConfig(paths);
    const merge = (previous: AppConfigJson): AppConfigJson => ({
      ...previous,
      encryption: { plaintextPaths },
    });
    setAppConfig(merge);
    setAppConfigServer(merge);
    return plaintextPaths;
  }, [setAppConfig, setAppConfigServer]);
  const editor = useSystemSettingsEditor("encryption", "加密白名单", loadPlaintextPaths, persist);

  return (
    <SystemSettingsPage title="加密白名单" description="维护允许明文请求和响应的接口路径。" editor={editor}>
      {(paths) => (
        <EncryptionTab paths={paths} onChange={editor.change}
          onResetToDefault={() => editor.change([...DEFAULT_PLAINTEXT_PATHS])} />
      )}
    </SystemSettingsPage>
  );
}
