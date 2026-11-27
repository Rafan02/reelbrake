/**
 * Interactive Instagram Web Reels Simulator
 * Runs the exact same progressive-friction math as the Chrome extension so the user
 * can preview Stage 0 -> Stage 1 (Grayscale) -> Stage 2 (Breathing) -> Stage 3 (Lock).
 */

const MOCK_REELS = [
  {
    code: "Cx9Espresso01",
    creator: "@ambient.craft",
    caption: "Late-night espresso pour in 120fps slow motion ✨ #coffee #asmr",
    audio: "♫ Original Audio — lo-fi tape loop",
    bg: "linear-gradient(155deg, #ff5e7e 0%, #f59e0b 48%, #7c3aed 100%)"
  },
  {
    code: "Cx9TokyoRain2",
    creator: "@neon.walks",
    caption: "Shibuya neon reflections right after midnight rain 🌧️",
    audio: "♫ Midnight Synth — citypop edit",
    bg: "linear-gradient(155deg, #06b6d4 0%, #3b82f6 48%, #ec4899 100%)"
  },
  {
    code: "Cx9PastaHack3",
    creator: "@thirtysec.chef",
    caption: "3-ingredient crispy chili garlic noodles you can make in 6 minutes 🔥",
    audio: "♫ Kitchen Groove — viral remix",
    bg: "linear-gradient(155deg, #ef4444 0%, #f97316 50%, #eab308 100%)"
  },
  {
    code: "Cx9DeskSetup4",
    creator: "@minimal.desks",
    caption: "Warm walnut desk makeover with hidden cable tray + monitor lightbar",
    audio: "♫ Soft Rhodes — focus beats",
    bg: "linear-gradient(155deg, #10b981 0%, #0ea5e9 52%, #6366f1 100%)"
  },
  {
    code: "Cx9GoldenPup5",
    creator: "@paws.daily",
    caption: "Wait for the head tilt at 0:04 😭🐾",
    audio: "♫ Happy Ukulele — trending",
    bg: "linear-gradient(155deg, #f59e0b 0%, #ec4899 50%, #8b5cf6 100%)"
  },
  {
    code: "Cx9AlpsTrail6",
    creator: "@ridge.runner",
    caption: "Sunrise above the cloud sea in the Dolomites ⛰️",
    audio: "♫ Alpine Horizon — cinematic",
    bg: "linear-gradient(155deg, #22c55e 0%, #14b8a6 48%, #2563eb 100%)"
  }
];

function formatTime(sec) {
  const s = Math.max(0, Math.floor(sec));
  const m = Math.floor(s / 60);
  const r = s % 60;
  return `${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`;
}

export function computeClientFriction(settings, reelsWatched, secondsWatched, extraReels = 0, extraMinutes = 0) {
  const reelLimit = Math.max(1, Number(settings.dailyReelLimit || 10)) + extraReels;
  const minuteLimit = Math.max(1, Number(settings.dailyMinuteLimit || 6)) + extraMinutes;
  const secondLimit = minuteLimit * 60;

  const progressRatio = Math.max(reelsWatched / reelLimit, secondsWatched / secondLimit);
  const progressPercent = Math.round(Math.min(progressRatio * 100, 100) * 10) / 10;

  const grayAt = Math.max(10, Math.min(90, Number(settings.grayscaleAtPercent || 50)));
  const breatheAt = Math.max(grayAt + 5, Math.min(98, Number(settings.breatheAtPercent || 80)));

  let stage = 0;
  let stageName = "aware";
  let grayscale = 0;

  if (!settings.enabled) {
    stage = 0;
    stageName = "paused";
  } else if (progressRatio >= 1) {
    stage = 3;
    stageName = "locked";
    grayscale = 1;
  } else if (progressPercent >= breatheAt) {
    stage = 2;
    stageName = "breathe";
    grayscale = Math.min(0.95, Math.max(0.35, (progressPercent - grayAt) / Math.max(1, 100 - grayAt)));
  } else if (progressPercent >= grayAt) {
    stage = 1;
    stageName = "fade";
    grayscale = Math.min(0.9, Math.max(0.18, (progressPercent - grayAt) / Math.max(1, 100 - grayAt)));
  }

  return {
    stage,
    stageName,
    progressPercent,
    grayscale,
    effectiveReelLimit: reelLimit,
    effectiveSecondLimit: secondLimit
  };
}

export function createSimulator({ getSettings, onSyncUsage, onSyncAction, showToast }) {
  let simReels = 0;
  let simSeconds = 0;
  let simExtraReels = 0;
  let simExtraMinutes = 0;
  let simUnlocksUsed = 0;
  let reelIndex = 0;
  let breatheDismissedForLimit = -1;
  let breatheInterval = null;
  let overlayOpen = false;

  const el = {
    sandbox: document.getElementById("sim-sandbox"),
    stageLabel: document.getElementById("sim-stage-label"),
    grayLabel: document.getElementById("sim-gray-label"),
    reelsLabel: document.getElementById("sim-reels-label"),
    timeLabel: document.getElementById("sim-time-label"),
    url: document.getElementById("sim-url"),
    viewport: document.getElementById("sim-viewport"),
    surface: document.getElementById("sim-reel-surface"),
    progressBar: document.getElementById("sim-reel-progress-bar"),
    bg: document.getElementById("sim-reel-bg"),
    creator: document.getElementById("sim-creator"),
    caption: document.getElementById("sim-caption"),
    audio: document.getElementById("sim-audio"),
    pill: document.getElementById("sim-pill"),
    pillTitle: document.getElementById("sim-pill-title"),
    pillSub: document.getElementById("sim-pill-sub"),
    pillExit: document.getElementById("sim-pill-exit"),
    breatheOverlay: document.getElementById("sim-breathe-overlay"),
    breatheDesc: document.getElementById("sim-breathe-desc"),
    breathPhase: document.getElementById("sim-breath-phase"),
    breathTimer: document.getElementById("sim-breath-timer"),
    breatheLeave: document.getElementById("sim-breathe-leave"),
    breatheContinue: document.getElementById("sim-breathe-continue"),
    lockOverlay: document.getElementById("sim-lock-overlay"),
    lockDesc: document.getElementById("sim-lock-desc"),
    lockIntention: document.getElementById("sim-lock-intention"),
    lockReset: document.getElementById("sim-lock-reset"),
    unlockWrap: document.getElementById("sim-unlock-wrap"),
    unlockToggle: document.getElementById("sim-unlock-toggle"),
    unlockPanel: document.getElementById("sim-unlock-panel"),
    phraseBox: document.getElementById("sim-phrase-box"),
    phraseInput: document.getElementById("sim-phrase-input"),
    phraseStatus: document.getElementById("sim-phrase-status"),
    phraseSubmit: document.getElementById("sim-phrase-submit"),
    winOverlay: document.getElementById("sim-win-overlay"),
    winAgain: document.getElementById("sim-win-again"),
    btnNext: document.getElementById("sim-next-reel"),
    btnTime: document.getElementById("sim-add-time"),
    btnReset: document.getElementById("sim-reset")
  };

  function clearBreatheTimer() {
    if (breatheInterval) {
      clearInterval(breatheInterval);
      breatheInterval = null;
    }
  }

  function renderMockReel(animate = false) {
    const item = MOCK_REELS[reelIndex % MOCK_REELS.length];
    if (animate) {
      el.surface.classList.add("switching");
      setTimeout(() => el.surface.classList.remove("switching"), 160);
    }
    el.url.textContent = `instagram.com/reels/${item.code}/`;
    el.bg.style.background = item.bg;
    el.creator.textContent = item.creator;
    el.caption.textContent = item.caption;
    el.audio.textContent = item.audio;
    if (el.progressBar) {
      el.progressBar.style.width = `${22 + ((reelIndex * 19) % 68)}%`;
    }
  }

  function openBreathe(settings, friction) {
    if (el.breatheOverlay.classList.contains("visible")) return;
    overlayOpen = true;
    const duration = Math.max(4, Number(settings.breatheDurationSec || 10));
    let elapsed = 0;
    el.breatheDesc.textContent = `You've scrolled ${simReels} of ${friction.effectiveReelLimit} reels (${formatTime(simSeconds)}). Notice whether you're still watching intentionally.`;
    el.breathPhase.textContent = "Inhale…";
    el.breathTimer.textContent = `${duration}s remaining`;
    el.breatheContinue.disabled = true;
    el.breatheContinue.textContent = `Finish remaining budget (${duration}s)`;
    el.breatheOverlay.classList.add("visible");

    clearBreatheTimer();
    breatheInterval = setInterval(() => {
      elapsed += 1;
      const rem = Math.max(0, duration - elapsed);
      el.breathPhase.textContent = elapsed % 8 < 4 ? "Inhale…" : "Exhale…";
      if (rem > 0) {
        el.breathTimer.textContent = `${rem}s remaining`;
        el.breatheContinue.textContent = `Finish remaining budget (${rem}s)`;
      } else {
        clearBreatheTimer();
        el.breathTimer.textContent = "Countdown complete";
        el.breatheContinue.disabled = false;
        el.breatheContinue.textContent = "Finish remaining budget";
      }
    }, 1000);
  }

  function render() {
    const settings = getSettings();
    const friction = computeClientFriction(settings, simReels, simSeconds, simExtraReels, simExtraMinutes);

    const stageNames = {
      paused: "Paused",
      aware: "Stage 0 • Aware",
      fade: "Stage 1 • Grayscale Fade",
      breathe: "Stage 2 • Mindful Breathe",
      locked: "Stage 3 • Brake Locked"
    };

    el.stageLabel.textContent = stageNames[friction.stageName] || friction.stageName;
    el.grayLabel.textContent = `${Math.round(friction.grayscale * 100)}%`;
    el.reelsLabel.textContent = `${simReels} / ${friction.effectiveReelLimit}`;
    el.timeLabel.textContent = formatTime(simSeconds);

    // Apply grayscale to mock reel surface
    const sat = Math.max(0.08, 1 - friction.grayscale * 0.92).toFixed(2);
    el.surface.style.filter = friction.grayscale > 0
      ? `grayscale(${friction.grayscale.toFixed(2)}) saturate(${sat})`
      : "none";

    // Update corner pill
    el.pill.className = `sim-pill ${friction.stageName}`;
    el.pillTitle.textContent = `Reel ${simReels} / ${friction.effectiveReelLimit}`;
    el.pillSub.textContent = `${formatTime(simSeconds)} / ${formatTime(friction.effectiveSecondLimit)} • ${
      friction.stage === 1 ? `Fading ${Math.round(friction.grayscale * 100)}%` : friction.stageName
    }`;

    if (friction.stage === 3) {
      clearBreatheTimer();
      overlayOpen = true;
      el.breatheOverlay.classList.remove("visible");
      el.lockOverlay.classList.add("visible");
      el.lockDesc.textContent = `Daily budget (${friction.effectiveReelLimit} reels / ${Math.round(friction.effectiveSecondLimit / 60)} min) reached. Mode: ${
        settings.hardAction === "redirect" ? "Calm Focus Redirect" : "Lock Shield Overlay"
      }.`;
      el.lockIntention.textContent = `"${settings.intention || "Protect my focus."}"`;
      const maxUnlocks = Math.max(1, Number(settings.maxEmergencyUnlocksPerDay ?? 2));
      const remainingUnlocks = Math.max(0, maxUnlocks - simUnlocksUsed);
      el.unlockWrap.style.display = settings.strictMode ? "none" : "block";
      if (remainingUnlocks <= 0) {
        el.unlockPanel.classList.remove("open");
        el.unlockToggle.disabled = true;
        el.unlockToggle.textContent = `Daily extension limit reached (${simUnlocksUsed}/${maxUnlocks} used)`;
      } else {
        el.unlockToggle.disabled = false;
        el.unlockToggle.textContent = `Need an intentional extension? (${remainingUnlocks} of ${maxUnlocks} left)`;
        el.phraseBox.textContent = settings.emergencyPhrase;
        el.phraseSubmit.textContent = `Unlock +${settings.emergencyExtraReels || 3} reels / +${settings.emergencyExtraMinutes || 2} min`;
      }
      return;
    }

    el.lockOverlay.classList.remove("visible");

    if (friction.stage === 2 && breatheDismissedForLimit !== friction.effectiveReelLimit) {
      openBreathe(settings, friction);
    } else if (friction.stage < 2) {
      clearBreatheTimer();
      el.breatheOverlay.classList.remove("visible");
      if (!el.winOverlay.classList.contains("visible")) {
        overlayOpen = false;
      }
    }
  }

  async function advanceReel() {
    if (overlayOpen) return;
    reelIndex += 1;
    simReels += 1;
    simSeconds += 12;
    renderMockReel(true);
    if (!el.sandbox.checked) {
      await onSyncUsage(1, 12, MOCK_REELS[reelIndex % MOCK_REELS.length].code);
    }
    render();
  }

  async function addWatchTime(deltaSec = 45) {
    if (overlayOpen) return;
    simSeconds += deltaSec;
    if (!el.sandbox.checked) {
      await onSyncUsage(0, deltaSec, null);
    }
    render();
  }

  function reset() {
    clearBreatheTimer();
    simReels = 0;
    simSeconds = 0;
    simExtraReels = 0;
    simExtraMinutes = 0;
    simUnlocksUsed = 0;
    breatheDismissedForLimit = -1;
    overlayOpen = false;
    el.breatheOverlay.classList.remove("visible");
    el.lockOverlay.classList.remove("visible");
    el.winOverlay.classList.remove("visible");
    el.unlockPanel.classList.remove("open");
    el.phraseInput.value = "";
    el.phraseSubmit.disabled = true;
    if (el.phraseStatus) {
      el.phraseStatus.className = "sim-phrase-status";
      el.phraseStatus.textContent = "Type manually — copy & paste is disabled.";
    }
    renderMockReel();
    render();
  }

  // Event wiring
  el.btnNext.addEventListener("click", advanceReel);
  el.btnTime.addEventListener("click", () => addWatchTime(45));
  el.btnReset.addEventListener("click", () => {
    reset();
    showToast("Simulator reset");
  });

  el.viewport.addEventListener("wheel", (e) => {
    if (overlayOpen) return;
    if (e.deltaY > 25) {
      e.preventDefault();
      advanceReel();
    }
  }, { passive: false });

  el.viewport.addEventListener("keydown", (e) => {
    const targetTag = e.target && e.target.tagName ? e.target.tagName.toUpperCase() : "";
    if (overlayOpen || targetTag === "INPUT" || targetTag === "TEXTAREA" || targetTag === "SELECT" || e.target?.isContentEditable) {
      return;
    }
    if (e.key === "ArrowDown" || e.key === " ") {
      e.preventDefault();
      advanceReel();
    }
  });

  // Never let key events inside the reflection input bubble to viewport shortcuts
  ["keydown", "keyup", "keypress"].forEach((evtName) => {
    el.phraseInput.addEventListener(evtName, (e) => {
      e.stopPropagation();
    });
  });

  // Disable copy & paste so reflection must actually be typed
  const blockPaste = (e) => {
    e.preventDefault();
    if (el.phraseStatus) {
      el.phraseStatus.className = "sim-phrase-status error";
      el.phraseStatus.textContent = "Copy & paste is disabled — type the sentence manually to pause and reflect.";
    }
  };
  el.phraseInput.addEventListener("paste", blockPaste);
  el.phraseInput.addEventListener("drop", blockPaste);
  el.phraseBox.addEventListener("copy", (e) => e.preventDefault());
  el.phraseBox.addEventListener("cut", (e) => e.preventDefault());

  el.pillExit.addEventListener("click", async () => {
    clearBreatheTimer();
    overlayOpen = true;
    el.breatheOverlay.classList.remove("visible");
    el.winOverlay.classList.add("visible");
    if (!el.sandbox.checked) {
      await onSyncAction("step_away", "Stepped away from Live Simulator");
    }
  });

  el.breatheLeave.addEventListener("click", async () => {
    clearBreatheTimer();
    overlayOpen = true;
    el.breatheOverlay.classList.remove("visible");
    el.winOverlay.classList.add("visible");
    if (!el.sandbox.checked) {
      await onSyncAction("breathe_completed", "Completed simulator breathing pause");
      await onSyncAction("step_away", "Stepped away after breathing pause");
    }
  });

  el.breatheContinue.addEventListener("click", async () => {
    if (el.breatheContinue.disabled) return;
    const settings = getSettings();
    const friction = computeClientFriction(settings, simReels, simSeconds, simExtraReels, simExtraMinutes);
    breatheDismissedForLimit = friction.effectiveReelLimit;
    clearBreatheTimer();
    overlayOpen = false;
    el.breatheOverlay.classList.remove("visible");
    if (!el.sandbox.checked) {
      await onSyncAction("breathe_completed", "Completed simulator breathing pause");
    }
    render();
  });

  el.lockReset.addEventListener("click", reset);
  el.winAgain.addEventListener("click", reset);

  el.unlockToggle.addEventListener("click", () => {
    if (el.unlockToggle.disabled) return;
    el.unlockPanel.classList.toggle("open");
    if (el.unlockPanel.classList.contains("open")) el.phraseInput.focus();
  });

  el.phraseInput.addEventListener("input", () => {
    const target = (getSettings().emergencyPhrase || "").trim();
    const entered = el.phraseInput.value;
    const normTarget = target.toLowerCase();
    const normEntered = entered.trim().toLowerCase();
    const matched = Boolean(normTarget) && normEntered === normTarget;
    el.phraseSubmit.disabled = !matched;

    if (!el.phraseStatus) return;
    if (!entered) {
      el.phraseStatus.className = "sim-phrase-status";
      el.phraseStatus.textContent = "Type manually — copy & paste is disabled.";
    } else if (matched) {
      el.phraseStatus.className = "sim-phrase-status ok";
      el.phraseStatus.textContent = "Phrase matched — you can now unlock.";
    } else if (normTarget.startsWith(entered.toLowerCase())) {
      el.phraseStatus.className = "sim-phrase-status";
      el.phraseStatus.textContent = `${entered.length} / ${target.length} characters matched`;
    } else {
      el.phraseStatus.className = "sim-phrase-status error";
      el.phraseStatus.textContent = "Text doesn't match the sentence above yet — check spelling/spaces.";
    }
  });

  el.phraseSubmit.addEventListener("click", async () => {
    if (el.phraseSubmit.disabled) return;
    const settings = getSettings();
    const maxUnlocks = Math.max(1, Number(settings.maxEmergencyUnlocksPerDay ?? 2));
    if (simUnlocksUsed >= maxUnlocks) return;
    simUnlocksUsed += 1;
    simExtraReels += Number(settings.emergencyExtraReels || 3);
    simExtraMinutes += Number(settings.emergencyExtraMinutes || 2);
    el.phraseInput.value = "";
    el.phraseSubmit.disabled = true;
    el.unlockPanel.classList.remove("open");
    overlayOpen = false;
    el.lockOverlay.classList.remove("visible");
    if (!el.sandbox.checked) {
      await onSyncAction("emergency_unlock", "Unlocked simulator extension");
    }
    showToast(`Extension unlocked (+${settings.emergencyExtraReels || 3} reels)`);
    render();
  });

  renderMockReel();
  render();

  return { render, reset };
}
