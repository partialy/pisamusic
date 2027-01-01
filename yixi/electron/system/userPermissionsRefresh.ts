export type PermissionRequestIdentity = {
  revision: number;
  attempt: number;
  token: string | null;
};

export function isSamePermissionIdentity(a: PermissionRequestIdentity, b: PermissionRequestIdentity): boolean {
  return a.revision === b.revision && a.attempt === b.attempt && a.token === b.token;
}

export function createUserPermissionsRefresh<T>({
  readIdentity,
  isOnline,
  request,
  publish,
  onError,
}: {
  readIdentity: () => PermissionRequestIdentity;
  isOnline: () => boolean;
  request: (token: string | null) => Promise<T>;
  publish: (result: T, authenticated: boolean) => void;
  onError: (error: unknown) => void;
}) {
  let inFlight: { identity: PermissionRequestIdentity; result: Promise<T | null> } | undefined;
  return (identity = readIdentity()): Promise<T | null> => {
    const isCurrent = () => isOnline() && isSamePermissionIdentity(identity, readIdentity());
    if (!isCurrent()) return Promise.resolve(null);
    if (inFlight && isSamePermissionIdentity(identity, inFlight.identity)) return inFlight.result;

    const result = Promise.resolve()
      .then(() => isCurrent() ? request(identity.token) : null)
      .then((data) => {
        if (data === null || !isCurrent()) return null;
        publish(data, identity.token !== null);
        return data;
      })
      .catch((error: unknown) => {
        if (isCurrent()) onError(error);
        return null;
      })
      .finally(() => {
        if (inFlight?.result === result) inFlight = undefined;
      });
    inFlight = { identity, result };
    return result;
  };
}
