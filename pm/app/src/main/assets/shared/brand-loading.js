/* PM offline loading renderer; Lottie Web 5.13.0 (MIT). */
(function () {
  function mount(host) {
    host.style.width = "32px";
    host.style.height = "32px";
    host.setAttribute("aria-hidden", "true");
    var dark = document.documentElement.classList.contains("dark") ||
      (!document.documentElement.classList.contains("light") && window.matchMedia("(prefers-color-scheme: dark)").matches);
    var reduced = window.matchMedia("(prefers-reduced-motion: reduce)");
    var player;
    function fallback() {
      host.innerHTML = '<svg viewBox="0 0 32 32" width="32" height="32" fill="none"><circle cx="14" cy="18" r="11" stroke="currentColor" stroke-width="2"/><circle cx="14" cy="18" r="4" fill="currentColor"/><path d="M27 3v10l-6 7" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>';
    }
    function update() {
      if (!player) return;
      if (reduced.matches) player.goToAndStop(36, true);
      else if (document.hidden) player.pause();
      else player.play();
    }
    try {
      if (!window.lottie || !window.PmBrandLoadingData) { fallback(); return; }
      player = window.lottie.loadAnimation({
        container: host, renderer: "svg", loop: true, autoplay: false,
        animationData: JSON.parse(JSON.stringify(window.PmBrandLoadingData[dark ? "dark" : "light"]))
      });
      player.addEventListener("DOMLoaded", update);
      player.addEventListener("data_failed", fallback);
      document.addEventListener("visibilitychange", update);
      if (reduced.addEventListener) reduced.addEventListener("change", update);
      else if (reduced.addListener) reduced.addListener(update);
      host.pmDisposeLoading = function () {
        document.removeEventListener("visibilitychange", update);
        if (reduced.removeEventListener) reduced.removeEventListener("change", update);
        else if (reduced.removeListener) reduced.removeListener(update);
        player.destroy();
        host.pmDisposeLoading = null;
      };
    } catch (error) { fallback(); }
  }
  window.PmBrandLoading = { mount: mount };
}());
