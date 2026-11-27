/**
 * ReelBrake Instagram Web Content Script
 * Injects progressive friction directly onto instagram.com/reels and /reel/:
 *   Stage 0 (Aware):   Subtle glassmorphic counter pill + 1-click Leave Reels button
 *   Stage 1 (Fade):    Smooth grayscale & desaturation ramp on Reels media
 *   Stage 2 (Breathe): Mindful breathing-pause interstitial with auto-paused video
 *   Stage 3 (Locked):  Hard redirect to calm focus page OR unskippable Lock Shield
 *
 * Also optionally hides the Reels navigation entry on instagram.com while keeping
 * DMs, Feed, Search, and Profile fully functional.
 */

(() => {
  if (window.__REELBRAKE_INITIALIZED__) return;
  window.__REELBRAKE_INITIALIZED__ = true;

  const HOST_ID = "reelbrake-shadow-host";
  let currentSnapshot = null;
  let lastPathname = "";
  let lastCountedReelKey = "";
  let breatheDismissedForLimit = -1;
  let breatheCountdownTimer = null;
  let isOverlayActive = false;
  let redirectPending = false;
  let shadowRoot = null;
  let uiRefs = {};

  function isReelsPath(pathname = window.location.pathname) {
    return /^\/reels?(\/|$)/i.test(pathname);
  }

  function extractReelKey() {
    const match = window.location.pathname.match(/^\/reels?\/([^/?#]+)/i);
    if (match && match[1]) {
      return `url:${match[1]}`;
    }
    const activeVideo = findCenterVideo();
    if (activeVideo) {
      if (!activeVideo.dataset.rbVidId) {
        activeVideo.dataset.rbVidId = `v-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
      }
      return `dom:${activeVideo.dataset.rbVidId}`;
    }
    return `route:${window.location.pathname}`;
  }

  function findCenterVideo() {
    const videos = Array.from(document.querySelectorAll("video"));
    if (!videos.length) return null;
    const viewportMidY = window.innerHeight / 2;
    let best = null;
    let bestDist = Infinity;
    for (const v of videos) {
      const rect = v.getBoundingClientRect();
      if (rect.height < 120 || rect.width < 100) continue;
      const midY = rect.top + rect.height / 2;
      const dist = Math.abs(midY - viewportMidY);
      if (dist < bestDist) {
        bestDist = dist;
        best = v;
      }
    }
    return best;
  }

  function pauseAllVideos(mute = false) {
    document.querySelectorAll("video").forEach((video) => {
      try {
        if (!video.paused) video.pause();
        if (mute) video.muted = true;
      } catch {
        // Ignore media control errors
      }
    });
  }

  function formatTime(totalSeconds) {
    const s = Math.max(0, Math.floor(totalSeconds));
    const m = Math.floor(s / 60);
    const rem = s % 60;
    return `${String(m).padStart(2, "0")}:${String(rem).padStart(2, "0")}`;
  }

  function sendMsg(payload) {
    return new Promise((resolve) => {
      try {
        chrome.runtime.sendMessage(payload, (resp) => {
          if (chrome.runtime.lastError) {
            resolve(null);
            return;
          }
          resolve(resp || null);
        });
      } catch {
        resolve(null);
      }
    });
  }

  /* ------------------------------------------------------------------------
   * Shadow DOM UI Setup (isolated from Instagram styles)
   * --------------------------------------------------------------------- */
  function ensureShadowUI() {
    if (shadowRoot) return;
    const host = document.createElement("div");
    host.id = HOST_ID;
    host.style.cssText = "position:fixed;inset:0;pointer-events:none;z-index:2147483646;";
    document.documentElement.appendChild(host);
    shadowRoot = host.attachShadow({ mode: "open" });

    shadowRoot.innerHTML = `
      <style>
        :host {
          all: initial;
          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Inter, Roboto, sans-serif;
          color: #f4f1ea;
        }
        * { box-sizing: border-box; }

        /* Stage 0 / 1 Floating Counter Pill */
        .rb-pill {
          position: fixed;
          top: 18px;
          right: 20px;
          pointer-events: auto;
          display: none;
          align-items: center;
          gap: 12px;
          padding: 10px 14px;
          border-radius: 999px;
          background: rgba(18, 22, 20, 0.88);
          border: 1px solid rgba(126, 206, 160, 0.35);
          backdrop-filter: blur(14px);
          box-shadow: 0 12px 32px rgba(0, 0, 0, 0.45);
          color: #f4f1ea;
          font-size: 13px;
          transition: border-color 0.25s ease, transform 0.2s ease;
        }
        .rb-pill.visible { display: flex; }
        .rb-pill.stage-fade {
          border-color: rgba(242, 179, 98, 0.7);
          background: rgba(28, 24, 18, 0.92);
        }
        .rb-pill.stage-breathe {
          border-color: rgba(217, 107, 82, 0.8);
        }
        .rb-dot {
          width: 9px;
          height: 9px;
          border-radius: 50%;
          background: #7ecea0;
          box-shadow: 0 0 10px rgba(126, 206, 160, 0.75);
          flex-shrink: 0;
        }
        .rb-pill.stage-fade .rb-dot {
          background: #f2b362;
          box-shadow: 0 0 10px rgba(242, 179, 98, 0.8);
        }
        .rb-pill.stage-breathe .rb-dot {
          background: #d96b52;
          box-shadow: 0 0 10px rgba(217, 107, 82, 0.85);
        }
        .rb-metrics {
          display: flex;
          flex-direction: column;
          line-height: 1.25;
        }
        .rb-metrics strong {
          font-weight: 600;
          font-size: 13px;
          letter-spacing: 0.01em;
        }
        .rb-metrics span {
          font-size: 11px;
          color: #b7beb9;
        }
        .rb-leave-btn {
          border: none;
          background: rgba(126, 206, 160, 0.16);
          color: #b7f0cf;
          border: 1px solid rgba(126, 206, 160, 0.3);
          border-radius: 999px;
          padding: 6px 11px;
          font-size: 12px;
          font-weight: 600;
          cursor: pointer;
          transition: background 0.18s ease;
        }
        .rb-leave-btn:hover {
          background: rgba(126, 206, 160, 0.28);
        }

        /* Full-Screen Frosted Overlay (Breathe & Lock Shield) */
        .rb-overlay {
          position: fixed;
          inset: 0;
          pointer-events: auto;
          display: none;
          align-items: center;
          justify-content: center;
          padding: 24px;
          background: rgba(12, 15, 14, 0.88);
          backdrop-filter: blur(22px);
        }
        .rb-overlay.visible { display: flex; }

        .rb-card {
          width: 100%;
          max-width: 470px;
          background: #171c1a;
          border: 1px solid rgba(255, 255, 255, 0.1);
          border-radius: 24px;
          padding: 32px 28px;
          text-align: center;
          box-shadow: 0 28px 70px rgba(0, 0, 0, 0.6);
        }
        .rb-badge {
          display: inline-block;
          padding: 5px 12px;
          border-radius: 999px;
          font-size: 11px;
          font-weight: 700;
          letter-spacing: 0.08em;
          text-transform: uppercase;
          margin-bottom: 14px;
        }
        .rb-badge.amber {
          background: rgba(242, 179, 98, 0.16);
          color: #f2b362;
          border: 1px solid rgba(242, 179, 98, 0.35);
        }
        .rb-badge.coral {
          background: rgba(217, 107, 82, 0.18);
          color: #f08f78;
          border: 1px solid rgba(217, 107, 82, 0.4);
        }
        .rb-card h2 {
          margin: 0 0 10px;
          font-size: 24px;
          font-weight: 700;
          color: #f7f4ee;
          letter-spacing: -0.02em;
        }
        .rb-card p {
          margin: 0 0 20px;
          font-size: 14px;
          line-height: 1.55;
          color: #aeb6b1;
        }
        .rb-intention {
          background: rgba(255, 255, 255, 0.04);
          border: 1px solid rgba(255, 255, 255, 0.08);
          border-radius: 14px;
          padding: 12px 14px;
          margin-bottom: 22px;
          font-size: 13px;
          color: #d9dfd9;
          font-style: italic;
        }

        /* Breathing Ring */
        .rb-breath-wrap {
          display: flex;
          flex-direction: column;
          align-items: center;
          margin: 8px 0 22px;
        }
        .rb-breath-circle {
          width: 116px;
          height: 116px;
          border-radius: 50%;
          background: radial-gradient(circle, rgba(126, 206, 160, 0.32), rgba(126, 206, 160, 0.06));
          border: 2px solid rgba(126, 206, 160, 0.7);
          display: flex;
          align-items: center;
          justify-content: center;
          font-size: 14px;
          font-weight: 600;
          color: #d5f5e2;
          animation: rbBreathe 8s ease-in-out infinite;
        }
        @keyframes rbBreathe {
          0%, 100% { transform: scale(0.84); opacity: 0.78; }
          50% { transform: scale(1.1); opacity: 1; }
        }
        .rb-countdown {
          margin-top: 12px;
          font-size: 12px;
          color: #9ba49f;
        }

        .rb-actions {
          display: flex;
          flex-direction: column;
          gap: 10px;
        }
        .rb-btn-primary {
          width: 100%;
          padding: 13px 18px;
          border-radius: 14px;
          border: none;
          background: #7ecea0;
          color: #102018;
          font-size: 14px;
          font-weight: 700;
          cursor: pointer;
          transition: transform 0.12s ease, opacity 0.15s ease;
        }
        .rb-btn-primary:hover { opacity: 0.92; }
        .rb-btn-secondary {
          width: 100%;
          padding: 11px 16px;
          border-radius: 12px;
          border: 1px solid rgba(255, 255, 255, 0.12);
          background: rgba(255, 255, 255, 0.04);
          color: #d4dad6;
          font-size: 13px;
          font-weight: 600;
          cursor: pointer;
        }
        .rb-btn-secondary:hover { background: rgba(255, 255, 255, 0.08); }
        .rb-btn-ghost {
          background: transparent;
          border: none;
          color: #7d8681;
          font-size: 12px;
          padding: 8px;
          cursor: pointer;
          text-decoration: underline;
        }
        .rb-btn-ghost:disabled {
          opacity: 0.4;
          cursor: not-allowed;
          text-decoration: none;
        }

        /* Emergency Reflection Box */
        .rb-unlock-box {
          margin-top: 16px;
          padding-top: 16px;
          border-top: 1px solid rgba(255, 255, 255, 0.08);
          text-align: left;
          display: none;
        }
        .rb-unlock-box.open { display: block; }
        .rb-unlock-box label {
          display: block;
          font-size: 12px;
          color: #9ba49f;
          margin-bottom: 6px;
        }
        .rb-phrase-quote {
          font-size: 12px;
          color: #f2b362;
          background: rgba(242, 179, 98, 0.09);
          padding: 8px 10px;
          border-radius: 8px;
          margin-bottom: 8px;
          user-select: none;
          -webkit-user-select: none;
        }
        .rb-input {
          width: 100%;
          padding: 10px 12px;
          border-radius: 10px;
          border: 1px solid rgba(255, 255, 255, 0.15);
          background: #101412;
          color: #f4f1ea;
          font-size: 13px;
          margin-bottom: 6px;
          outline: none;
        }
        .rb-input:focus { border-color: #f2b362; }
        .rb-phrase-status {
          font-size: 11px;
          color: #9ba49f;
          margin-bottom: 10px;
          min-height: 15px;
        }
        .rb-phrase-status.error { color: #f08f78; }
        .rb-phrase-status.ok { color: #7ecea0; }
      </style>

      <div class="rb-pill" id="rb-pill">
        <div class="rb-dot"></div>
        <div class="rb-metrics">
          <strong id="rb-pill-title">Reel 0 / 10</strong>
          <span id="rb-pill-sub">00:00 / 06:00 • Calm</span>
        </div>
        <button class="rb-leave-btn" id="rb-leave-btn" title="Exit Reels to Instagram DMs">Leave Reels</button>
      </div>

      <div class="rb-overlay" id="rb-breathe-overlay">
        <div class="rb-card">
          <div class="rb-badge amber">Stage 2 • Mindful Pause</div>
          <h2>Take one slow breath</h2>
          <p id="rb-breathe-desc">You are nearly at your daily Reels budget. Pause before the algorithm pulls you into the next clip.</p>
          <div class="rb-intention" id="rb-breathe-intention"></div>
          <div class="rb-breath-wrap">
            <div class="rb-breath-circle" id="rb-breath-phase">Inhale…</div>
            <div class="rb-countdown" id="rb-breath-countdown">Wait 10s</div>
          </div>
          <div class="rb-actions">
            <button class="rb-btn-primary" id="rb-breathe-leave">Step away now (Recommended)</button>
            <button class="rb-btn-ghost" id="rb-breathe-continue" disabled>Finish remaining budget (10s)</button>
          </div>
        </div>
      </div>

      <div class="rb-overlay" id="rb-lock-overlay">
        <div class="rb-card">
          <div class="rb-badge coral" id="rb-lock-badge">Stage 3 • Reels Brake Engaged</div>
          <h2 id="rb-lock-title">Daily Reels budget complete</h2>
          <p id="rb-lock-desc">Your Instagram feed and DMs remain available, but Reels are paused for today.</p>
          <div class="rb-intention" id="rb-lock-intention"></div>
          <div class="rb-actions">
            <button class="rb-btn-primary" id="rb-lock-dms">Go to Instagram DMs</button>
            <button class="rb-btn-secondary" id="rb-lock-dashboard">Open ReelBrake Focus Dashboard</button>
            <button class="rb-btn-ghost" id="rb-lock-toggle-unlock">Need a mindful extension?</button>
          </div>
          <div class="rb-unlock-box" id="rb-unlock-box">
            <label>Type this reflection sentence to unlock a small extension:</label>
            <div class="rb-phrase-quote" id="rb-phrase-quote"></div>
            <input class="rb-input" id="rb-phrase-input" type="text" placeholder="Type the exact sentence above (no paste)…" autocomplete="off" spellcheck="false" />
            <div class="rb-phrase-status" id="rb-phrase-status">Type manually — copy &amp; paste is disabled.</div>
            <button class="rb-btn-secondary" id="rb-phrase-submit" disabled>Unlock extension</button>
          </div>
        </div>
      </div>
    `;

    uiRefs = {
      pill: shadowRoot.getElementById("rb-pill"),
      pillTitle: shadowRoot.getElementById("rb-pill-title"),
      pillSub: shadowRoot.getElementById("rb-pill-sub"),
      leaveBtn: shadowRoot.getElementById("rb-leave-btn"),
      breatheOverlay: shadowRoot.getElementById("rb-breathe-overlay"),
      breatheDesc: shadowRoot.getElementById("rb-breathe-desc"),
      breatheIntention: shadowRoot.getElementById("rb-breathe-intention"),
      breathPhase: shadowRoot.getElementById("rb-breath-phase"),
      breathCountdown: shadowRoot.getElementById("rb-breath-countdown"),
      breatheLeave: shadowRoot.getElementById("rb-breathe-leave"),
      breatheContinue: shadowRoot.getElementById("rb-breathe-continue"),
      lockOverlay: shadowRoot.getElementById("rb-lock-overlay"),
      lockBadge: shadowRoot.getElementById("rb-lock-badge"),
      lockTitle: shadowRoot.getElementById("rb-lock-title"),
      lockDesc: shadowRoot.getElementById("rb-lock-desc"),
      lockIntention: shadowRoot.getElementById("rb-lock-intention"),
      lockDms: shadowRoot.getElementById("rb-lock-dms"),
      lockDashboard: shadowRoot.getElementById("rb-lock-dashboard"),
      lockToggleUnlock: shadowRoot.getElementById("rb-lock-toggle-unlock"),
      unlockBox: shadowRoot.getElementById("rb-unlock-box"),
      phraseQuote: shadowRoot.getElementById("rb-phrase-quote"),
      phraseInput: shadowRoot.getElementById("rb-phrase-input"),
      phraseStatus: shadowRoot.getElementById("rb-phrase-status"),
      phraseSubmit: shadowRoot.getElementById("rb-phrase-submit")
    };

    uiRefs.leaveBtn.addEventListener("click", async () => {
      await sendMsg({ type: "RECORD_ACTION", action: "step_away", detail: "Clicked Leave Reels pill" });
      window.location.href = "https://www.instagram.com/direct/inbox/";
    });

    uiRefs.breatheLeave.addEventListener("click", async () => {
      clearBreatheTimer();
      isOverlayActive = false;
      uiRefs.breatheOverlay.classList.remove("visible");
      await sendMsg({ type: "RECORD_ACTION", action: "breathe_completed", detail: "Stepped away after breathing pause" });
      await sendMsg({ type: "RECORD_ACTION", action: "step_away", detail: "Chose to step away during breathing pause" });
      window.location.href = "https://www.instagram.com/direct/inbox/";
    });

    uiRefs.breatheContinue.addEventListener("click", async () => {
      if (uiRefs.breatheContinue.disabled) return;
      clearBreatheTimer();
      isOverlayActive = false;
      uiRefs.breatheOverlay.classList.remove("visible");
      if (currentSnapshot) {
        breatheDismissedForLimit = currentSnapshot.friction.effectiveReelLimit;
      }
      await sendMsg({ type: "RECORD_ACTION", action: "breathe_completed", detail: "Completed breathing pause before continuing" });
    });

    uiRefs.lockDms.addEventListener("click", () => {
      window.location.href = "https://www.instagram.com/direct/inbox/";
    });

    uiRefs.lockDashboard.addEventListener("click", async () => {
      await sendMsg({ type: "OPEN_DASHBOARD" });
    });

    uiRefs.lockToggleUnlock.addEventListener("click", () => {
      if (uiRefs.lockToggleUnlock.disabled) return;
      uiRefs.unlockBox.classList.toggle("open");
      if (uiRefs.unlockBox.classList.contains("open")) {
        uiRefs.phraseInput.focus();
      }
    });

    // Keep key events inside the reflection box isolated from Instagram shortcuts
    ["keydown", "keyup", "keypress"].forEach((evtName) => {
      uiRefs.phraseInput.addEventListener(evtName, (e) => e.stopPropagation());
    });

    // Prevent copy/paste so the user actually types the reflection phrase
    const blockPaste = (e) => {
      e.preventDefault();
      uiRefs.phraseStatus.className = "rb-phrase-status error";
      uiRefs.phraseStatus.textContent = "Copy & paste is disabled — type the phrase manually to pause and reflect.";
    };
    uiRefs.phraseInput.addEventListener("paste", blockPaste);
    uiRefs.phraseInput.addEventListener("drop", blockPaste);
    uiRefs.phraseQuote.addEventListener("copy", (e) => e.preventDefault());
    uiRefs.phraseQuote.addEventListener("cut", (e) => e.preventDefault());

    uiRefs.phraseInput.addEventListener("input", () => {
      const target = (currentSnapshot?.settings?.emergencyPhrase || "").trim();
      const entered = uiRefs.phraseInput.value;
      const normTarget = target.toLowerCase();
      const normEntered = entered.trim().toLowerCase();
      const matched = Boolean(normTarget) && normEntered === normTarget;
      uiRefs.phraseSubmit.disabled = !matched;

      if (!entered) {
        uiRefs.phraseStatus.className = "rb-phrase-status";
        uiRefs.phraseStatus.textContent = "Type manually — copy & paste is disabled.";
      } else if (matched) {
        uiRefs.phraseStatus.className = "rb-phrase-status ok";
        uiRefs.phraseStatus.textContent = "Phrase matched — ready to unlock.";
      } else if (normTarget.startsWith(entered.toLowerCase())) {
        uiRefs.phraseStatus.className = "rb-phrase-status";
        uiRefs.phraseStatus.textContent = `${entered.length} / ${target.length} characters matched`;
      } else {
        uiRefs.phraseStatus.className = "rb-phrase-status error";
        uiRefs.phraseStatus.textContent = "Doesn't match yet — check spelling and spaces.";
      }
    });

    uiRefs.phraseSubmit.addEventListener("click", async () => {
      if (uiRefs.phraseSubmit.disabled) return;
      const snap = await sendMsg({
        type: "RECORD_ACTION",
        action: "emergency_unlock",
        detail: "Typed reflection phrase on Instagram Reels"
      });
      uiRefs.phraseInput.value = "";
      uiRefs.phraseSubmit.disabled = true;
      uiRefs.phraseStatus.className = "rb-phrase-status";
      uiRefs.phraseStatus.textContent = "Type manually — copy & paste is disabled.";
      uiRefs.unlockBox.classList.remove("open");
      if (snap) applyState(snap);
    });
  }

  function clearBreatheTimer() {
    if (breatheCountdownTimer) {
      clearInterval(breatheCountdownTimer);
      breatheCountdownTimer = null;
    }
  }

  function applyGrayscaleFilter(amount) {
    const main = document.querySelector("main") || document.body;
    if (!main) return;
    if (amount > 0 && isReelsPath()) {
      const sat = Math.max(0.08, 1 - amount * 0.92).toFixed(2);
      main.style.transition = "filter 0.9s ease";
      main.style.filter = `grayscale(${amount.toFixed(2)}) saturate(${sat})`;
    } else {
      main.style.filter = "";
    }
  }

  function applyReelsNavHiding(settings) {
    const hideNav = Boolean(settings.enabled && settings.hideReelsNav);
    const links = document.querySelectorAll('a[href="/reels/"], a[href="/reels"], a[href^="/reels/"]');
    links.forEach((el) => {
      // Only hide navigation menu entries (not full reel page wrappers)
      const isNav = Boolean(el.closest("nav") || el.closest('[role="navigation"]') || el.getBoundingClientRect().height < 80);
      if (!isNav) return;
      if (hideNav) {
        if (!el.dataset.rbHidden) {
          el.dataset.rbOrigDisplay = el.style.display || "";
          el.dataset.rbHidden = "1";
        }
        el.style.display = "none";
      } else if (el.dataset.rbHidden === "1") {
        el.style.display = el.dataset.rbOrigDisplay || "";
        delete el.dataset.rbHidden;
      }
    });
  }

  function showBreatheOverlay(snapshot) {
    if (uiRefs.breatheOverlay.classList.contains("visible")) return;
    const duration = Math.max(4, Number(snapshot.settings.breatheDurationSec || 10));
    let remaining = duration;
    isOverlayActive = true;
    pauseAllVideos(false);

    uiRefs.breatheIntention.textContent = `"${snapshot.settings.intention || "Protect your attention."}"`;
    uiRefs.breatheDesc.textContent = `You've watched ${snapshot.today.reelsWatched} of ${snapshot.friction.effectiveReelLimit} reels (${formatTime(snapshot.today.secondsWatched)}). Take ${duration} seconds to check in.`;
    uiRefs.breatheContinue.disabled = true;
    uiRefs.breatheContinue.textContent = `Finish remaining budget (${remaining}s)`;
    uiRefs.breathCountdown.textContent = `${remaining}s remaining`;
    uiRefs.breathPhase.textContent = "Inhale…";
    uiRefs.breatheOverlay.classList.add("visible");

    clearBreatheTimer();
    let elapsed = 0;
    breatheCountdownTimer = setInterval(() => {
      pauseAllVideos(false);
      elapsed += 1;
      remaining = Math.max(0, duration - elapsed);
      const cyclePos = elapsed % 8;
      uiRefs.breathPhase.textContent = cyclePos < 4 ? "Inhale…" : "Exhale…";
      if (remaining > 0) {
        uiRefs.breathCountdown.textContent = `${remaining}s remaining`;
        uiRefs.breatheContinue.textContent = `Finish remaining budget (${remaining}s)`;
      } else {
        clearBreatheTimer();
        uiRefs.breathCountdown.textContent = "Ready when you are";
        uiRefs.breatheContinue.disabled = false;
        uiRefs.breatheContinue.textContent = "Finish remaining budget";
      }
    }, 1000);
  }

  function showLockOverlay(snapshot) {
    isOverlayActive = true;
    pauseAllVideos(true);
    uiRefs.breatheOverlay.classList.remove("visible");
    clearBreatheTimer();

    const quiet = snapshot.friction.quietHoursActive;
    uiRefs.lockBadge.textContent = quiet ? "Quiet Hours Active" : "Stage 3 • Reels Brake Engaged";
    uiRefs.lockTitle.textContent = quiet ? "Reels are resting for Quiet Hours" : "Daily Reels budget complete";
    uiRefs.lockDesc.textContent = quiet
      ? `Quiet hours (${snapshot.settings.quietStart}–${snapshot.settings.quietEnd}) keep Reels closed so you can unwind.`
      : `You reached ${snapshot.today.reelsWatched}/${snapshot.friction.effectiveReelLimit} reels (${formatTime(snapshot.today.secondsWatched)}). Your DMs and regular feed are still open.`;
    uiRefs.lockIntention.textContent = `"${snapshot.settings.intention || "Protect your focus."}"`;

    const unlocksRemaining = Number(snapshot.friction.emergencyUnlocksRemaining ?? 0);
    const maxUnlocks = Number(snapshot.friction.maxEmergencyUnlocksPerDay ?? snapshot.settings.maxEmergencyUnlocksPerDay ?? 2);
    const unlocksUsed = Number(snapshot.friction.emergencyUnlocksUsed ?? snapshot.today.emergencyUnlocks ?? 0);

    if (snapshot.settings.strictMode || quiet) {
      uiRefs.lockToggleUnlock.style.display = "none";
      uiRefs.unlockBox.classList.remove("open");
    } else if (unlocksRemaining <= 0) {
      uiRefs.lockToggleUnlock.style.display = "inline-block";
      uiRefs.lockToggleUnlock.disabled = true;
      uiRefs.lockToggleUnlock.textContent = `Daily extension limit reached (${unlocksUsed}/${maxUnlocks} used) — resets at midnight`;
      uiRefs.unlockBox.classList.remove("open");
    } else {
      uiRefs.lockToggleUnlock.style.display = "inline-block";
      uiRefs.lockToggleUnlock.disabled = false;
      uiRefs.lockToggleUnlock.textContent = `Need a mindful extension? (${unlocksRemaining} of ${maxUnlocks} left today)`;
      uiRefs.phraseQuote.textContent = snapshot.settings.emergencyPhrase;
      uiRefs.phraseSubmit.textContent = `Unlock +${snapshot.settings.emergencyExtraReels || 3} reels / +${snapshot.settings.emergencyExtraMinutes || 2} min`;
    }

    uiRefs.lockOverlay.classList.add("visible");
  }

  function hideAllOverlays() {
    clearBreatheTimer();
    isOverlayActive = false;
    uiRefs.breatheOverlay?.classList.remove("visible");
    uiRefs.lockOverlay?.classList.remove("visible");
  }

  function applyState(snapshot) {
    if (!snapshot) return;
    currentSnapshot = snapshot;
    ensureShadowUI();
    applyReelsNavHiding(snapshot.settings);

    const onReels = isReelsPath();
    if (!onReels || !snapshot.settings.enabled) {
      uiRefs.pill.classList.remove("visible");
      hideAllOverlays();
      applyGrayscaleFilter(0);
      return;
    }

    const { friction, today, settings } = snapshot;

    // Update counter pill
    uiRefs.pill.classList.add("visible");
    uiRefs.pill.classList.remove("stage-fade", "stage-breathe");
    uiRefs.pillTitle.textContent = `Reel ${today.reelsWatched} / ${friction.effectiveReelLimit}`;

    const stageHint =
      friction.stage === 0
        ? "Aware"
        : friction.stage === 1
        ? `Fading ${Math.round(friction.grayscale * 100)}%`
        : friction.stage === 2
        ? "Breathe threshold"
        : "Locked";
    uiRefs.pillSub.textContent = `${formatTime(today.secondsWatched)} / ${formatTime(friction.effectiveSecondLimit)} • ${stageHint}`;

    if (friction.stage === 1) uiRefs.pill.classList.add("stage-fade");
    if (friction.stage >= 2) uiRefs.pill.classList.add("stage-breathe");

    // Stage 1+: Apply grayscale filter
    applyGrayscaleFilter(friction.grayscale);

    // Stage 3: Locked
    if (friction.stage === 3) {
      pauseAllVideos(true);
      if (settings.hardAction === "redirect") {
        if (!redirectPending) {
          redirectPending = true;
          sendMsg({ type: "REDIRECT_BLOCKED" });
        }
      } else {
        showLockOverlay(snapshot);
      }
      return;
    }

    redirectPending = false;

    uiRefs.lockOverlay.classList.remove("visible");

    // Stage 2: Mindful breathing pause (once per budget tier)
    if (friction.stage === 2 && breatheDismissedForLimit !== friction.effectiveReelLimit) {
      showBreatheOverlay(snapshot);
    } else if (friction.stage < 2) {
      hideAllOverlays();
    }
  }

  // Block scrolling/keyboard navigation when Lock Shield or Breathing Pause is up,
  // while shielding our reflection input from Instagram's own Spacebar/shortcut listeners
  function guardScrollEvents(e) {
    if (!isOverlayActive || !isReelsPath()) return;
    if (e.type === "keydown" || e.type === "keyup" || e.type === "keypress") {
      const path = e.composedPath ? e.composedPath() : [];
      if (path.some((el) => el && el.id === "rb-phrase-input")) {
        // Stop Instagram's global Spacebar handler from swallowing spaces,
        // without calling preventDefault() so native typing works cleanly.
        e.stopImmediatePropagation();
        return;
      }
      if (e.type === "keydown" && ["ArrowDown", "ArrowUp", "PageDown", "PageUp", "Space", " "].includes(e.key)) {
        e.preventDefault();
        e.stopImmediatePropagation();
      }
    } else {
      e.preventDefault();
      e.stopPropagation();
    }
  }
  window.addEventListener("wheel", guardScrollEvents, { passive: false, capture: true });
  window.addEventListener("keydown", guardScrollEvents, { capture: true });
  window.addEventListener("keyup", guardScrollEvents, { capture: true });
  window.addEventListener("keypress", guardScrollEvents, { capture: true });

  // Detect SPA navigation & reel changes
  async function checkRouteAndReel() {
    if (!currentSnapshot) {
      const snap = await sendMsg({ type: "GET_STATE", sync: true });
      if (snap) applyState(snap);
      return;
    }

    const path = window.location.pathname;
    if (path !== lastPathname) {
      lastPathname = path;
      applyState(currentSnapshot);
    }

    applyReelsNavHiding(currentSnapshot.settings);

    if (!isReelsPath(path) || !currentSnapshot.settings.enabled) return;

    if (currentSnapshot.friction.stage === 3) {
      applyState(currentSnapshot);
      return;
    }

    if (document.visibilityState !== "visible" || isOverlayActive) return;

    const reelKey = extractReelKey();
    if (reelKey && reelKey !== lastCountedReelKey) {
      lastCountedReelKey = reelKey;
      const snap = await sendMsg({ type: "RECORD_REEL", reelId: reelKey });
      if (snap) applyState(snap);
    }
  }

  // Track active watch seconds on Reels
  setInterval(async () => {
    await checkRouteAndReel();
    if (
      currentSnapshot &&
      currentSnapshot.settings.enabled &&
      isReelsPath() &&
      document.visibilityState === "visible" &&
      !isOverlayActive &&
      currentSnapshot.friction.stage < 3
    ) {
      const snap = await sendMsg({ type: "RECORD_SECONDS", secondsDelta: 1 });
      if (snap) applyState(snap);
    }
  }, 1000);

  // Hook SPA History transitions for instant reaction when user clicks Reels
  const origPush = history.pushState;
  const origReplace = history.replaceState;
  history.pushState = function (...args) {
    const res = origPush.apply(this, args);
    setTimeout(checkRouteAndReel, 120);
    return res;
  };
  history.replaceState = function (...args) {
    const res = origReplace.apply(this, args);
    setTimeout(checkRouteAndReel, 120);
    return res;
  };
  window.addEventListener("popstate", () => setTimeout(checkRouteAndReel, 120));

  // Observe DOM mutations so Instagram sidebar Reels button stays hidden
  const navObserver = new MutationObserver(() => {
    if (currentSnapshot?.settings) {
      applyReelsNavHiding(currentSnapshot.settings);
    }
  });
  navObserver.observe(document.documentElement, { childList: true, subtree: true });

  // Listen for live state updates pushed by background worker / web app
  chrome.runtime.onMessage.addListener((msg) => {
    if (msg?.type === "STATE_UPDATED" && msg.snapshot) {
      applyState(msg.snapshot);
    }
  });

  // Initial load
  sendMsg({ type: "GET_STATE", sync: true }).then((snap) => {
    if (snap) applyState(snap);
  });
})();
