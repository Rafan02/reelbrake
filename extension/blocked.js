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

let currentSnap = null;

function render(snap) {
  if (!snap) return;
  currentSnap = snap;
  const { settings, today, friction } = snap;

  document.getElementById("reason-pill").textContent = friction.quietHoursActive
    ? "Quiet Hours Active"
    : "Stage 3 • Reels Brake Engaged";
  document.getElementById("headline").textContent = friction.quietHoursActive
    ? "Reels are resting tonight."
    : "You stopped the scroll.";
  document.getElementById("subtitle").textContent = friction.quietHoursActive
    ? `Quiet hours (${settings.quietStart}–${settings.quietEnd}) keep Instagram Reels closed while leaving DMs open.`
    : `Your daily budget (${friction.effectiveReelLimit} reels / ${Math.round(friction.effectiveSecondLimit / 60)} min) is complete. Give your dopamine system a quiet break.`;

  document.getElementById("intention-box").textContent = `"${settings.intention || "Protect your focus."}"`;
  document.getElementById("stat-reels").textContent = `${today.reelsWatched} / ${friction.effectiveReelLimit}`;
  document.getElementById("stat-time").textContent = formatTime(today.secondsWatched);
  document.getElementById("stat-wins").textContent = `${today.steppedAwayCount}×`;

  const altList = document.getElementById("alt-list");
  altList.innerHTML = "";
  (settings.alternatives || []).forEach((alt) => {
    const btn = document.createElement("button");
    btn.className = "alt-item";
    btn.innerHTML = `<span>${alt.label}</span><small>${alt.duration || "2 min"}</small>`;
    btn.addEventListener("click", async () => {
      btn.classList.add("done");
      btn.querySelector("small").textContent = "Nice choice ✓";
      await sendMsg({ type: "RECORD_ACTION", action: "step_away", detail: `Picked alternative: ${alt.label}` });
    });
    altList.appendChild(btn);
  });

  const unlockArea = document.getElementById("unlock-area");
  const toggleBtn = document.getElementById("toggle-unlock");
  const unlockForm = document.getElementById("unlock-form");
  const submitBtn = document.getElementById("unlock-submit");
  const unlocksRemaining = Number(friction.emergencyUnlocksRemaining ?? 0);
  const maxUnlocks = Number(friction.maxEmergencyUnlocksPerDay ?? settings.maxEmergencyUnlocksPerDay ?? 2);
  const unlocksUsed = Number(friction.emergencyUnlocksUsed ?? today.emergencyUnlocks ?? 0);

  if (settings.strictMode || friction.quietHoursActive) {
    unlockArea.style.display = "none";
  } else if (unlocksRemaining <= 0) {
    unlockArea.style.display = "block";
    unlockForm.classList.remove("open");
    toggleBtn.disabled = true;
    toggleBtn.style.textDecoration = "none";
    toggleBtn.style.cursor = "default";
    toggleBtn.textContent = `Daily extension limit reached (${unlocksUsed}/${maxUnlocks} used) — Reels reset at midnight.`;
  } else {
    unlockArea.style.display = "block";
    toggleBtn.disabled = false;
    toggleBtn.style.textDecoration = "underline";
    toggleBtn.style.cursor = "pointer";
    toggleBtn.textContent = `Need an intentional extension? (${unlocksRemaining} of ${maxUnlocks} left today)`;
    document.getElementById("phrase-text").textContent = settings.emergencyPhrase;
    submitBtn.textContent = `Unlock +${settings.emergencyExtraReels || 3} reels / +${settings.emergencyExtraMinutes || 2} min`;
  }
}

async function init() {
  const snap = await sendMsg({ type: "GET_STATE", sync: true });
  render(snap);

  document.getElementById("open-dashboard").addEventListener("click", async () => {
    await sendMsg({ type: "OPEN_DASHBOARD" });
  });

  document.getElementById("toggle-unlock").addEventListener("click", (e) => {
    if (e.currentTarget.disabled) return;
    document.getElementById("unlock-form").classList.toggle("open");
  });

  const input = document.getElementById("phrase-input");
  const phraseBox = document.getElementById("phrase-text");
  const statusEl = document.getElementById("phrase-status");
  const submit = document.getElementById("unlock-submit");

  const blockPaste = (e) => {
    e.preventDefault();
    if (statusEl) {
      statusEl.className = "phrase-status error";
      statusEl.textContent = "Copy & paste is disabled — type the phrase manually to pause and reflect.";
    }
  };
  input.addEventListener("paste", blockPaste);
  input.addEventListener("drop", blockPaste);
  phraseBox.addEventListener("copy", (e) => e.preventDefault());
  phraseBox.addEventListener("cut", (e) => e.preventDefault());

  input.addEventListener("input", () => {
    const target = (currentSnap?.settings?.emergencyPhrase || "").trim();
    const entered = input.value;
    const normTarget = target.toLowerCase();
    const matched = Boolean(normTarget) && entered.trim().toLowerCase() === normTarget;
    submit.disabled = !matched;

    if (!statusEl) return;
    if (!entered) {
      statusEl.className = "phrase-status";
      statusEl.textContent = "Type manually — copy & paste is disabled.";
    } else if (matched) {
      statusEl.className = "phrase-status ok";
      statusEl.textContent = "Phrase matched — ready to unlock.";
    } else if (normTarget.startsWith(entered.toLowerCase())) {
      statusEl.className = "phrase-status";
      statusEl.textContent = `${entered.length} / ${target.length} characters matched`;
    } else {
      statusEl.className = "phrase-status error";
      statusEl.textContent = "Doesn't match yet — check spelling and spaces.";
    }
  });

  submit.addEventListener("click", async () => {
    if (submit.disabled) return;
    await sendMsg({ type: "RECORD_ACTION", action: "emergency_unlock", detail: "Unlocked from calm focus page" });
    window.location.href = "https://www.instagram.com/reels/";
  });
}

init();
