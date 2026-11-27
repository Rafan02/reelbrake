/**
 * ReelBrake Companion Web App Controller
 * Connects Dashboard, Progressive Friction Rules, Live Simulator, and Chrome Extension status.
 */

import { createSimulator } from "./simulator.js";

const IS_EXTENSION_RUNTIME =
  typeof chrome !== "undefined" && Boolean(chrome.runtime && chrome.runtime.id);

const RING_CIRCUMFERENCE = 2 * Math.PI * 74;

const TAB_META = {
  dashboard: {
    title: "Attention Overview",
    subtitle: "Progressive friction that gently breaks the Instagram Reels loop before you lose an hour."
  },
  rules: {
    title: "Friction Rules & Schedule",
    subtitle: "Tune your daily Reels allowance, grayscale ramp, breathing pause, and quiet hours."
  },
  simulator: {
    title: "Live Reels Friction Simulator",
    subtitle: "Scroll mock Instagram Reels to preview every stage of ReelBrake in real time."
  },
  setup: {
    title: "Chrome Extension Setup",
    subtitle: "Load the companion Manifest V3 extension so ReelBrake actively protects instagram.com/reels."
  }
};

let snapshot = null;
let formDirty = false;
let editableAlternatives = [];
let toastTimer = null;
let simulator = null;

function formatTime(totalSec) {
  const s = Math.max(0, Math.floor(totalSec || 0));
  const m = Math.floor(s / 60);
  const r = s % 60;
  return `${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`;
}

function formatAgo(timestampMs) {
  if (!timestampMs) return "never";
  const diff = Math.max(0, Math.floor((Date.now() - timestampMs) / 1000));
  if (diff < 5) return "just now";
  if (diff < 60) return `${diff}s ago`;
  if (diff < 3600) return `${Math.floor(diff / 60)}m ago`;
  return `${Math.floor(diff / 3600)}h ago`;
}

function showToast(msg) {
  const toast = document.getElementById("toast");
  toast.textContent = msg;
  toast.classList.add("visible");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.remove("visible"), 2600);
}

function sendExtensionMessage(payload) {
  return new Promise((resolve, reject) => {
    try {
      chrome.runtime.sendMessage(payload, (resp) => {
        if (chrome.runtime.lastError) {
          reject(new Error(chrome.runtime.lastError.message));
          return;
        }
        resolve(resp);
      });
    } catch (err) {
      reject(err);
    }
  });
}

async function api(path, method = "GET", body = null) {
  if (IS_EXTENSION_RUNTIME) {
    if (path === "/api/state") {
      return sendExtensionMessage({ type: "GET_STATE", sync: false });
    }
    if (path === "/api/settings") {
      return sendExtensionMessage({ type: "UPDATE_SETTINGS", patch: body || {} });
    }
    if (path === "/api/usage") {
      return sendExtensionMessage({
        type: "RECORD_USAGE",
        reelsDelta: body?.reelsDelta || 0,
        secondsDelta: body?.secondsDelta || 0,
        source: body?.source || "dashboard"
      });
    }
    if (path === "/api/action") {
      return sendExtensionMessage({
        type: "RECORD_ACTION",
        action: body?.action || "",
        detail: body?.detail || "",
        source: body?.source || "dashboard"
      });
    }
  }

  const opts = { method, headers: {} };
  if (body !== null) {
    opts.headers["Content-Type"] = "application/json";
    opts.body = JSON.stringify(body);
  }
  const res = await fetch(path, opts);
  if (!res.ok) throw new Error(`API ${path} failed (${res.status})`);
  return res.json();
}

function switchTab(tabId) {
  document.querySelectorAll(".nav-item").forEach((btn) => {
    const active = btn.dataset.tab === tabId;
    btn.classList.toggle("active", active);
    btn.setAttribute("aria-selected", String(active));
  });
  document.querySelectorAll(".tab-panel").forEach((panel) => {
    panel.classList.toggle("active", panel.id === `tab-${tabId}`);
  });
  const meta = TAB_META[tabId] || TAB_META.dashboard;
  document.getElementById("page-title").textContent = meta.title;
  document.getElementById("page-subtitle").textContent = meta.subtitle;
}

function renderExtensionStatus(ext) {
  const card = document.getElementById("ext-status-card");
  const title = document.getElementById("ext-status-title");
  const sub = document.getElementById("ext-status-sub");
  const badge = document.getElementById("setup-conn-badge");

  if (ext?.builtin) {
    card.classList.add("connected");
    title.textContent = "Extension Active (Built-in)";
    sub.textContent = `Running directly inside your browser extension • v${ext.version || "1.2.0"} (no local server required)`;
    badge.textContent = "Built-in & Active";
    badge.className = "stage-pill";
  } else if (ext?.connected) {
    card.classList.add("connected");
    title.textContent = "Chrome Extension Connected";
    sub.textContent = `Synced ${formatAgo(ext.lastSeenAt)} • v${ext.version || "1.2.0"}`;
    badge.textContent = "Connected & Syncing";
    badge.className = "stage-pill";
  } else {
    card.classList.remove("connected");
    title.textContent = "Extension Not Connected";
    sub.textContent = ext?.lastSeenAt
      ? `Last seen ${formatAgo(ext.lastSeenAt)}. Open Chrome or reload extension.`
      : "Load the unpacked extension in Chrome to protect instagram.com/reels.";
    badge.textContent = "Waiting for Extension";
    badge.className = "stage-pill fade";
  }
}

function renderDashboard(data) {
  const { settings, today, friction, history, events, extension } = data;
  renderExtensionStatus(extension);

  // Master switch
  document.getElementById("master-enabled").checked = Boolean(settings.enabled);
  document.getElementById("master-status-text").textContent = settings.enabled
    ? "Protecting instagram.com/reels"
    : "Protection paused";

  // Top stage pill
  const stageLabels = {
    paused: "Guard Paused",
    aware: "Stage 0 • Aware",
    fade: "Stage 1 • Grayscale Fade",
    breathe: "Stage 2 • Mindful Pause",
    locked: friction.quietHoursActive ? "Quiet Hours Lock" : "Stage 3 • Brake Engaged"
  };
  const topPill = document.getElementById("top-stage-pill");
  topPill.className = `stage-pill ${friction.stageName}`;
  topPill.textContent = stageLabels[friction.stageName] || friction.stageName;

  // Hero ring & headlines
  const headlines = {
    paused: "Guard is temporarily paused",
    aware: "Calm & in control",
    fade: "Color fading to slow the scroll",
    breathe: "Breathing pause threshold reached",
    locked: friction.quietHoursActive ? "Quiet hours are protecting your rest" : "Daily Reels budget complete"
  };
  document.getElementById("hero-headline").textContent = headlines[friction.stageName] || "Calm & in control";

  const ring = document.getElementById("dash-ring");
  const ringColor =
    friction.stage === 3 ? "#e47d65" : friction.stage >= 1 ? "#f2b362" : "#7ecea0";
  const ringGlow =
    friction.stage === 3
      ? "rgba(228, 125, 101, 0.22)"
      : friction.stage >= 1
      ? "rgba(242, 179, 98, 0.2)"
      : "rgba(126, 206, 160, 0.16)";
  ring.style.stroke = ringColor;
  ring.closest(".ring-container")?.style.setProperty("--ring-glow", ringGlow);
  const pct = Math.max(0, Math.min(100, friction.progressPercent));
  ring.style.opacity = pct > 0 ? "1" : "0";
  ring.style.strokeDashoffset = String(RING_CIRCUMFERENCE * (1 - pct / 100));

  document.getElementById("dash-reels-ratio").textContent = `${today.reelsWatched} / ${friction.effectiveReelLimit}`;
  document.getElementById("dash-time-ratio").textContent = `${formatTime(today.secondsWatched)} / ${formatTime(friction.effectiveSecondLimit)}`;
  document.getElementById("dash-pct").textContent = `${Math.round(pct)}%`;
  document.getElementById("dash-sat").textContent = `${Math.max(5, Math.round((1 - friction.grayscale) * 100))}%`;
  document.getElementById("dash-wins").textContent = `${today.steppedAwayCount}×`;
  document.getElementById("dash-breathes").textContent = `${today.breathePausesCompleted}×`;
  document.getElementById("dash-intention").textContent = `"${settings.intention}"`;

  // Pipeline active step
  document.getElementById("pipe-gray-at").textContent = `${settings.grayscaleAtPercent}%`;
  document.getElementById("pipe-breathe-at").textContent = `${settings.breatheAtPercent}%`;
  document.getElementById("pipe-hard-desc").textContent =
    settings.hardAction === "redirect"
      ? "Redirects /reels/ to your calm reset page while keeping DMs and regular feed open."
      : "Locks the Reels viewport with an unskippable focus shield and muted playback.";

  document.querySelectorAll("#friction-pipeline .pipe-step").forEach((step) => {
    const stageNum = Number(step.dataset.stage);
    step.classList.toggle("active", settings.enabled && stageNum === friction.stage);
    step.classList.toggle("done", settings.enabled && stageNum < friction.stage);
  });

  // 7-day chart with subtle daily-cap reference line
  document.getElementById("chart-limit-label").textContent = `Daily cap: ${settings.dailyReelLimit} reels`;
  const chart = document.getElementById("weekly-chart");
  const maxVal = Math.max(settings.dailyReelLimit, ...history.map((d) => d.reelsWatched), 1);
  const capBottomPx = Math.round(24 + (settings.dailyReelLimit / maxVal) * 126);
  const capLineHtml = `<div class="chart-cap-line" style="bottom:${capBottomPx}px" title="Daily cap: ${settings.dailyReelLimit} reels"></div>`;
  chart.innerHTML =
    capLineHtml +
    history
      .map((d, i) => {
        const h = Math.max(4, Math.round((d.reelsWatched / maxVal) * 100));
        const isToday = i === history.length - 1;
        const isOver = d.reelsWatched >= settings.dailyReelLimit;
        return `
          <div class="bar-col ${isToday ? "today" : ""}" title="${d.date}: ${d.reelsWatched} reels (${formatTime(d.secondsWatched)})">
            <span class="bar-val">${d.reelsWatched}</span>
            <div class="bar-track">
              <div class="bar-fill ${isOver ? "over" : ""}" style="height:${d.reelsWatched === 0 ? 0 : h}%"></div>
            </div>
            <span class="bar-day">${isToday ? "Today" : d.label}</span>
          </div>
        `;
      })
      .join("");

  // Events list with subtle colored status dots
  const eventList = document.getElementById("event-list");
  if (!events.length) {
    eventList.innerHTML = `<li class="event-empty">No Reels activity logged yet today. Open Instagram Reels or test in the Live Simulator.</li>`;
  } else {
    const dotTone = (kind) => {
      if (kind === "stepped_away" || kind === "breathe_completed") return "win";
      if (kind === "brake_engaged") return "lock";
      if (kind === "grayscale_started" || kind === "breathe_triggered" || kind === "emergency_unlock") return "warn";
      return "info";
    };
    eventList.innerHTML = events
      .slice(0, 12)
      .map(
        (ev) => `
        <li class="event-item">
          <span class="event-main">
            <span class="event-dot ${dotTone(ev.kind)}" aria-hidden="true"></span>
            <span>${ev.detail || ev.kind}</span>
          </span>
          <small>${ev.source} • ${formatAgo(ev.timestamp)}</small>
        </li>`
      )
      .join("");
  }
}

function renderAlternativesEditor() {
  const list = document.getElementById("alt-editor-list");
  list.innerHTML = "";
  editableAlternatives.forEach((alt, idx) => {
    const row = document.createElement("div");
    row.className = "alt-chip";
    row.innerHTML = `<span>${alt.label}</span><button type="button" class="alt-remove" aria-label="Remove">×</button>`;
    row.querySelector(".alt-remove").addEventListener("click", () => {
      editableAlternatives.splice(idx, 1);
      formDirty = true;
      renderAlternativesEditor();
    });
    list.appendChild(row);
  });
}

function hydrateRulesForm(settings) {
  if (formDirty) return;
  const setVal = (id, val) => {
    const node = document.getElementById(id);
    if (!node) return;
    if (node.type === "checkbox") node.checked = Boolean(val);
    else node.value = val ?? "";
  };

  setVal("input-reel-limit", settings.dailyReelLimit);
  setVal("input-minute-limit", settings.dailyMinuteLimit);
  setVal("input-gray-pct", settings.grayscaleAtPercent);
  setVal("input-breathe-pct", settings.breatheAtPercent);
  setVal("input-breathe-sec", settings.breatheDurationSec);
  setVal("input-hard-action", settings.hardAction);
  setVal("input-hide-nav", settings.hideReelsNav);
  setVal("input-strict-mode", settings.strictMode);
  setVal("input-max-unlocks", settings.maxEmergencyUnlocksPerDay ?? 2);
  setVal("input-phrase", settings.emergencyPhrase);
  setVal("input-quiet-enabled", settings.quietHoursEnabled);
  setVal("input-quiet-start", settings.quietStart);
  setVal("input-quiet-end", settings.quietEnd);
  setVal("input-intention", settings.intention);

  editableAlternatives = (settings.alternatives || []).map((a) => ({ ...a }));
  renderAlternativesEditor();
  syncSliderOutputs();
}

function syncSliderOutputs() {
  const sliders = [
    ["input-reel-limit", "out-reel-limit", " reels"],
    ["input-minute-limit", "out-minute-limit", " min"],
    ["input-gray-pct", "out-gray-pct", "%"],
    ["input-breathe-pct", "out-breathe-pct", "%"],
    ["input-breathe-sec", "out-breathe-sec", " sec"],
    ["input-max-unlocks", "out-max-unlocks", " / day"]
  ];
  sliders.forEach(([inputId, outId, suffix]) => {
    const input = document.getElementById(inputId);
    const out = document.getElementById(outId);
    if (!input || !out) return;
    out.textContent = `${input.value}${suffix}`;
    const min = Number(input.min || 0);
    const max = Number(input.max || 100);
    const val = Number(input.value || 0);
    const pct = max > min ? ((val - min) / (max - min)) * 100 : 0;
    input.style.setProperty("--fill", `${Math.max(0, Math.min(100, pct))}%`);
  });
}

async function refreshState() {
  try {
    snapshot = await api("/api/state");
    renderDashboard(snapshot);
    hydrateRulesForm(snapshot.settings);
    simulator?.render();
  } catch (err) {
    console.error("Failed to fetch ReelBrake state:", err);
  }
}

async function init() {
  // Navigation tabs
  document.querySelectorAll(".nav-item").forEach((btn) => {
    btn.addEventListener("click", () => switchTab(btn.dataset.tab));
  });
  document.querySelectorAll("[data-jump]").forEach((btn) => {
    btn.addEventListener("click", () => switchTab(btn.dataset.jump));
  });
  document.getElementById("btn-top-simulate").addEventListener("click", () => switchTab("simulator"));

  // Master toggle
  document.getElementById("master-enabled").addEventListener("change", async (e) => {
    snapshot = await api("/api/settings", "POST", { enabled: e.target.checked, _source: "web" });
    renderDashboard(snapshot);
    simulator?.render();
    showToast(e.target.checked ? "ReelBrake protection enabled" : "ReelBrake protection paused");
  });

  // Top Lock Reels Now
  document.getElementById("btn-top-lock").addEventListener("click", async () => {
    if (!snapshot) return;
    const needed = Math.max(0, snapshot.friction.effectiveReelLimit - snapshot.today.reelsWatched);
    if (needed > 0) {
      snapshot = await api("/api/usage", "POST", { reelsDelta: needed, source: "web" });
    } else {
      snapshot = await api("/api/action", "POST", { action: "block_triggered", detail: "Manual lock engaged from web app", source: "web" });
    }
    renderDashboard(snapshot);
    showToast("Reels locked for today — synced to extension");
  });

  // Rules form interactions
  const rulesForm = document.getElementById("rules-form");
  rulesForm.addEventListener("input", () => {
    formDirty = true;
    syncSliderOutputs();
  });

  document.getElementById("btn-add-alt").addEventListener("click", () => {
    const input = document.getElementById("input-new-alt");
    const label = input.value.trim();
    if (!label) return;
    editableAlternatives.push({ id: `alt-${Date.now()}`, label, duration: "2 min" });
    input.value = "";
    formDirty = true;
    renderAlternativesEditor();
  });

  rulesForm.addEventListener("submit", async (e) => {
    e.preventDefault();
    const patch = {
      dailyReelLimit: Number(document.getElementById("input-reel-limit").value),
      dailyMinuteLimit: Number(document.getElementById("input-minute-limit").value),
      grayscaleAtPercent: Number(document.getElementById("input-gray-pct").value),
      breatheAtPercent: Number(document.getElementById("input-breathe-pct").value),
      breatheDurationSec: Number(document.getElementById("input-breathe-sec").value),
      hardAction: document.getElementById("input-hard-action").value,
      hideReelsNav: document.getElementById("input-hide-nav").checked,
      strictMode: document.getElementById("input-strict-mode").checked,
      maxEmergencyUnlocksPerDay: Number(document.getElementById("input-max-unlocks").value),
      emergencyPhrase: document.getElementById("input-phrase").value.trim(),
      quietHoursEnabled: document.getElementById("input-quiet-enabled").checked,
      quietStart: document.getElementById("input-quiet-start").value,
      quietEnd: document.getElementById("input-quiet-end").value,
      intention: document.getElementById("input-intention").value.trim(),
      alternatives: editableAlternatives,
      _source: "web"
    };
    snapshot = await api("/api/settings", "POST", patch);
    formDirty = false;
    renderDashboard(snapshot);
    hydrateRulesForm(snapshot.settings);
    simulator?.render();
    showToast("Friction rules saved & ready for Chrome Extension");
  });

  // Copy extension path
  document.getElementById("btn-copy-path").addEventListener("click", async () => {
    const pathText = document.getElementById("ext-folder-path").textContent.trim();
    try {
      await navigator.clipboard.writeText(pathText);
      showToast("Extension path copied to clipboard");
    } catch {
      showToast("Select and copy the path shown");
    }
  });

  // Load initial state first, then boot Simulator
  await refreshState();

  simulator = createSimulator({
    getSettings: () => snapshot?.settings || {
      enabled: true,
      dailyReelLimit: 10,
      dailyMinuteLimit: 6,
      grayscaleAtPercent: 50,
      breatheAtPercent: 80,
      breatheDurationSec: 10,
      hardAction: "redirect",
      strictMode: false,
      emergencyPhrase: "I am choosing to keep scrolling instead of my real priorities",
      emergencyExtraReels: 3,
      emergencyExtraMinutes: 2,
      intention: "Check DMs and close Instagram — protect my focus."
    },
    onSyncUsage: async (reelsDelta, secondsDelta, reelId) => {
      snapshot = await api("/api/usage", "POST", {
        reelsDelta,
        secondsDelta,
        reelId,
        source: "simulator"
      });
      renderDashboard(snapshot);
    },
    onSyncAction: async (action, detail) => {
      snapshot = await api("/api/action", "POST", { action, detail, source: "simulator" });
      renderDashboard(snapshot);
    },
    showToast
  });

  // Poll every 2.5s so live Instagram extension activity appears automatically
  setInterval(refreshState, 2500);
}

init();
