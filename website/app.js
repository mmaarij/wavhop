(() => {
  const TRACKS = [
    {
      source: "YouTube Music",
      title: "Your Cat",
      artist: "Slaughter Beach, Dog",
      album: "Motorcycle.jpg",
      duration: 199,
      badge: "YM",
      artUrl: "https://f4.bcbits.com/img/a3164542222_1x1_700.avif",
      gradient: "linear-gradient(135deg, #ca8a04, #713f12)"
    },
    {
      source: "Spotify",
      title: "Midnight City",
      artist: "M83",
      album: "Hurry Up, We're Dreaming",
      duration: 243,
      badge: "SP",
      artUrl: "https://upload.wikimedia.org/wikipedia/en/4/46/M83-Hurry-Up-Were-Dreaming.jpg",
      gradient: "linear-gradient(135deg, #15803d, #14532d)"
    },
    {
      source: "VLC Media Player",
      title: "Lo-Fi Study Session (FLAC)",
      artist: "Local Library",
      album: "Desktop Audio",
      duration: 215,
      badge: "VL",
      artUrl: "https://static.wikia.nocookie.net/lofigirl/images/a/a6/Lofi_cat_1.png/revision/latest?cb=20250501034403",
      gradient: "linear-gradient(135deg, #c2410c, #7c2d12)"
    }
  ];

  let trackIndex = 0;
  let isPlaying = true;
  let position = 72;
  let volume = 65;

  const pcArt = document.getElementById("pc-art");
  const pcSource = document.getElementById("pc-source");
  const pcTitle = document.getElementById("pc-title");
  const pcArtist = document.getElementById("pc-artist");
  const pcStatus = document.getElementById("pc-status");
  const pcVol = document.getElementById("pc-vol");

  const andArt = document.getElementById("and-art");
  const andSource = document.getElementById("and-source");
  const andTitle = document.getElementById("and-title");
  const andArtist = document.getElementById("and-artist");

  const seekSlider = document.getElementById("demo-seek");
  const elapsedEl = document.getElementById("demo-elapsed");
  const durationEl = document.getElementById("demo-duration");
  const playBtn = document.getElementById("demo-play");
  const playIcon = document.getElementById("demo-play-icon");
  const prevBtn = document.getElementById("demo-prev");
  const nextBtn = document.getElementById("demo-next");
  const volSlider = document.getElementById("demo-vol");
  const volLabel = document.getElementById("demo-vol-label");
  const relayPacket = document.getElementById("relay-packet");

  function formatTime(sec) {
    const s = Math.max(0, Math.floor(sec));
    const m = Math.floor(s / 60);
    const r = s % 60;
    return `${m}:${r.toString().padStart(2, "0")}`;
  }

  function randomCipherPreview() {
    const chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let out = "";
    for (let i = 0; i < 18; i++) {
      out += chars[Math.floor(Math.random() * chars.length)];
    }
    return `${out}...==`;
  }

  let flashTimer = null;
  function pulseRelay() {
    if (!relayPacket) return;
    relayPacket.textContent = randomCipherPreview();
    relayPacket.classList.add("flash");
    clearTimeout(flashTimer);
    flashTimer = setTimeout(() => relayPacket.classList.remove("flash"), 360);
  }

  function initArtworkLayers(container) {
    if (!container) return { badgeEl: null, imgs: [] };
    container.innerHTML = "";

    const badgeEl = document.createElement("span");
    badgeEl.className = "album-art-badge";
    container.appendChild(badgeEl);

    // Mount all 3 track images once on initial page load so switching tracks never re-fetches
    const imgs = TRACKS.map((track) => {
      const img = document.createElement("img");
      img.src = track.artUrl;
      img.alt = `${track.title} cover art`;
      img.decoding = "async";
      img.loading = "eager";
      img.referrerPolicy = "no-referrer";
      img.onerror = () => {
        img.dataset.failed = "1";
        img.style.display = "none";
      };
      container.appendChild(img);
      return img;
    });

    return { badgeEl, imgs };
  }

  const pcArtLayers = initArtworkLayers(pcArt);
  const andArtLayers = initArtworkLayers(andArt);

  function syncArtwork(container, layers, index) {
    if (!container) return;
    const track = TRACKS[index];
    container.style.background = track.gradient;
    if (layers.badgeEl) layers.badgeEl.textContent = track.badge;
    layers.imgs.forEach((img, idx) => {
      const active = idx === index && img.dataset.failed !== "1";
      img.classList.toggle("is-active", active);
    });
  }

  let lastArtTrack = -1;
  function renderDemo() {
    const t = TRACKS[trackIndex];
    if (lastArtTrack !== trackIndex) {
      syncArtwork(pcArt, pcArtLayers, trackIndex);
      syncArtwork(andArt, andArtLayers, trackIndex);
      lastArtTrack = trackIndex;
    }
    pcSource.textContent = t.source;
    pcTitle.textContent = t.title;
    pcArtist.textContent = `${t.artist} \u2022 ${t.album}`;
    pcStatus.textContent = isPlaying ? "Playing" : "Paused";
    pcVol.textContent = `${volume}%`;

    andSource.textContent = t.source;
    andTitle.textContent = t.title;
    andArtist.textContent = t.artist;

    seekSlider.max = String(t.duration);
    seekSlider.value = String(position);
    elapsedEl.textContent = formatTime(position);
    durationEl.textContent = formatTime(t.duration);

    volSlider.value = String(volume);
    volLabel.textContent = `${volume}%`;

    playIcon.innerHTML = isPlaying
      ? '<path d="M6 19h4V5H6v14zm8-14v14h4V5h-4z" />'
      : '<path d="M8 5v14l11-7z" />';
  }

  playBtn?.addEventListener("click", () => {
    isPlaying = !isPlaying;
    renderDemo();
    pulseRelay();
  });

  prevBtn?.addEventListener("click", () => {
    trackIndex = (trackIndex - 1 + TRACKS.length) % TRACKS.length;
    position = 0;
    isPlaying = true;
    renderDemo();
    pulseRelay();
  });

  nextBtn?.addEventListener("click", () => {
    trackIndex = (trackIndex + 1) % TRACKS.length;
    position = 0;
    isPlaying = true;
    renderDemo();
    pulseRelay();
  });

  seekSlider?.addEventListener("input", (e) => {
    position = Number(e.target.value);
    elapsedEl.textContent = formatTime(position);
    pulseRelay();
  });

  volSlider?.addEventListener("input", (e) => {
    volume = Number(e.target.value);
    pcVol.textContent = `${volume}%`;
    volLabel.textContent = `${volume}%`;
    pulseRelay();
  });

  setInterval(() => {
    if (!isPlaying) return;
    const t = TRACKS[trackIndex];
    position += 1;
    if (position >= t.duration) {
      trackIndex = (trackIndex + 1) % TRACKS.length;
      position = 0;
      pulseRelay();
    }
    renderDemo();
  }, 1000);

  renderDemo();

  // Download picker modal for Hero buttons
  const dlModal = document.getElementById("download-modal");
  const dlModalClose = document.getElementById("dl-modal-close");
  const dlModalKicker = document.getElementById("dl-modal-kicker");
  const dlModalTitle = document.getElementById("dl-modal-title");
  const dlModalWindows = document.getElementById("dl-modal-windows");
  const dlModalAndroid = document.getElementById("dl-modal-android");

  function openDownloadModal(platform) {
    if (!dlModal) return;
    const isWindows = platform !== "android";
    if (dlModalKicker) {
      dlModalKicker.textContent = isWindows ? "Windows 10 / 11 x64" : "Android 8.0+";
    }
    if (dlModalTitle) {
      dlModalTitle.textContent = isWindows
        ? "Download wavhop for Windows"
        : "Download wavhop for Android";
    }
    if (dlModalWindows) dlModalWindows.hidden = !isWindows;
    if (dlModalAndroid) dlModalAndroid.hidden = isWindows;
    dlModal.hidden = false;
    document.body.style.overflow = "hidden";
    dlModalClose?.focus();
  }

  function closeDownloadModal() {
    if (!dlModal || dlModal.hidden) return;
    dlModal.hidden = true;
    document.body.style.overflow = "";
  }

  document.querySelectorAll("[data-download-modal]").forEach((trigger) => {
    trigger.addEventListener("click", (e) => {
      e.preventDefault();
      openDownloadModal(trigger.getAttribute("data-download-modal"));
    });
  });

  dlModalClose?.addEventListener("click", closeDownloadModal);
  dlModal?.addEventListener("click", (e) => {
    if (e.target === dlModal) closeDownloadModal();
  });
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") closeDownloadModal();
  });

  // Fetch latest GitHub Release to populate direct download buttons
  async function loadLatestRelease() {
    const releaseMeta = document.getElementById("release-meta");
    const downloadSub = document.getElementById("download-version-sub");
    const dlWinSetup = document.getElementById("dl-win-setup");
    const dlAndroidApk = document.getElementById("dl-android-apk");
    const modalWinSetup = document.getElementById("modal-win-setup");
    const modalAndroidApk = document.getElementById("modal-android-apk");

    try {
      const res = await fetch("https://api.github.com/repos/mmaarij/wavhop/releases/latest", {
        headers: { Accept: "application/vnd.github+json" }
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data = await res.json();
      const tag = data.tag_name || "latest";
      const assets = Array.isArray(data.assets) ? data.assets : [];

      const setupAsset = assets.find((a) => /setup.*\.exe$/i.test(a.name));
      const apkAsset = assets.find((a) => /\.apk$/i.test(a.name));

      if (setupAsset) {
        if (dlWinSetup) dlWinSetup.href = setupAsset.browser_download_url;
        if (modalWinSetup) modalWinSetup.href = setupAsset.browser_download_url;
      }
      if (apkAsset) {
        if (dlAndroidApk) dlAndroidApk.href = apkAsset.browser_download_url;
        if (modalAndroidApk) modalAndroidApk.href = apkAsset.browser_download_url;
      }

      document.querySelectorAll(".js-release-tag").forEach((el) => {
        el.textContent = tag;
      });

      if (releaseMeta) {
        releaseMeta.textContent = `Latest release: ${tag} \u2022 Windows 10/11 x64 & Android 8.0+`;
      }
      if (downloadSub) {
        downloadSub.textContent = `Current version ${tag} - built automatically from public source via GitHub Actions.`;
      }
    } catch {
      if (releaseMeta) {
        releaseMeta.textContent = "Windows 10/11 x64 & Android 8.0+ \u2022 Free & Open Source";
      }
    }
  }

  loadLatestRelease();

  // Live relay health check against https://relay.wavhop.tech/health
  async function checkRelayHealth() {
    const dot = document.getElementById("relay-status-dot");
    const text = document.getElementById("relay-status-text");
    const pill = document.getElementById("relay-status-pill");
    if (!dot || !text) return;

    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), 5000);
    const startMs = performance.now();

    try {
      const res = await fetch("https://relay.wavhop.tech/health", {
        method: "GET",
        cache: "no-store",
        signal: controller.signal
      });
      const latency = Math.max(1, Math.round(performance.now() - startMs));
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data = await res.json();
      if (data?.status !== "ok") throw new Error("Unhealthy payload");

      dot.classList.remove("checking", "offline");
      text.textContent = `Relay Online \u00b7 ${latency}ms`;
      if (pill) {
        pill.title = `relay.wavhop.tech healthy (${latency}ms) - click for full uptime history`;
      }
    } catch {
      dot.classList.remove("checking");
      dot.classList.add("offline");
      text.textContent = "Relay Offline";
      if (pill) {
        pill.title = "Unable to reach relay.wavhop.tech/health - click for status page";
      }
    } finally {
      clearTimeout(timeoutId);
    }
  }

  checkRelayHealth();
  setInterval(checkRelayHealth, 60000);
})();
