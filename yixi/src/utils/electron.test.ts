import { afterEach, describe, expect, it, vi } from "vitest";
import { isProxy, isRef, reactive, ref } from "vue";
import electronAPI, { cloneForIpc, getElectronAPI, isElectron } from "./electron";

describe("cloneForIpc & electronAPI", () => {
  const originalWindow = (globalThis as { window?: unknown }).window;

  afterEach(() => {
    if (originalWindow === undefined) {
      delete (globalThis as { window?: unknown }).window;
    } else {
      (globalThis as { window?: unknown }).window = originalWindow;
    }
  });

  it("strips nested Vue reactive Proxies and RefImpls so structuredClone succeeds", () => {
    const nested = reactive({
      title: "song",
      count: ref(3),
      artists: ref([{ id: "1", name: "Artist", meta: reactive({ tag: ref("pop") }) }]),
      fnInside: () => "should-be-dropped",
      symInside: Symbol("drop"),
    });

    const plain = cloneForIpc(nested);

    expect(isProxy(plain)).toBe(false);
    expect(isRef(plain.count)).toBe(false);
    expect(isProxy(plain.artists)).toBe(false);
    expect(isProxy(plain.artists[0])).toBe(false);
    expect(isProxy(plain.artists[0].meta)).toBe(false);
    expect(plain).toEqual({
      title: "song",
      count: 3,
      artists: [{ id: "1", name: "Artist", meta: { tag: "pop" } }],
    });
    expect("fnInside" in plain).toBe(false);
    expect("symInside" in plain).toBe(false);
    expect(() => structuredClone(plain)).not.toThrow();
  });

  it("preserves ArrayBuffer and TypedArray references without copying", () => {
    const buf = new ArrayBuffer(8);
    const bytes = new Uint8Array(buf);
    bytes[0] = 42;
    const pcm = new Float32Array([0.25, -0.5]);

    const payload = reactive({
      data: buf,
      pcm,
      policy: { maxBytes: 1024 },
    });

    const cloned = cloneForIpc(payload);
    expect(cloned.data).toBe(buf);
    expect(cloned.pcm).toBe(pcm);
    expect(new Uint8Array(cloned.data)[0]).toBe(42);
    expect(isProxy(cloned.policy)).toBe(false);
    expect(() => structuredClone(cloned)).not.toThrow();
  });

  it("preserves Date, RegExp, Map, Set, Error and handles circular references", () => {
    const date = new Date("2026-12-22T00:00:00.000Z");
    const regex = /pisa/gi;
    const err = new Error("boom");
    const map = new Map<string, unknown>([["k", reactive({ v: 1 })]]);
    const set = new Set<unknown>([reactive({ s: 2 })]);

    const circular: Record<string, unknown> = { date, regex, err, map, set };
    circular.self = circular;

    const cloned = cloneForIpc(reactive(circular)) as Record<string, unknown>;
    expect(cloned.date).toBeInstanceOf(Date);
    expect((cloned.date as Date).getTime()).toBe(date.getTime());
    expect(cloned.date).not.toBe(date);
    expect(cloned.regex).toBeInstanceOf(RegExp);
    expect((cloned.regex as RegExp).source).toBe("pisa");
    expect((cloned.regex as RegExp).flags).toBe("gi");
    expect(cloned.err).toBe(err);
    expect(cloned.self).toBe(cloned);

    const clonedMap = cloned.map as Map<string, { v: number }>;
    expect(clonedMap).toBeInstanceOf(Map);
    expect(isProxy(clonedMap.get("k"))).toBe(false);
    expect(clonedMap.get("k")).toEqual({ v: 1 });

    const clonedSet = cloned.set as Set<{ s: number }>;
    expect(clonedSet).toBeInstanceOf(Set);
    const setItem = Array.from(clonedSet)[0];
    expect(isProxy(setItem)).toBe(false);
    expect(setItem).toEqual({ s: 2 });
  });

  it("lazily resolves window.electronAPI, sanitizes arguments, and keeps top-level callbacks", () => {
    const addPlayHistory = vi.fn((song: unknown) => {
      structuredClone(song);
      return Promise.resolve();
    });
    const conceptVipAutoSettingsSave = vi.fn((cfg: unknown) => {
      structuredClone(cfg);
      return Promise.resolve(cfg);
    });
    const resolveLocalTracks = vi.fn((tracks: unknown) => {
      structuredClone(tracks);
      return Promise.resolve(tracks);
    });
    const uploadImAttachment = vi.fn((input: { data: ArrayBuffer; policy: unknown }) => {
      structuredClone(input);
      return Promise.resolve({ fileId: "f1", isOriginal: false });
    });
    const lanLinkSendHostPcm = vi.fn((pcm: Uint8Array) => {
      structuredClone(pcm);
    });
    const setSetting = vi.fn((_k: string, val: unknown) => {
      structuredClone(val);
      return Promise.resolve(true);
    });
    const onSyncChanged = vi.fn((cb: () => void) => cb);

    delete (globalThis as { window?: unknown }).window;
    expect(isElectron()).toBe(false);
    expect(electronAPI.patchDesktopLyricSetting).toBeUndefined();

    (globalThis as { window?: unknown }).window = {
      electronAPI: {
        addPlayHistory,
        conceptVipAutoSettingsSave,
        resolveLocalTracks,
        uploadImAttachment,
        lanLinkSendHostPcm,
        setSetting,
        onSyncChanged,
      },
    };

    expect(isElectron()).toBe(true);

    const api = getElectronAPI();
    const song = reactive({
      id: "1",
      source: "kg",
      artists: [{ id: "a1", name: "Singer" }],
    });
    void api.addPlayHistory(song as any);
    expect(addPlayHistory).toHaveBeenCalledTimes(1);
    expect(isProxy(addPlayHistory.mock.calls[0][0])).toBe(false);

    const draft = reactive({ accounts: ["u1"], autoEnabled: true });
    void api.conceptVipAutoSettingsSave({ ...draft, startMinute: 540, endMinute: 600 } as any);
    expect(conceptVipAutoSettingsSave).toHaveBeenCalledTimes(1);
    const savedArg = conceptVipAutoSettingsSave.mock.calls[0][0] as { accounts: string[] };
    expect(isProxy(savedArg.accounts)).toBe(false);

    void api.resolveLocalTracks([song] as any);
    expect(resolveLocalTracks).toHaveBeenCalledTimes(1);

    const imgBuf = new ArrayBuffer(4);
    void api.uploadImAttachment({
      uploadId: "u",
      conversationId: "c",
      kind: "image",
      fileName: "a.png",
      mimeType: "image/png",
      data: imgBuf,
      policy: reactive({ maxImageBytes: 1024 }),
    } as any);
    expect(uploadImAttachment).toHaveBeenCalledTimes(1);
    expect(uploadImAttachment.mock.calls[0][0].data).toBe(imgBuf);
    expect(isProxy(uploadImAttachment.mock.calls[0][0].policy)).toBe(false);

    const pcm = new Uint8Array([1, 2, 3, 4]);
    api.lanLinkSendHostPcm(pcm, 1, 100, 1);
    expect(lanLinkSendHostPcm).toHaveBeenCalledTimes(1);
    expect(lanLinkSendHostPcm.mock.calls[0][0]).toBe(pcm);

    void api.setSetting("theme", reactive({ mode: "dark", nested: ref({ a: 1 }) }), 1);
    expect(setSetting).toHaveBeenCalledTimes(1);

    const cb = () => "ok";
    const returned = api.onSyncChanged(cb as any);
    expect(onSyncChanged).toHaveBeenCalledWith(cb);
    expect(returned).toBe(cb);

    // 替换同名 mock 方法时，缓存应自动失效并使用新函数
    const replacement = vi.fn();
    ((globalThis as { window?: any }).window.electronAPI).setSetting = replacement;
    void api.setSetting("k", reactive({ v: 2 }));
    expect(replacement).toHaveBeenCalledTimes(1);
    expect(isProxy(replacement.mock.calls[0][1])).toBe(false);
  });

  it("reports ipcMethod, caller stack and uncloneable arg path when DataCloneError occurs", async () => {
    const reportError = vi.fn((_payload: unknown) => Promise.resolve(true));
    const saveQueueSnapshot = vi.fn(() => {
      const err = new Error("An object could not be cloned.");
      err.name = "DataCloneError";
      throw err;
    });
    const setSetting = vi.fn(() => Promise.reject(new Error("An object could not be cloned.")));

    (globalThis as { window?: unknown }).window = {
      location: { hash: "#/fm", pathname: "/" },
      electronAPI: {
        reportError,
        saveQueueSnapshot,
        setSetting,
      },
    };

    const api = getElectronAPI();
    const badPromise = Promise.resolve("x");
    expect(() => api.saveQueueSnapshot({ queue: [{ pending: badPromise }] } as any)).toThrow(
      "An object could not be cloned.",
    );

    expect(reportError).toHaveBeenCalledTimes(1);
    const firstPayload = reportError.mock.calls[0][0] as any;
    expect(firstPayload.event).toBe("renderer_ipc_clone_error");
    expect(firstPayload.ipcMethod).toBe("saveQueueSnapshot");
    expect(firstPayload.stack).toContain("electron.test.ts");
    expect(firstPayload.uncloneableArgs?.[0]?.path).toContain("pending");
    expect(firstPayload.uncloneableArgs?.[0]?.type).toBe("Promise");

    await expect(api.setSetting("k", { refFn: () => 1 } as any)).rejects.toThrow("An object could not be cloned.");
    expect(reportError).toHaveBeenCalledTimes(2);
    const secondPayload = reportError.mock.calls[1][0] as any;
    expect(secondPayload.ipcMethod).toBe("setSetting");
    expect(secondPayload.uncloneableArgs?.[0]?.type).toBe("Function");
  });
});
