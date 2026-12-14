export type NativePersonalSource = "kg" | "kg-lite" | "wy" | "qq";
export type NativePersonalSession = {source: NativePersonalSource; userId:string; cookie:string; revision:string};
let resolve: (source: NativePersonalSource) => NativePersonalSession | null = () => null;
export function configureNativePersonalAccounts(resolver: typeof resolve) { resolve = resolver; }
export function nativePersonalAccount(source: NativePersonalSource) { return resolve(source); }
export function requireNativeAccountCurrent(session: NativePersonalSession) {
  const current = resolve(session.source);
  if (!current || current.userId !== session.userId || current.revision !== session.revision || current.cookie !== session.cookie) throw Error("Music source account changed");
}
export function nativePersonalRevision() {
  return JSON.stringify((["kg","kg-lite","wy","qq"] as const).flatMap(s => {
    const a=resolve(s); return a ? [[s,a.userId,a.revision]] : [];
  }));
}
