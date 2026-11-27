const CIRCUMFERENCE = 2 * Math.PI * 50;

function formatTime(sec) {
  const s = Math.max(0, Math.floor(sec));
  const m = Math.floor(s / 60);
  const r = s % 60;
  return `${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`;
}

function sendMsg(payload) {
  return new Promise((resolve) => {
    chrome.runtime.sendMessage(payload, (resp) => resolve(resp || null));
  });
}

function render(snap) {
  if (!snap) return;
  const { settings, today, friction, companionConnected } = snap;

  document.getElementById("sync-status").textContent = companionConnected
    ? "Guard active • Synced with localhost"
    : "Guard active • Built-in Web App ready";

  const chip = document.getElementById("stage-chip");
  const dot = document.getElementById("status-dot");
  const ring = document.getElementById("ring-fill");

  chip.className = `stage-chip ${friction.stageName}`;
  const labels = {
    paused: "Paused",
    aware: "Stage 0 • Aware",
    fade: "Stage 1 • Fade",
    breathe: "Stage 2 • Breathe",
    locked: "Stage 3 • Locked"
  };
  chip.textContent = labels[friction.stageName] || friction.stageName;

  const color =
    friction.stage === 3 ? "#d96b52" : friction.stage >= 1 ? "#f2b362" : "#7ecea0";
  ring.style.stroke = color;
  dot.style.background = settings.enabled ? color : "#5a6360";

  const pct = Math.max(0, Math.min(100, friction.progressPercent));
  ring.style.opacity = pct > 0 ? "1" : "0";
  ring.style.strokeDashoffset = String(CIRCUMFERENCE * (1 - pct / 100));

  document.getElementById("reels-count").textContent =
    `${today.reelsWatched} / ${friction.effectiveReelLimit}`;
  document.getElementById("time-count").textContent =
    `${formatTime(today.secondsWatched)} / ${formatTime(friction.effectiveSecondLimit)}`;

  document.getElementById("toggle-enabled").checked = Boolean(settings.enabled);
  document.getElementById("toggle-hide-nav").checked = Boolean(settings.hideReelsNav);
  document.getElementById("toggle-strict").checked = Boolean(settings.strictMode);
}

async function init() {
  const snap = await sendMsg({ type: "GET_STATE", sync: true });
  render(snap);

  document.getElementById("toggle-enabled").addEventListener("change", async (e) => {
    const next = await sendMsg({ type: "UPDATE_SETTINGS", patch: { enabled: e.target.checked } });
    render(next);
  });

  document.getElementById("toggle-hide-nav").addEventListener("change", async (e) => {
    const next = await sendMsg({ type: "UPDATE_SETTINGS", patch: { hideReelsNav: e.target.checked } });
    render(next);
  });

  document.getElementById("toggle-strict").addEventListener("change", async (e) => {
    const next = await sendMsg({ type: "UPDATE_SETTINGS", patch: { strictMode: e.target.checked } });
    render(next);
  });

  document.getElementById("btn-dashboard").addEventListener("click", async () => {
    await sendMsg({ type: "OPEN_DASHBOARD" });
    window.close();
  });

  document.getElementById("btn-lock-now").addEventListener("click", async () => {
    const next = await sendMsg({ type: "LOCK_NOW" });
    render(next);
  });
}

init();
