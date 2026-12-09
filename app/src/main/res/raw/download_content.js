/*
 * Script to add download buttons for stories, stories highlights and reels on Facebook
 * Original Author: @YeiversonYurgaky
 */

(function() {
  // The viewers, the fallback picture, the button and the watch are shared with
  // copy_to_clipboard.js (media_viewer.js, run before this).
  const viewer = window.__astryxMediaViewer;

  // Capture real media URLs from the network. Videos streamed through MSE
  // have a blob: video.src that cannot be fetched; the actual .mp4 URLs are
  // requested through fetch/XMLHttpRequest and are captured here.
  const capturedMediaUrls = [];
  const videoUrlByElement = new Map();
  let activeVideoEl = null;
  const MEDIA_URL_RE = /\.(mp4|m4v)(\?|$)/i;

  // Facebook streams reels as DASH: the audio and video tracks are separate
  // .mp4 fragments, and the player also fetches a "progressive" (muxed) file
  // that contains both. Downloading a single fragment yields a file with only
  // sound or only image. Each captured URL is classified from its efg/tag
  // query parameters so progressive (muxed) URLs win and audio-only fragments
  // are discarded.
  const decodeEfg = (u) => {
    try {
      const parsed = new URL(u);
      const tag = parsed.searchParams.get("tag") || "";
      let vtag = "";
      const efg = parsed.searchParams.get("efg");
      if (efg) {
        try {
          const json = JSON.parse(atob(efg.replace(/-/g, "+").replace(/_/g, "/")));
          vtag = String(json.vencode_tag || json.v_encode_tag || "");
        } catch (e) {}
      }
      return { tag, vtag };
    } catch (e) {
      return { tag: "", vtag: "" };
    }
  };

  // "progressive" = muxed audio+video file (the ideal target),
  // "video" = video-only DASH fragment, "audio" = audio-only DASH fragment,
  // "unknown" = no classification info.
  const classifyMediaUrl = (u) => {
    const { tag, vtag } = decodeEfg(u);
    const s = (vtag + " " + tag).toLowerCase();
    if (s.includes("progressive") || s.includes("sve_") || s.includes("browser_native")) {
      return "progressive";
    }
    if (s.includes("_audio") || s.includes("vbr3_audio")) return "audio";
    if (s.includes("dash") || s.includes("baseline") || s.includes("h264") || s.includes("video")) {
      return "video";
    }
    return "unknown";
  };

  const captureMediaUrl = (u) => {
    if (typeof u === "string" && MEDIA_URL_RE.test(u)) {
      capturedMediaUrls.push({ url: u, at: Date.now(), owner: activeVideoEl });
      if (capturedMediaUrls.length > 50) capturedMediaUrls.shift();
      if (activeVideoEl) {
        let list = videoUrlByElement.get(activeVideoEl);
        if (!list) {
          list = [];
          videoUrlByElement.set(activeVideoEl, list);
        }
        list.push({
          url: u,
          src: activeVideoEl.currentSrc || activeVideoEl.src,
          at: Date.now(),
          kind: classifyMediaUrl(u)
        });
        // Keep recent fragment URLs: a reel streams a separate video track
        // and a separate audio track, and also a muxed "progressive" file.
        // Candidates are re-ordered later so the progressive one wins.
        if (list.length > 8) list.shift();
      }
    }
  };

  const originalPlay = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function() {
    activeVideoEl = this;
    return originalPlay.apply(this, arguments);
  };

  const originalFetch = window.fetch;
  if (typeof originalFetch === "function") {
    window.fetch = function(input, init) {
      if (input && typeof input === "object" && input.url) captureMediaUrl(input.url);
      else captureMediaUrl(input);
      return originalFetch.apply(this, arguments);
    };
  }

  const originalXhrOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url) {
    captureMediaUrl(url);
    return originalXhrOpen.apply(this, arguments);
  };

  const mediaSrcDescriptor = Object.getOwnPropertyDescriptor(
    HTMLMediaElement.prototype,
    "src"
  );
  if (mediaSrcDescriptor && mediaSrcDescriptor.set) {
    Object.defineProperty(HTMLMediaElement.prototype, "src", {
      get: mediaSrcDescriptor.get,
      set: function(value) {
        // A new source (blob) means a new video is loading in this element;
        // tie the following segment captures to it, even if play() is not
        // called again (reel auto-advance).
        if (typeof value === "string") activeVideoEl = this;
        captureMediaUrl(value);
        return mediaSrcDescriptor.set.call(this, value);
      },
      configurable: true
    });
  }

  let currentContentContainer = null;
  let lastDownloadedUrl = null;
  const DOWNLOAD_BTN_ID = "materialbook-global-downloader";

  // A viewer's media, by priority.
  const MEDIA_ELEMENTS = [
    'div[role="dialog"] video:not([hidden])',
    'div[role="dialog"] img[src*="fbcdn"]:not([width="16"]):not([hidden])',
    viewer.HIGHLIGHT + ' video',
    viewer.HIGHLIGHT + ' img[src*="fbcdn"]',
    'div[data-pagelet="Story"] video',
    'div[data-pagelet="ReelViewer"] video:not([hidden])',
    'div[data-pagelet="ReelViewer"] img[src*="fbcdn"]',
    'div[aria-label*="reel"] video',
    'div[data-pagelet="ProfilePhoto"] img[src*="fbcdn"]'
  ];

  // The share of the element that's on screen (0 to 1). A reel's video is taller than the screen,
  // so "entirely on screen" never held for it and the download fell through to a still image.
  const shareOnScreen = (element) => {
    const rect = element.getBoundingClientRect();
    if (rect.width <= 0 || rect.height <= 0) return 0;
    const w = Math.min(rect.right, window.innerWidth) - Math.max(rect.left, 0);
    const h = Math.min(rect.bottom, window.innerHeight) - Math.max(rect.top, 0);
    return w > 0 && h > 0 ? (w * h) / (rect.width * rect.height) : 0;
  };
  const onScreenArea = (element) => {
    const rect = element.getBoundingClientRect();
    return shareOnScreen(element) * rect.width * rect.height;
  };
  const MOSTLY_ON_SCREEN = 0.5;

  const sourceOf = (element) => element.currentSrc || element.src || "";

  // Of elements, the one taking the most of the screen (at least half of it showing).
  const mostShown = (elements) => Array.from(elements)
    .filter(el => sourceOf(el) && shareOnScreen(el) >= MOSTLY_ON_SCREEN)
    .sort((a, b) => onScreenArea(b) - onScreenArea(a))[0];

  // The media on screen: by selector priority, then the one taking the most of the screen (on
  // Reels the next and previous reels are in the page too, mostly off screen), videos first.
  const getCurrentMediaElement = () => {
    for (const selector of MEDIA_ELEMENTS) {
      const element = mostShown(document.querySelectorAll(selector));
      if (element) return element;
    }

    // Fallback: any large media on screen.
    const large = (el) => {
      const rect = el.getBoundingClientRect();
      return rect.width > 150 && rect.height > 150;
    };
    return mostShown(Array.from(document.querySelectorAll('video:not([hidden])')).filter(large)) ||
      mostShown(Array.from(document.querySelectorAll('img[src*="fbcdn"]:not([width="16"]):not([hidden])')).filter(large));
  };

  // A viewer's own address (a reel's and a video's too, not a Page's Videos tab, /NASA/videos/),
  // or a viewer open in the page.
  const isInStoryOrReelView = () => {
    const path = window.location.pathname;
    return viewer.atPhotoOrStory() ||
      /\/reels?(\/|$)/.test(path) ||
      path.includes("/story.php") ||
      (/\/watch\/?$/.test(path) && window.location.search.length > 1) ||
      /\/videos\/(?:[^/]+\/)?\d+/.test(path) ||
      viewer.viewerOpen();
  };

  // Facebook plays videos through Media Source Extensions, so a <video>'s src is a blob: URL
  // that fetch() can't read. The player around it (data-mcomponent="MVideo") carries the whole
  // file, video and audio in one MP4, in data-video-url: download that, whenever it's there
  // (a reel's own https source may be a video-only stream).
  const mediaUrl = (element) => {
    const src = sourceOf(element);
    if (element.tagName !== "VIDEO") return src;
    const player = element.closest("[data-video-url]");
    const url = player && player.getAttribute("data-video-url");
    if (url && url.startsWith("https://")) return url;
    return src && !src.startsWith("blob:") ? src : null;
  };

  // Tells the app a video couldn't be downloaded, so the user sees a message instead of nothing.
  const reportVideoFailure = () => {
    endBusy();
    const listener = window.AstryxDownloads;
    const bridge = window.DownloadBridge;
    if (listener) {
      listener.postMessage(JSON.stringify({ failed: "video" }));
    } else if (bridge && bridge.downloadFailed) {
      bridge.downloadFailed();
    }
  };

  // Return the URL captured for this video element, only if it still matches
  // the source the element is currently playing AND was captured recently.
  // Facebook reuses one <video> element across reels, so an entry keyed only
  // by element can be stale (an expired signed URL that Facebook answers with
  // an HTML page instead of video, hence an unreadable file).
  const knownUrlFor = (videoEl) => {
    if (!videoEl) return null;
    const list = videoUrlByElement.get(videoEl);
    if (!list || list.length === 0) return null;
    const src = videoEl.currentSrc || videoEl.src;
    const recent = list.filter(
      (e) => e.src === src && Date.now() - e.at < 30000
    );
    if (recent.length === 0) return null;
    recent.sort((a, b) => b.at - a.at);
    return recent[0].url;
  };

  // Candidate URLs for a video element, grouped by kind. Reel videos are
  // streamed as separate video/audio DASH fragments (no muxed file is fetched
  // on mobile), so the bridge receives both fragments and merges them with a
  // muxer to produce a file with image AND sound. A captured "progressive"
  // (muxed) URL would be perfect and is kept separately: it is preferred when
  // present. Audio-only fragments alone would produce a file with sound but no
  // image, and video-only ones a file with image but no sound; the two must be
  // combined.
  const candidatesFor = (videoEl) => {
    const buckets = { progressive: [], unknown: [], video: [], audio: [] };
    const seen = new Set();
    const push = (u, kind) => {
      if (typeof u !== "string" || seen.has(u)) return;
      seen.add(u);
      buckets[kind].push(u);
    };

    const src = videoEl.currentSrc || videoEl.src;
    if (src && !src.startsWith("blob:")) push(src, classifyMediaUrl(src));

    const list = videoUrlByElement.get(videoEl);
    if (list) {
      const recent = list
        .filter((e) => e.src === src && Date.now() - e.at < 60000)
        .sort((a, b) => b.at - a.at);
      recent.forEach((e) => push(e.url, e.kind));
    }

    // The muxed URL is not always requested against the active element's
    // fetch chain, so also pull recent captures from the global pool.
    const globalRecent = capturedMediaUrls
      .filter((e) => Date.now() - e.at < 60000 && (!e.owner || e.owner === videoEl))   // not another reel's (preloaded next/previous)
      .sort((a, b) => b.at - a.at);
    globalRecent.forEach((e) => push(e.url, classifyMediaUrl(e.url)));

    for (const k of Object.keys(buckets)) buckets[k] = buckets[k].slice(0, 3);
    return buckets;
  };

  // FaceboostDownloads -> AstryxDownloads: the app's Facebook-only message listener; DownloadBridge: older
  // WebViews. Faceboost's muxing download takes {call, a, b} messages (downloadUrl with the captured tracks).
  const dlHas = (name) => !!(window.AstryxDownloads || (window.DownloadBridge && window.DownloadBridge[name]));
  const dlCall = (name, a, b) => {
    if (window.AstryxDownloads) window.AstryxDownloads.postMessage(JSON.stringify({ call: name, a: a, b: b }));
    else if (window.DownloadBridge && window.DownloadBridge[name]) window.DownloadBridge[name](a, b);
  };

  const sendCandidates = (videoEl) => {
    const buckets = candidatesFor(videoEl);
    const payload = {
      progressive: buckets.progressive.map(sanitizeVideoUrl),
      unknown: buckets.unknown.map(sanitizeVideoUrl),
      video: buckets.video.map(sanitizeVideoUrl),
      audio: buckets.audio.map(sanitizeVideoUrl)
    };
    dlCall("downloadUrl", JSON.stringify(payload), "video/mp4");
  };

  // Facebook's media URLs carry MSE range query params (bytestart/byteend)
  // that describe one buffering chunk. Downloading such a URL would save only
  // that chunk: a truncated, unreadable file. Strip them so the whole file is
  // served.
  const sanitizeVideoUrl = (u) => {
    if (!u) return u;
    try {
      const parsed = new URL(u);
      const rangeParams = ["bytestart", "byteend", "rb", "range", "start", "end"];
      for (const key of rangeParams) parsed.searchParams.delete(key);
      return parsed.toString();
    } catch (e) {
      return u;
    }
  };

  // Resolve the real MP4 URL for a video element. Videos streamed through
  // MSE use a blob: src; the real .mp4 URL is captured from fetch/XHR while
  // the video plays. Priority: the URL captured for this element while it
  // played its current source, then force a fresh network request by seeking
  // near the end and back (the buffered video requests a new segment whose
  // URL we capture). If no URL can be found, null is returned.
  const resolveVideoUrl = (videoEl, done) => {
    if (!videoEl) return done(null);

    const src = videoEl.currentSrc || videoEl.src;
    if (src && !src.startsWith("blob:")) return done(src);

    const known = knownUrlFor(videoEl);
    if (known) return done(known);

    const wasPaused = videoEl.paused;
    const wasMuted = videoEl.muted;
    const wasTime = videoEl.currentTime;
    let finished = false;
    let timer = null;

    const finish = () => {
      if (finished) return;
      finished = true;
      if (timer) clearInterval(timer);
      window.__mbNoAdvanceUntil = Date.now() + 1000;
      try {
        videoEl.muted = wasMuted;
        if (wasTime >= 0 && isFinite(wasTime)) videoEl.currentTime = wasTime;
        if (!wasPaused) {
          const p = videoEl.play();
          if (p && p.catch) p.catch(() => {});
        } else if (!videoEl.paused) {
          videoEl.pause();
        }
      } catch (e) {}
      done(knownUrlFor(videoEl));
    };

    window.__mbNoAdvanceUntil = Date.now() + 6000;   // autoscroll_reels.js: this seek to the end is not the reel ending
    try {
      activeVideoEl = videoEl;
      videoEl.muted = true;
      const p = videoEl.play();
      if (p && p.catch) p.catch(() => {});
      // The video is already buffered, so a plain play() triggers no network
      // request. Seek near the end to force a segment fetch whose URL we can
      // capture.
      let seekTo = 1;
      if (videoEl.duration && isFinite(videoEl.duration) && videoEl.duration > 2) {
        seekTo = videoEl.duration - 0.5;
      }
      videoEl.currentTime = seekTo;
    } catch (e) {
      return finish();
    }

    timer = setInterval(() => {
      if (knownUrlFor(videoEl)) finish();
    }, 150);
    setTimeout(finish, 4000);
  };

  const downloadVideo = (videoEl) => {
    resolveVideoUrl(videoEl, (url) => {
      if (!url) {
        endBusy();
        if (dlHas("toast")) {
          dlCall("toast", "Impossible de récupérer l'URL vidéo. Relance la lecture puis réessaie.");
        }
        return;
      }
      sendCandidates(videoEl);
    });
  };

  // The button pulses from the tap until the native side says the file is saved (or failed): window.__mbDownloadDone.
  // The timeout is only a safety net for a save that never reports back.
  let busyTimer = null;
  const endBusy = () => {
    clearTimeout(busyTimer);
    const b = document.getElementById(DOWNLOAD_BTN_ID);
    if (b) b.classList.remove("mb-busy");
  };
  const startBusy = () => {
    const b = document.getElementById(DOWNLOAD_BTN_ID);
    if (!b) return;
    b.classList.add("mb-busy");
    clearTimeout(busyTimer);
    busyTimer = setTimeout(endBusy, 120000);
  };
  window.__mbDownloadDone = endBusy;
  const busyStyle = document.createElement("style");
  busyStyle.textContent = `
    #${DOWNLOAD_BTN_ID}.mb-busy { animation: mb-dl-busy .9s ease-in-out infinite; pointer-events: none; }
    @keyframes mb-dl-busy {
      0%, 100% { transform: scale(1); background-color: rgba(0, 0, 0, 0.7); }
      50% { transform: scale(.84); background-color: rgba(24, 119, 242, 0.9); }
    }`;
  document.head.appendChild(busyStyle);

  // Download media from URL. An https address goes to the app (the app's message listener), which
  // fetches it itself and writes it to Downloads as it arrives: read here and handed over whole as
  // one base64 string, a long video ran the app out of memory. A blob: or data: one is read here.
  const downloadMedia = (url, isVideo) => {
    if (window.AstryxDownloads && /^https:\/\//.test(url)) {
      window.AstryxDownloads.postMessage(JSON.stringify({ url: url, video: !!isVideo }));
      return;
    }
    fetch(url)
      .then(response => {
        if (!response.ok) throw new Error("HTTP " + response.status);
        return response.blob();
      })
      .then(blob => {
        // AstryxDownloads: the app's Facebook-only message listener;
        // DownloadBridge: older WebViews and older app versions.
        const listener = window.AstryxDownloads;
        const bridge = window.DownloadBridge;
        if (listener || (bridge && bridge.downloadBase64File)) {
          const reader = new FileReader();
          reader.onloadend = function() {
            if (!reader.result) return;
            const mimeType = blob.type || (isVideo ? "video/mp4" : "image/jpeg");
            if (listener) {
              listener.postMessage(JSON.stringify({ data: reader.result, mimeType: mimeType }));
            } else {
              bridge.downloadBase64File(reader.result, mimeType);
            }
          };
          reader.readAsDataURL(blob);
        }
      })
      .catch(err => {
        console.error("Error downloading media:", err);
        if (isVideo) reportVideoFailure();
      });
  };

  // Downloads a <video> or <img>; false when it's the one just downloaded.
  const downloadElement = (element) => {
    const isVideo = element.tagName === "VIDEO";
    const url = mediaUrl(element);
    if (isVideo && !url) {
      // No whole file in the page (blob: source): resolve the captured tracks and let the app mux them.
      if (sourceOf(element) === lastDownloadedUrl) return false;
      lastDownloadedUrl = sourceOf(element);
      downloadVideo(element);
      return true;
    }
    if (!url) return false;
    if (url === lastDownloadedUrl) return false;
    downloadMedia(url, element.tagName === "VIDEO");
    lastDownloadedUrl = url;
    return true;
  };

  // Extract and download videos or images
  const extractAndDownloadMedia = () => {
    // Find current media element
    const mediaElement = getCurrentMediaElement();

    if (mediaElement && sourceOf(mediaElement) && downloadElement(mediaElement)) return;

    // Get container to search in
    const container = currentContentContainer || document.body;

    // Find videos first: the one on screen, not the first in the page.
    const videoElement = mostShown(container.querySelectorAll("video:not([hidden])"));
    if (videoElement && downloadElement(videoElement)) return;

    // No video: the largest image there, then a background image.
    const imageUrl = viewer.fallbackImageUrl(container, lastDownloadedUrl, false);
    if (imageUrl) {
      downloadMedia(imageUrl, false);
      lastDownloadedUrl = imageUrl;
    } else {
      endBusy();
    }
  };

  const BUTTON = {
    id: DOWNLOAD_BTN_ID,
    right: 15,
    label: "Download content",
    icon: "M480,640L280,440L336,384L440,488L440,160L520,160L520,488L624,384L680,440L480,640ZM240,800Q207,800 183.5,776.5Q160,753 160,720L160,600L240,600L240,720Q240,720 240,720Q240,720 240,720L720,720Q720,720 720,720Q720,720 720,720L720,600L800,600L800,720Q800,753 776.5,776.5Q753,800 720,800L240,800Z",
    onClick: () => {
      // Reset state
      currentContentContainer = null;
      lastDownloadedUrl = null;
      startBusy();

      // Find current media and container
      const mediaElement = getCurrentMediaElement();
      if (mediaElement) {
        currentContentContainer = viewer.findContentContainer(mediaElement);
      }

      extractAndDownloadMedia();
    }
  };

  // Shows the button over a viewer with media on screen (or a highlight's), hides it elsewhere.
  // Facebook's "Open app" buttons are hidden by scripts.js, with or without this script.
  const updateButtonVisibility = () => {
    const btn = viewer.button(BUTTON);
    let container = null;

    if (isInStoryOrReelView() && !isFeed()) {
      const mediaElement = getCurrentMediaElement();
      container = mediaElement
        ? viewer.findContentContainer(mediaElement)
        : viewer.highlightShowing('video, img[src*="fbcdn"]');
    }

    currentContentContainer = container;
    btn.classList.toggle("visible", !!container);
  };

  viewer.watch(updateButtonVisibility, ["VIDEO", "IMG"]);
})();