/**
 * PisaMusic 官网首页核心业务交互脚本
 */
(function () {
  "use strict";

  // --- 1. 滚动渐入交互 ---
  function initScrollReveal() {
    const targets = Array.from(document.querySelectorAll(".rise-in, [data-reveal]"));
    if (targets.length === 0) return;

    const prefersReducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (prefersReducedMotion || !("IntersectionObserver" in window)) {
      targets.forEach((el) => el.classList.add("is-visible"));
      return;
    }

    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) {
            entry.target.classList.add("is-visible");
            observer.unobserve(entry.target);
          }
        });
      },
      {
        threshold: 0.1,
        rootMargin: "0px 0px -6% 0px",
      }
    );

    targets.forEach((el) => observer.observe(el));
  }

  // --- 3. 设备识别与下载上下文 ---
  function getDownloadContext() {
    const params = new URLSearchParams(window.location.search);
    const platform = params.get("downloadPlatform");
    const type = params.get("type") || "";
    const roomId = params.get("roomId") || "";
    const validInvite = type === "listen-together-join" && /^\d{4,8}$/.test(roomId);
    const recommendedType = platform === "android" ? "android" : platform === "windows" ? "desktop" : null;

    return {
      recommendedType,
      continueJoinHref: validInvite ? `/scan/?${new URLSearchParams({ type, roomId }).toString()}` : null,
      roomId: validInvite ? roomId : null,
    };
  }

  function applyDownloadContext() {
    const context = getDownloadContext();

    if (context.recommendedType) {
      const androidCard = document.querySelector('[data-download-card="android"]');
      const desktopCard = document.querySelector('[data-download-card="desktop"]');
      const targetCard = context.recommendedType === "android" ? androidCard : desktopCard;

      if (targetCard) {
        targetCard.classList.remove("border-slate-100", "shadow-[0_15px_45px_rgba(148,163,184,0.06)]");
        targetCard.classList.add("border-2", "border-sky-300", "shadow-[0_25px_65px_rgba(14,165,233,0.14)]");
        const badgeSlot = targetCard.querySelector('[data-recommended-slot]');
        if (badgeSlot) {
          badgeSlot.innerHTML = `<span class="w-fit rounded-full border border-sky-200 bg-sky-50 px-3.5 py-1.5 text-xs font-bold text-sky-700">当前设备推荐</span>`;
        }
      }
    }

    if (context.continueJoinHref && context.roomId) {
      const banner = document.getElementById("listenTogetherContinuation");
      if (banner) {
        banner.classList.remove("hidden");
        const roomSpan = banner.querySelector("[data-room-id]");
        const link = banner.querySelector("[data-continue-link]");
        if (roomSpan) roomSpan.innerText = context.roomId;
        if (link) link.href = context.continueJoinHref;
      }
    }
  }

  // --- 4. 版本更新拉取与下载按钮更新 ---
  function splitUpdateLines(text) {
    if (!text) return [];
    return text
      .split(/\r?\n|;/)
      .map((line) => line.trim())
      .filter(Boolean);
  }

  const apiUrl = (path) => (typeof window.__pmApiUrl === "function" ? window.__pmApiUrl(path) : path);

  function formatTrackedDownloadHref(platform, release) {
    if (!release || !release.available || !release.downloadUrl) return "#download";
    if (typeof window.__pmBuildDownloadUrl === "function") {
      return window.__pmBuildDownloadUrl(platform);
    }
    const target = new URL(`/api/config/download/${platform}`, location.origin);
    const params = new URLSearchParams(location.search);
    if (params.has("code")) {
      const code = params.get("code") || "";
      target.searchParams.set("code", /^[A-Za-z0-9]{6}$/.test(code) && params.getAll("code").length === 1 ? code : "invalid");
    }
    return target.pathname + target.search;
  }

  async function fetchReleaseConfig() {
    try {
      const res = await fetch(apiUrl("/api/config/releases"), {
        headers: { Accept: "application/json" },
        cache: "no-store",
      });
      const body = await res.json();
      if (!res.ok || !body.success || body.data == null) {
        throw new Error(body.msg || `HTTP ${res.status}`);
      }
      return body.data;
    } catch {
      const fallbackRes = await fetch(apiUrl("/api/config/check-update"), {
        headers: { Accept: "application/json" },
      });
      const fallbackBody = await fallbackRes.json();
      if (!fallbackRes.ok || !fallbackBody.success || fallbackBody.data == null) {
        throw new Error(fallbackBody.msg || `HTTP ${fallbackRes.status}`);
      }
      const androidData = fallbackBody.data;
      return {
        android: {
          ...androidData,
          platformLabel: "Android",
          fileSizeText: "",
          available: Boolean(androidData.downloadUrl),
        },
        desktop: {
          latestVersion: "即将开放",
          updateTime: "",
          forceUpdate: false,
          downloadUrl: "",
          officialUrl: "https://pisamusic.partialy.cn",
          updateContent: "Windows 版正在准备中。",
          platformLabel: "Windows",
          fileSizeText: "",
          available: false,
        },
        ios: {
          latestVersion: "",
          updateTime: "",
          forceUpdate: false,
          downloadUrl: "",
          officialUrl: "https://pisamusic.partialy.cn",
          updateContent: "",
          platformLabel: "iOS",
          fileSizeText: "",
          available: false,
        },
        mac: {
          latestVersion: "",
          updateTime: "",
          forceUpdate: false,
          downloadUrl: "",
          officialUrl: "https://pisamusic.partialy.cn",
          updateContent: "",
          platformLabel: "Mac",
          fileSizeText: "",
          available: false,
        },
      };
    }
  }

  const PLATFORM_ITEMS = [
    { key: "android", label: "Android", heroBtnId: "heroAndroidBtn", heroVersionId: "heroAndroidVersion" },
    { key: "desktop", label: "Windows", heroBtnId: "heroDesktopBtn", heroVersionId: "heroDesktopVersion" },
    { key: "ios", label: "iOS", heroBtnId: "heroIosBtn", heroVersionId: "heroIosVersion", heroSepId: "heroIosSep", optionalVersion: true },
    { key: "mac", label: "Mac", heroBtnId: "heroMacBtn", heroVersionId: "heroMacVersion", heroSepId: "heroMacSep", optionalVersion: true },
  ];

  const CARD_BTN_ENABLED_CLASS =
    "mt-7 inline-flex h-12 w-full items-center justify-center gap-2.5 rounded-full px-6 py-4 text-base font-bold transition duration-300 sm:h-14 bg-gradient-to-r from-sky-500 to-sky-450 text-white shadow-lg shadow-sky-500/10 hover:-translate-y-0.5 hover:from-sky-600 hover:to-sky-500 hover:shadow-sky-600/20";
  const CARD_BTN_DISABLED_CLASS =
    "mt-7 inline-flex h-12 w-full items-center justify-center gap-2.5 rounded-full px-6 py-4 text-base font-bold transition duration-300 sm:h-14 cursor-not-allowed bg-slate-200 text-slate-400 pointer-events-none";

  function renderLogLines(logEl, text) {
    const lines = splitUpdateLines(text);
    if (lines.length === 0) return;
    const ul = document.createElement("ul");
    ul.className = "space-y-3.5 text-sm leading-relaxed text-slate-600";
    for (const line of lines) {
      const li = document.createElement("li");
      li.className =
        "relative pl-5 before:absolute before:left-1.5 before:top-[10px] before:h-1.5 before:w-1.5 before:rounded-full before:bg-sky-400/80 font-medium";
      li.textContent = line;
      ul.append(li);
    }
    logEl.replaceChildren(ul);
  }

  function updateDownloadCards(releases) {
    for (const { key, label, heroBtnId, heroVersionId, heroSepId, optionalVersion } of PLATFORM_ITEMS) {
      const release = releases?.[key];
      const available = release?.available === true && Boolean(release.downloadUrl);

      const heroVersionEl = document.getElementById(heroVersionId);
      const heroSepEl = heroSepId ? document.getElementById(heroSepId) : null;
      if (heroVersionEl) {
        if (optionalVersion) {
          if (available && release.latestVersion) {
            heroVersionEl.textContent = `${label}：${release.latestVersion}`;
            heroVersionEl.classList.remove("hidden");
            heroSepEl?.classList.remove("hidden");
          } else {
            heroVersionEl.textContent = "";
            heroVersionEl.classList.add("hidden");
            heroSepEl?.classList.add("hidden");
          }
        } else if (release) {
          heroVersionEl.textContent = `${label}：${available ? release.latestVersion || "已开放" : "即将开放"}`;
        }
      }

      const heroBtn = document.getElementById(heroBtnId);
      if (heroBtn && release) {
        const span = heroBtn.querySelector("span");
        const nextText = available ? `下载 ${label}` : `${label} 即将开放`;
        if (span) span.textContent = nextText;
        else heroBtn.textContent = nextText;
        heroBtn.classList.toggle("pill-cta-disabled", !available);
        heroBtn.setAttribute("aria-label", available ? `下载 PisaMusic ${label} 版` : `${label} 版本即将开放`);
        if (available) {
          heroBtn.href = formatTrackedDownloadHref(key, release);
          heroBtn.removeAttribute("aria-disabled");
        } else {
          heroBtn.removeAttribute("href");
          heroBtn.setAttribute("aria-disabled", "true");
        }
      }

      const card = document.querySelector(`[data-download-card="${key}"]`);
      if (!card || !release) continue;
      const iconEl = card.querySelector("[data-card-icon]");
      const verEl = card.querySelector("[data-card-version]");
      const timeEl = card.querySelector("[data-card-time]");
      const statusEl = card.querySelector("[data-card-status]");
      const logEl = card.querySelector("[data-card-logs]");
      const btnEl = card.querySelector("[data-card-btn]");

      if (iconEl) {
        iconEl.className = available
          ? "mb-4 flex h-12 w-12 items-center justify-center rounded-2xl bg-sky-50 text-sky-600 border border-sky-100/40"
          : "mb-4 flex h-12 w-12 items-center justify-center rounded-2xl bg-slate-100 text-slate-500 border border-slate-200/60";
      }
      if (verEl) verEl.textContent = available ? release.latestVersion || "已开放" : "即将开放";
      if (timeEl) timeEl.textContent = release.updateTime || (available ? "更新时间暂不可用" : "下载通道暂未开启");
      if (statusEl) {
        statusEl.textContent = available
          ? `可下载${release.fileSizeText ? ` · ${release.fileSizeText}` : ""}`
          : "即将开放";
        statusEl.className = `w-fit rounded-full px-3.5 py-1.5 text-xs font-bold border ${
          available
            ? "bg-emerald-50 text-emerald-600 border-emerald-100/60"
            : "bg-slate-100 text-slate-500 border-slate-200/50"
        }`;
      }
      if (logEl && release.updateContent) renderLogLines(logEl, release.updateContent);
      if (btnEl) {
        const btnSpan = btnEl.querySelector("span");
        const btnText = available ? `下载 ${label} 版` : `${label} 版即将开放`;
        if (btnSpan) btnSpan.textContent = btnText;
        else btnEl.textContent = btnText;
        btnEl.className = available ? CARD_BTN_ENABLED_CLASS : CARD_BTN_DISABLED_CLASS;
        if (available) {
          btnEl.href = formatTrackedDownloadHref(key, release);
          btnEl.removeAttribute("aria-disabled");
        } else {
          btnEl.removeAttribute("href");
          btnEl.setAttribute("aria-disabled", "true");
        }
      }
    }
  }

  async function loadReleaseInfo() {
    try {
      const releases = await fetchReleaseConfig();
      updateDownloadCards(releases);
      window.__pmApplyAppleDownloads?.(releases);
    } catch {
      const errorTip = document.getElementById("downloadErrorTip");
      if (errorTip) errorTip.classList.remove("hidden");
    }
  }

  // --- 5. 用户协议与隐私政策拟真弹窗 ---
  let activeLegalWin = null;

  async function openLegalDialog(kind, fallbackTitle) {
    if (activeLegalWin) {
      activeLegalWin.close();
      activeLegalWin = null;
    }

    const host = document.createElement("div");
    host.className = "legal-window-root";
    host.innerHTML = `
      <div class="legal-window-body">
        <div class="legal-window-state" id="legalLoading">
          <svg class="animate-spin h-5 w-5 text-sky-500" xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24">
            <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
            <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"></path>
          </svg>
          <span>正在加载…</span>
        </div>
        <div class="legal-window-state px-6 text-center hidden" id="legalError">
          <p class="m-0 text-sm font-medium text-rose-600" id="legalErrorText">内容加载失败，请稍后重试</p>
          <button type="button" class="legal-retry-button mt-3" id="legalRetryBtn">重新加载</button>
        </div>
        <div class="legal-scroll legal-content hidden" id="legalContent"></div>
      </div>
    `;

    const narrow = window.innerWidth <= 680;
    const margin = narrow ? 8 : 24;
    const width = narrow ? window.innerWidth - margin * 2 : Math.min(760, window.innerWidth - margin * 2);
    const height = narrow ? window.innerHeight - margin * 2 : Math.min(640, window.innerHeight - margin * 2);

    const win = new window.Win({
      title: fallbackTitle,
      theme: "win",
      content: host,
      width,
      height,
      x: Math.max(margin, (window.innerWidth - width) / 2),
      y: Math.max(margin, (window.innerHeight - height) / 2),
      minWidth: 360,
      minHeight: 280,
      onClose: () => {
        activeLegalWin = null;
      },
    });

    win.container.classList.add("legal-native-window");
    win.show();
    activeLegalWin = win;

    async function loadData() {
      const loadingEl = host.querySelector("#legalLoading");
      const errorEl = host.querySelector("#legalError");
      const errorTextEl = host.querySelector("#legalErrorText");
      const contentEl = host.querySelector("#legalContent");

      loadingEl.classList.remove("hidden");
      errorEl.classList.add("hidden");
      contentEl.classList.add("hidden");

      try {
        const res = await fetch(apiUrl(`/api/config/${kind}`), {
          headers: { Accept: "application/json" },
        });
        const body = await res.json();
        if (!res.ok || !body.success || !body.data) {
          throw new Error(body.msg || `HTTP ${res.status}`);
        }

        const data = body.data;
        const pageTitle = data.title || fallbackTitle;
        win.setTitle(pageTitle);

        loadingEl.classList.add("hidden");
        if (data.content && data.content.trim()) {
          contentEl.textContent = data.content;
          contentEl.classList.remove("hidden");
        } else {
          contentEl.innerHTML = '<div class="legal-window-state">暂无内容</div>';
          contentEl.classList.remove("hidden");
        }
      } catch (err) {
        loadingEl.classList.add("hidden");
        errorEl.classList.remove("hidden");
        if (errorTextEl) {
          errorTextEl.innerText = err instanceof Error ? err.message : "内容加载失败，请稍后重试";
        }
      }
    }

    const retryBtn = host.querySelector("#legalRetryBtn");
    if (retryBtn) {
      retryBtn.addEventListener("click", loadData);
    }

    loadData();
  }

  function initLegalDialogs() {
    document.querySelectorAll("[data-open-legal]").forEach((btn) => {
      btn.addEventListener("click", (e) => {
        e.preventDefault();
        const kind = btn.getAttribute("data-open-legal");
        const title = btn.getAttribute("data-legal-title") || "法律协议";
        openLegalDialog(kind, title);
      });
    });

    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && activeLegalWin) {
        activeLegalWin.close();
        activeLegalWin = null;
      }
    });
  }

  // --- 初始化启动 ---
  document.addEventListener("DOMContentLoaded", () => {
    initScrollReveal();
    applyDownloadContext();
    loadReleaseInfo();
    initLegalDialogs();
  });
})();
