import { enterDispatch, assertControl } from "../nodes/controlState";
import { role } from "../nodes/config";
import { executeMusicLink, executeFreshMusicLink } from "./executor";
import { executeOriginMusicLink, mergeOriginTrace } from "./origin";
import { chooseNode, callWorker, markOffline, settings } from "../nodes/registry";
import {
  MusicLinkError,
  RemoteMusicLinkUncertainError,
  type MusicLinkRequest,
  type LinkPurpose,
  type OriginFetchResult,
  type OriginTraceEvent,
} from "./types";
import type { LinkOperationTrace, MusicLinkTrace } from "./trace";
import { isMaintenanceMode, trackBusinessRequest } from "../../operations/maintenance";
export { extractMediaUrl, warmPersistentMusicLinks, startMusicLinkCleanup } from "./executor";
export { MusicLinkError } from "./types";

type RemoteOriginPayload = {
  result?: OriginFetchResult;
  events?: OriginTraceEvent[];
  credentialIds?: string[];
  nodeId: string;
};

type RemoteFreshPayload<T> = {
  result: T;
  trace?: MusicLinkTrace["row"];
  nodeId: string;
};

async function dispatchOrigin(
  request: MusicLinkRequest,
  purpose: LinkPurpose,
  epoch: string,
  op: LinkOperationTrace,
  deadline?: number,
): Promise<OriginFetchResult> {
  const node = request.source === "cloud" ? "local" : chooseNode();
  if (!node) throw new MusicLinkError(503, "暂无可用取链节点");
  const started = Date.now();
  if (node === "local") {
    try {
      return await executeOriginMusicLink(request, { purpose });
    } finally {
      op.add("node_dispatch", {
        nodeId: process.env.SERVER_NODE_ID || "master",
        mode: "local",
        durationMs: Date.now() - started,
      });
    }
  }
  const release = trackBusinessRequest();
  try {
    const budget = Math.min(settings().requestTimeoutMs, deadline === undefined ? Infinity : deadline - Date.now());
    if (budget <= 0) throw new MusicLinkError(504, "取链已超时");
    let response;
    try {
      response = await callWorker(
        node,
        "/internal/music/link",
        { request, purpose, epoch, deadline: Date.now() + budget },
        budget,
      );
    } catch {
      markOffline(node.id);
      throw new RemoteMusicLinkUncertainError();
    }
    const payload = response.data?.data as RemoteOriginPayload | undefined;
    if (payload?.nodeId !== node.id) {
      markOffline(node.id);
      throw new RemoteMusicLinkUncertainError();
    }
    mergeOriginTrace(op, payload.events, payload.credentialIds);
    if (response.status !== 200 || !response.data.success || !payload.result) {
      throw new MusicLinkError(
        response.status >= 400 && response.status <= 599 ? response.status : 502,
        response.data.msg || "从机取链失败",
      );
    }
    // 诊断事件已在上面合并，清空避免 executor/kgLite 二次重复记录。
    return { ...payload.result, events: undefined, credentialIds: undefined, nodeId: node.id };
  } finally {
    op.add("node_dispatch", { nodeId: node.id, mode: "remote", durationMs: Date.now() - started });
    release();
  }
}

export async function resolveMusicLink(
  request: MusicLinkRequest,
  purpose: LinkPurpose = "play",
  trace?: MusicLinkTrace,
  contribution?: { durationMs?: number | null },
  deadline?: number,
) {
  if (isMaintenanceMode()) throw new MusicLinkError(503, "服务维护中");
  const leave = enterDispatch();
  try {
    const gate = role() === "master" ? await assertControl() : undefined;
    const fetchOrigin = role() === "master"
      ? (originReq: MusicLinkRequest, op: LinkOperationTrace) => dispatchOrigin(originReq, purpose, gate!.epoch, op, deadline)
      : undefined;
    return await executeMusicLink(request, purpose, trace, contribution, { epoch: gate?.epoch, fetchOrigin });
  } finally {
    leave();
  }
}

export async function resolveFreshMusicLink(request: MusicLinkRequest, credentialId?: string) {
  if (isMaintenanceMode()) throw new MusicLinkError(503, "服务维护中");
  const leave = enterDispatch();
  try {
    const gate = role() === "master" ? await assertControl() : undefined;
    const node = request.source === "cloud" ? "local" : chooseNode();
    if (!node) throw new MusicLinkError(503, "暂无可用取链节点");
    if (node === "local") return await executeFreshMusicLink(request, credentialId);
    const release = trackBusinessRequest();
    try {
      const budget = settings().requestTimeoutMs;
      let response;
      try {
        response = await callWorker(
          node,
          "/internal/music/link/fresh",
          { request, purpose: "play", credentialId, epoch: gate?.epoch, deadline: Date.now() + budget },
          budget,
        );
      } catch {
        markOffline(node.id);
        throw new RemoteMusicLinkUncertainError();
      }
      const payload = response.data?.data as RemoteFreshPayload<Awaited<ReturnType<typeof executeFreshMusicLink>>> | undefined;
      if (payload?.nodeId !== node.id) {
        markOffline(node.id);
        throw new RemoteMusicLinkUncertainError();
      }
      if (response.status !== 200 || !response.data.success) {
        throw new MusicLinkError(
          response.status >= 400 && response.status <= 599 ? response.status : 502,
          response.data.msg || "从机取链失败",
        );
      }
      return payload.result;
    } finally {
      release();
    }
  } finally {
    leave();
  }
}
