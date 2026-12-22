import electronAPI, { isElectron } from "@/utils/electron";

const listeners = new Set<() => void>();
let revision = -1;
const api = isElectron() ? electronAPI : null;
if (api) api.onAccountIdentityChanged(next => {
  if (next <= revision) return;
  revision = next;
  listeners.forEach(listener => listener());
});
const ready = api ? api.getLibraryIdentity().then(identity => {
  if (identity.identityRevision > revision) revision = identity.identityRevision;
}) : Promise.resolve();
export async function captureLibraryRevision() { await ready; return revision; }
export function isCurrentLibraryRevision(value: number) { return revision === value; }
export function onLibraryIdentityChanged(listener: () => void) { listeners.add(listener); return () => { listeners.delete(listener); }; }
