import {
  cancelKgLiteLogin, cancelSourceLogin, checkKgLiteLogin, commitKgLiteLogin, commitSourceLogin,
  getKgLiteLoginSettings, getSourceLoginSettings, pollSourceLogin, saveKgLiteLoginSettings, saveSourceLoginSettings,
  sendSourceLoginSms, startKgLiteLogin, startSourceLogin, verifyKgLiteLogin, verifySourceLoginSms,
  type KgLiteLoginSnapshot, type KgLiteLoginStep, type LoginSource, type SmsAccountCandidate, type SourceLoginSettings,
} from "./musicCredentials";

export type CredentialLoginSource = LoginSource | "kg-lite";
export type CredentialLoginResponse = { cookie: string; steps: KgLiteLoginStep[] };
export type CredentialLoginSession = {
  sessionId: string;
  expiresAt: number;
  state: string;
  qrImage?: string;
  candidates?: SmsAccountCandidate[];
  accountHint?: string;
  response?: CredentialLoginResponse;
};

function normalizeKgLite({ state, canSave, steps, cookie, ...session }: KgLiteLoginSnapshot): CredentialLoginSession {
  return {
    ...session,
    state: state === "RESULT" ? (canSave ? "AUTHORIZED" : "FAILED") : state,
    response: { steps, cookie },
  };
}

export function credentialLoginApi(source: CredentialLoginSource) {
  if (source === "kg-lite") {
    return {
      getSettings: getKgLiteLoginSettings,
      saveSettings: (settings: SourceLoginSettings) => saveKgLiteLoginSettings(settings),
      createQr: () => startKgLiteLogin({ method: "qr" }).then(normalizeKgLite),
      sendSms: (phone: string) => startKgLiteLogin({ method: "sms", phone }).then(normalizeKgLite),
      poll: (id: string, signal: AbortSignal) => checkKgLiteLogin(id, signal).then(normalizeKgLite),
      verifySms: (id: string, code: string, selectedUserid?: string) => verifyKgLiteLogin(id, code, selectedUserid).then(normalizeKgLite),
      commit: commitKgLiteLogin,
      cancel: cancelKgLiteLogin,
    };
  }
  return {
    getSettings: () => getSourceLoginSettings(source),
    saveSettings: (settings: SourceLoginSettings) => saveSourceLoginSettings(source, settings),
    createQr: () => startSourceLogin(source, "qr"),
    sendSms: async (phone: string) => {
      const { sessionId } = await startSourceLogin(source, "sms");
      try {
        return await sendSourceLoginSms(sessionId, phone);
      } catch (error) {
        void cancelSourceLogin(sessionId).catch(() => {});
        throw error;
      }
    },
    poll: pollSourceLogin,
    verifySms: verifySourceLoginSms,
    commit: commitSourceLogin,
    cancel: cancelSourceLogin,
  };
}
