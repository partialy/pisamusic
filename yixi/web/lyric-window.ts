import type {
  DesktopLyricBounds,
  DesktopLyricClockSync,
  DesktopLyricPayload,
  DesktopLyricSecondaryMode,
  DesktopLyricSettingV2,
  DesktopLyricSnapshot,
  DesktopLyricStyleId,
} from "../src/types/desktopLyric";
import { isDesktopLyricStyleId } from "../src/desktopLyric/desktopLyricDefaults";
import {
  getSecondaryCapabilities,
  resolveEffectiveSecondaryMode,
} from "./desktopLyric/secondaryLyric";
import {
  createDesktopLyricRenderer,
  type IDesktopLyricRenderer,
} from "./desktopLyric/styles";

const bridge = (window as unknown as { desktopLyricWindow?: import("../src/types/desktopLyric").DesktopLyricWindowBridge })
  .desktopLyricWindow;

function reportDesktopLyricError(
  error: unknown,
  extra: { filename?: string; lineno?: number; colno?: number; scope: string },
) {
  if (!bridge?.reportError) return;
  const errObj = error instanceof Error ? error : null;
  const rec = !errObj && error && typeof error === "object" ? (error as Record<string, unknown>) : null;
  bridge.reportError({
    process: "desktop-lyric",
    event: "desktop_lyric_error",
    level: "ERROR",
    name: errObj?.name || (typeof rec?.name === "string" ? rec.name : "Error"),
    message: errObj?.message || (typeof rec?.message === "string" ? rec.message : String(error ?? "Desktop lyric error")),
    stack: errObj?.stack || (typeof rec?.stack === "string" ? rec.stack : undefined),
    filename: extra.filename,
    lineno: extra.lineno,
    colno: extra.colno,
    context: { scope: extra.scope },
    time: new Date().toISOString(),
  });
}

window.addEventListener("error", (event: ErrorEvent) => {
  if (!event.error && !event.message) return;
  reportDesktopLyricError(event.error ?? new Error(event.message || "Script error"), {
    scope: "window",
    filename: event.filename || undefined,
    lineno: event.lineno || undefined,
    colno: event.colno || undefined,
  });
});

window.addEventListener("unhandledrejection", (event: PromiseRejectionEvent) => {
  reportDesktopLyricError(event.reason ?? new Error("Unhandled Promise rejection"), {
    scope: "unhandledrejection",
  });
});

const canvas = document.getElementById("lyric-canvas") as HTMLCanvasElement;
const domStage = document.getElementById("lyric-dom-stage") as HTMLElement | null;
const liveRegion = document.getElementById("lyric-live") as HTMLElement;
const surface = document.getElementById("interaction-surface") as HTMLElement;
const playBtn = document.getElementById("play-btn") as HTMLElement;
const pauseBtn = document.getElementById("pause-btn") as HTMLElement;
const lockBtn = document.getElementById("lock-btn") as HTMLElement;
const lockIcon = document.getElementById("lock-icon") as HTMLElement;
const unlockIcon = document.getElementById("unlock-icon") as HTMLElement;
const secondaryControls = document.getElementById("secondary-controls") as HTMLElement | null;
const secondaryPill = document.getElementById("secondary-pill") as HTMLElement | null;
const secondaryRomaBtn = document.getElementById("secondary-roma-btn") as HTMLButtonElement | null;
const secondaryTransBtn = document.getElementById("secondary-trans-btn") as HTMLButtonElement | null;
const secondarySingleBtn = document.getElementById("secondary-single-btn") as HTMLButtonElement | null;

const initialStyleParam = new URLSearchParams(window.location.search).get("style");
let activeStyleId: DesktopLyricStyleId = isDesktopLyricStyleId(initialStyleParam)
  ? initialStyleParam
  : "default";
let renderer: IDesktopLyricRenderer = createDesktopLyricRenderer(
  activeStyleId,
  canvas,
  liveRegion,
  domStage,
);
let latestLyric: DesktopLyricPayload | null = null;
let latestClock: DesktopLyricClockSync | null = null;
let latestSetting: DesktopLyricSettingV2 | null = null;
let activeCustomFontFamily = "";
let loadedFontVersion = -1;

function applyEffectiveSetting() {
  if (!latestSetting) return;
  renderer.setSetting(
    activeCustomFontFamily
      ? { ...latestSetting, fontFamily: activeCustomFontFamily }
      : latestSetting,
  );
}

async function refreshActiveLyricFont() {
  if (!bridge?.getActiveLyricFont) return;
  try {
    const payload = await bridge.getActiveLyricFont();
    if (payload.version === loadedFontVersion) return;
    loadedFontVersion = payload.version;
    if (!payload.fontId || !payload.regularBytes || payload.regularBytes.byteLength === 0) {
      activeCustomFontFamily = "";
      applyEffectiveSetting();
      return;
    }
    const family = `PmDesktopLyricFont_${payload.fontId.replace(/[^a-zA-Z0-9_-]/g, "_")}_${payload.version}`;
    const regBuf = payload.regularBytes.buffer.slice(
      payload.regularBytes.byteOffset,
      payload.regularBytes.byteOffset + payload.regularBytes.byteLength,
    ) as ArrayBuffer;
    const regFace = new FontFace(family, regBuf, { weight: "400" });
    await regFace.load();
    document.fonts.add(regFace);
    if (payload.boldBytes && payload.boldBytes.byteLength > 0) {
      const boldBuf = payload.boldBytes.buffer.slice(
        payload.boldBytes.byteOffset,
        payload.boldBytes.byteOffset + payload.boldBytes.byteLength,
      ) as ArrayBuffer;
      const boldFace = new FontFace(family, boldBuf, { weight: "700" });
      await boldFace.load();
      document.fonts.add(boldFace);
    }
    activeCustomFontFamily = family;
    applyEffectiveSetting();
  } catch {
    activeCustomFontFamily = "";
    applyEffectiveSetting();
  }
}

function ensureRendererForStyle(styleId: DesktopLyricStyleId) {
  if (styleId === activeStyleId) return;
  renderer.dispose();
  activeStyleId = styleId;
  if (domStage && styleId !== "default") {
    domStage.classList.add("is-hidden");
    domStage.textContent = "";
  }
  renderer = createDesktopLyricRenderer(activeStyleId, canvas, liveRegion, domStage);
  renderer.resize(window.innerWidth, window.innerHeight, window.devicePixelRatio || 1);
  applyEffectiveSetting();
  if (latestLyric) renderer.setLyric(latestLyric);
  if (latestClock) renderer.syncClock(latestClock);
}

let isLocked = false;
const unsubs: Array<() => void> = [];

function updatePlaying(isPlaying: boolean) {
  if (playBtn && pauseBtn) {
    playBtn.style.display = isPlaying ? "none" : "inline-flex";
    pauseBtn.style.display = isPlaying ? "inline-flex" : "none";
  }
}

function updateLocked(locked: boolean) {
  isLocked = locked;
  document.body.classList.toggle("locked", locked);
  if (lockIcon && unlockIcon) {
    lockIcon.style.display = locked ? "none" : "inline-block";
    unlockIcon.style.display = locked ? "inline-block" : "none";
  }
  if (lockBtn) {
    lockBtn.title = locked ? "解锁" : "锁定";
    lockBtn.setAttribute("aria-label", locked ? "解锁" : "锁定");
  }
  if (locked) {
    document.body.classList.remove("is-interactive");
  }
}

function updateLowPower(active: boolean) {
  document.body.classList.toggle("low-power", Boolean(active));
}

function getEffectiveSecondaryMode(): DesktopLyricSecondaryMode {
  const preferred: DesktopLyricSecondaryMode = latestSetting?.secondaryLyricMode ?? "translation";
  return resolveEffectiveSecondaryMode(latestLyric?.lines, preferred);
}

function updateSecondaryControls() {
  if (!secondaryControls || !secondaryPill || !secondaryRomaBtn || !secondaryTransBtn || !secondarySingleBtn) {
    return;
  }
  const { hasTranslation, hasRomanization } = getSecondaryCapabilities(latestLyric?.lines);
  if (!hasTranslation && !hasRomanization) {
    secondaryControls.style.display = "none";
    secondaryPill.style.display = "none";
    secondarySingleBtn.style.display = "none";
    return;
  }

  secondaryControls.style.display = "inline-flex";
  const effective = getEffectiveSecondaryMode();
  const isOff = effective === "off";

  if (hasTranslation && hasRomanization) {
    secondaryPill.style.display = "inline-flex";
    secondarySingleBtn.style.display = "none";
    secondaryPill.classList.toggle("is-off", isOff);

    const romaActive = effective === "romanization";
    const transActive = effective === "translation";
    secondaryRomaBtn.classList.toggle("is-active", romaActive);
    secondaryTransBtn.classList.toggle("is-active", transActive);
    secondaryRomaBtn.setAttribute("aria-pressed", String(romaActive));
    secondaryTransBtn.setAttribute("aria-pressed", String(transActive));
    secondaryRomaBtn.title = romaActive ? "关闭音译" : "切换为音译";
    secondaryTransBtn.title = transActive ? "关闭翻译" : "切换为翻译";
    return;
  }

  secondaryPill.style.display = "none";
  secondarySingleBtn.style.display = "inline-flex";
  const onlyMode: DesktopLyricSecondaryMode = hasTranslation ? "translation" : "romanization";
  const label = onlyMode === "translation" ? "译" : "音";
  const name = onlyMode === "translation" ? "翻译" : "音译";
  const active = effective === onlyMode;

  secondarySingleBtn.textContent = label;
  secondarySingleBtn.classList.toggle("is-active", active);
  secondarySingleBtn.classList.toggle("is-off", !active);
  secondarySingleBtn.setAttribute("aria-pressed", String(active));
  secondarySingleBtn.title = active ? `关闭${name}` : `开启${name}`;
  secondarySingleBtn.setAttribute("aria-label", active ? `关闭${name}` : `开启${name}`);
}

function applySecondaryMode(nextMode: DesktopLyricSecondaryMode) {
  if (latestSetting) {
    latestSetting = { ...latestSetting, secondaryLyricMode: nextMode };
    applyEffectiveSetting();
  }
  updateSecondaryControls();
  bridge?.setSecondaryMode(nextMode);
}

function applySnapshot(snapshot: DesktopLyricSnapshot) {
  if (!snapshot) return;
  latestSetting = snapshot.setting;
  latestLyric = snapshot.lyric;
  latestClock = snapshot.clock;
  updateLowPower(Boolean(snapshot.lowPowerActive));
  ensureRendererForStyle(snapshot.setting.style);
  applyEffectiveSetting();
  renderer.setLyric(snapshot.lyric);
  renderer.syncClock(snapshot.clock);
  updateLocked(snapshot.setting.locked);
  updatePlaying(snapshot.clock.isPlaying);
  updateSecondaryControls();
}

// Hover interaction
surface.addEventListener("pointerenter", () => {
  if (!isLocked) {
    document.body.classList.add("is-interactive");
  }
});

surface.addEventListener("pointerleave", () => {
  if (!isDragging && !isResizing) {
    document.body.classList.remove("is-interactive");
  }
});

// Control Buttons
document.getElementById("prev-btn")?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.control("prev");
});
document.getElementById("next-btn")?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.control("next");
});
playBtn?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.control("play");
});
pauseBtn?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.control("pause");
});
document.getElementById("close-btn")?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.control("close");
});
document.getElementById("restore-main-btn")?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.control("restore-main");
});
lockBtn?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.setLocked(!isLocked);
});

document.getElementById("size-up")?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.adjustFontSize(2);
});

document.getElementById("size-down")?.addEventListener("click", (e) => {
  e.stopPropagation();
  bridge?.adjustFontSize(-2);
});

secondaryRomaBtn?.addEventListener("click", (e) => {
  e.stopPropagation();
  const nextMode: DesktopLyricSecondaryMode =
    getEffectiveSecondaryMode() === "romanization" ? "off" : "romanization";
  applySecondaryMode(nextMode);
});

secondaryTransBtn?.addEventListener("click", (e) => {
  e.stopPropagation();
  const nextMode: DesktopLyricSecondaryMode =
    getEffectiveSecondaryMode() === "translation" ? "off" : "translation";
  applySecondaryMode(nextMode);
});

secondarySingleBtn?.addEventListener("click", (e) => {
  e.stopPropagation();
  const { hasTranslation, hasRomanization } = getSecondaryCapabilities(latestLyric?.lines);
  if (!hasTranslation && !hasRomanization) return;
  const onlyMode: DesktopLyricSecondaryMode = hasTranslation ? "translation" : "romanization";
  const nextMode: DesktopLyricSecondaryMode =
    getEffectiveSecondaryMode() === "off" ? onlyMode : "off";
  applySecondaryMode(nextMode);
});

// Pointer-based Drag & Resize
let isDragging = false;
let dragStartScreenX = 0;
let dragStartScreenY = 0;
let dragStartX = 0;
let dragStartY = 0;
let dragStartW = 0;
let dragStartH = 0;

let isResizing = false;
let resizeDir = "";
let resizeStartScreenX = 0;
let resizeStartScreenY = 0;
let resizeStartX = 0;
let resizeStartY = 0;
let resizeStartW = 0;
let resizeStartH = 0;

let pendingBounds: DesktopLyricBounds | null = null;
let boundsRafId: number | null = null;

function scheduleBounds(bounds: DesktopLyricBounds) {
  pendingBounds = bounds;
  if (boundsRafId === null) {
    boundsRafId = requestAnimationFrame(() => {
      boundsRafId = null;
      if (pendingBounds) {
        bridge?.requestBounds(pendingBounds);
        pendingBounds = null;
      }
    });
  }
}

// Drag on surface
surface.addEventListener("pointerdown", (event) => {
  if (isLocked || event.button !== 0) return;
  if ((event.target as HTMLElement).closest("#controller, .resize-zone")) return;

  isDragging = true;
  dragStartScreenX = event.screenX;
  dragStartScreenY = event.screenY;
  dragStartX = window.screenX;
  dragStartY = window.screenY;
  dragStartW = window.innerWidth;
  dragStartH = window.innerHeight;

  try {
    surface.setPointerCapture(event.pointerId);
  } catch {}
});

surface.addEventListener("pointermove", (event) => {
  if (!isDragging) return;
  const dx = event.screenX - dragStartScreenX;
  const dy = event.screenY - dragStartScreenY;
  scheduleBounds({
    x: dragStartX + dx,
    y: dragStartY + dy,
    width: dragStartW,
    height: dragStartH,
  });
});

const stopDrag = (event: PointerEvent) => {
  if (!isDragging) return;
  isDragging = false;
  try {
    surface.releasePointerCapture(event.pointerId);
  } catch {}
  if (!surface.matches(":hover")) {
    document.body.classList.remove("is-interactive");
  }
};
surface.addEventListener("pointerup", stopDrag);
surface.addEventListener("pointercancel", stopDrag);

// Resize zones
document.querySelectorAll<HTMLElement>(".resize-zone").forEach((zone) => {
  zone.addEventListener("pointerdown", (event) => {
    if (isLocked || event.button !== 0) return;
    isResizing = true;
    resizeDir = zone.dataset.direction || "";
    resizeStartScreenX = event.screenX;
    resizeStartScreenY = event.screenY;
    resizeStartX = window.screenX;
    resizeStartY = window.screenY;
    resizeStartW = window.innerWidth;
    resizeStartH = window.innerHeight;

    try {
      zone.setPointerCapture(event.pointerId);
    } catch {}
    event.stopPropagation();
  });

  zone.addEventListener("pointermove", (event) => {
    if (!isResizing) return;
    const dx = event.screenX - resizeStartScreenX;
    const dy = event.screenY - resizeStartScreenY;

    let newW = resizeStartW;
    let newH = resizeStartH;
    let newX = resizeStartX;
    let newY = resizeStartY;

    if (resizeDir.includes("r")) {
      newW = Math.max(500, Math.min(1600, resizeStartW + dx));
    }
    if (resizeDir.includes("l")) {
      const targetW = Math.max(500, Math.min(1600, resizeStartW - dx));
      newX = resizeStartX + (resizeStartW - targetW);
      newW = targetW;
    }
    if (resizeDir.includes("b")) {
      newH = Math.max(100, Math.min(200, resizeStartH + dy));
    }
    if (resizeDir.includes("t")) {
      const targetH = Math.max(100, Math.min(200, resizeStartH - dy));
      newY = resizeStartY + (resizeStartH - targetH);
      newH = targetH;
    }

    scheduleBounds({ x: newX, y: newY, width: newW, height: newH });
  });

  const stopResize = (event: PointerEvent) => {
    if (!isResizing) return;
    isResizing = false;
    try {
      zone.releasePointerCapture(event.pointerId);
    } catch {}
    if (!surface.matches(":hover")) {
      document.body.classList.remove("is-interactive");
    }
  };
  zone.addEventListener("pointerup", stopResize);
  zone.addEventListener("pointercancel", stopResize);
});

// Window resize handling
function handleResize() {
  renderer.resize(window.innerWidth, window.innerHeight, window.devicePixelRatio || 1);
}
window.addEventListener("resize", handleResize);
handleResize();

// Bridge subscription
if (bridge) {
  unsubs.push(bridge.onSnapshot((snapshot) => applySnapshot(snapshot)));
  unsubs.push(
    bridge.onSetting((setting) => {
      latestSetting = setting;
      ensureRendererForStyle(setting.style);
      applyEffectiveSetting();
      updateLocked(setting.locked);
      updateSecondaryControls();
    }),
  );
  unsubs.push(
    bridge.onLyric((lyric: DesktopLyricPayload) => {
      latestLyric = lyric;
      renderer.setLyric(lyric);
      updateSecondaryControls();
    }),
  );
  unsubs.push(
    bridge.onClock((clock: DesktopLyricClockSync) => {
      latestClock = clock;
      renderer.syncClock(clock);
      updatePlaying(clock.isPlaying);
    }),
  );
  unsubs.push(
    bridge.onLowPower((active) => {
      updateLowPower(active);
    }),
  );
  if (bridge.onLyricFontChanged) {
    unsubs.push(
      bridge.onLyricFontChanged(() => {
        void refreshActiveLyricFont();
      }),
    );
  }
  void refreshActiveLyricFont();
  bridge.ready();
}

window.addEventListener("beforeunload", () => {
  unsubs.forEach((unsub) => unsub());
  if (boundsRafId !== null) cancelAnimationFrame(boundsRafId);
  pendingBounds = null;
  window.removeEventListener("resize", handleResize);
  renderer.dispose();
});
