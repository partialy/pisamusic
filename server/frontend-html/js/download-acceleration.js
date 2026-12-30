(function () {
  const platforms = [
    { key: "android", label: "Android" },
    { key: "desktop", label: "Windows" },
    { key: "ios", label: "iOS" },
    { key: "mac", label: "Mac" },
  ];

  function refreshAppleLinks(releases) {
    for (const link of document.querySelectorAll("[data-apple-download]")) {
      const platform = link.dataset.appleDownload;
      const release = releases?.[platform];
      const label = platform === "ios" ? "iOS" : "Mac";
      const available = release?.available === true && Boolean(release.downloadUrl);
      link.classList.toggle("pill-cta-disabled", !available);
      if (available) {
        link.href = window.__pmBuildDownloadUrl(platform);
        link.removeAttribute("aria-disabled");
      } else {
        link.removeAttribute("href");
        link.setAttribute("aria-disabled", "true");
      }
      link.setAttribute("aria-label", available ? `下载 PisaMusic ${label} 版` : `${label} 版本即将开放`);
      const nextText = available ? `下载 ${label}` : `${label} 即将开放`;
      const textNode = link.querySelector("span");
      if (textNode) textNode.textContent = nextText;
      else link.textContent = nextText;
    }
  }

  async function fetchReleases(signal) {
    const response = await fetch(window.__pmApiUrl("/api/config/releases"), { cache: "no-store", signal });
    const payload = await response.json();
    if (!response.ok || !payload.success || !payload.data) throw new Error("获取发布信息失败");
    return payload.data;
  }

  window.__pmApplyAppleDownloads = refreshAppleLinks;
  window.__pmRefreshAppleDownloads = () => {
    fetchReleases().then(refreshAppleLinks).catch(() => { /* 请求失败时保留上次的状态。 */ });
  };

  const dialog = document.createElement("dialog");
  dialog.className = "download-acceleration-dialog";
  dialog.id = "downloadAccelerationDialog";
  dialog.setAttribute("aria-labelledby", "downloadAccelerationTitle");
  dialog.innerHTML = `
    <div class="download-acceleration-panel">
      <header class="download-acceleration-header">
        <h2 id="downloadAccelerationTitle">加速下载</h2>
        <form method="dialog">
          <button class="download-acceleration-close" type="submit" aria-label="关闭加速下载" autofocus>×</button>
        </form>
      </header>
      <p class="download-acceleration-desc">选择对应平台使用备用加速线路下载；未开放或未配置加速线路的版本暂不可用。</p>
      <div class="download-acceleration-options">
        ${platforms.map(({ key, label }) => `
          <button class="download-acceleration-option" type="button" data-acceleration-platform="${key}" disabled>
            <span>${label}</span><small></small>
          </button>
        `).join("")}
      </div>
      <p class="download-acceleration-status" role="status" hidden></p>
    </div>
  `;
  document.body.append(dialog);

  const status = dialog.querySelector("[role='status']");
  const options = platforms.map((platform) => ({
    ...platform,
    button: dialog.querySelector(`[data-acceleration-platform="${platform.key}"]`),
  }));
  let request = null;

  function renderOptions(releases, pending = false) {
    for (const { key, button } of options) {
      const release = releases?.[key];
      const available = release?.available === true && Boolean(release.downloadUrl);
      const accelerated = available && release.backupDownloadAvailable === true;
      button.disabled = !accelerated;
      const statusText = button.querySelector("small");
      if (pending) statusText.textContent = "查询线路中…";
      else if (!releases) statusText.textContent = "暂不可用";
      else if (!available) statusText.textContent = "即将开放";
      else if (accelerated) statusText.textContent = release.latestVersion ? `${release.latestVersion} · 加速下载` : "加速下载";
      else statusText.textContent = "暂无加速线路";
    }
  }

  async function open() {
    if (dialog.open) return;
    request?.abort();
    const controller = new AbortController();
    request = controller;
    renderOptions(null, true);
    status.hidden = true;
    dialog.showModal();
    try {
      const releases = await fetchReleases(controller.signal);
      if (controller.signal.aborted || !dialog.open) return;
      refreshAppleLinks(releases);
      renderOptions(releases);
    } catch {
      if (controller.signal.aborted || !dialog.open) return;
      renderOptions(null);
      status.textContent = "暂时无法获取加速线路，请稍后再试。";
      status.hidden = false;
    }
  }

  for (const { key, button } of options) {
    button.addEventListener("click", () => {
      if (button.disabled) return;
      const href = window.__pmBuildDownloadUrl(key, { backup: true });
      dialog.close();
      window.location.assign(href);
    });
  }

  dialog.addEventListener("click", (event) => {
    if (event.target === dialog) dialog.close();
  });
  dialog.addEventListener("close", () => {
    if (!dialog.open) request?.abort();
  });
  document.querySelectorAll("[data-open-download-acceleration]").forEach((button) => {
    button.addEventListener("click", open);
  });
})();
