import { isCurrentCommentAccount, type CommentAccountSession } from "./songCommentAccount";
import { buildNativeCommentWrite, executeNativeCommentWrite,
  type CommentWriteAction, type NativeCommentTarget, type NativeCommentResult } from "./native/commentWrites";

const inFlight = new Set<string>();

/** Main-only; the caller must derive the target and ownership from a same-account native read.
 * Do not accept a renderer-provided ownership boolean or expose this helper directly over IPC.
 */
export async function writePersonalComment(session: CommentAccountSession, action: CommentWriteAction,
  target: NativeCommentTarget, content?: string, verifiedOwnComment = false): Promise<NativeCommentResult> {
  if (action === "delete" && !verifiedOwnComment) return {status:"PERMISSION_DENIED"};
  if ((action === "like" || action === "unlike") && session.source !== "wy") return {status:"UNSUPPORTED"};
  if (!isCurrentCommentAccount(session)) return {status:"ACCOUNT_CHANGED"};
  const key = [session.source,session.revision,target.songId].join("|");
  if (inFlight.has(key)) return {status:"BUSY"};
  inFlight.add(key);
  try {
    let wire: ReturnType<typeof buildNativeCommentWrite>;
    try { wire=buildNativeCommentWrite(session.source,session.cookie,target,action,content); }
    catch { return {status:"VALIDATION_ERROR"}; }
    if (!isCurrentCommentAccount(session)) return {status:"ACCOUNT_CHANGED"};
    const result=await executeNativeCommentWrite(session.source,action,wire);
    return isCurrentCommentAccount(session) ? result : {status:"ACCOUNT_CHANGED"};
  } finally {inFlight.delete(key);}
}
