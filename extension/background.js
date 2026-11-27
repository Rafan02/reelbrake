/**
 * ReelBrake Manifest V3 Background Service Worker
 * Stores full settings, 30-day history, and event log in chrome.storage.local
 * so the built-in Companion Web App (dashboard.html) ALWAYS works offline and
 * across restarts—while also syncing two-way if the optional localhost:4580
 * Python server is running.
 */

const COMPANION_ORIGIN = "http://127.0.0.1:4580";
const EXT_VERSION = chrome.runtime.getManifest().version;

const DEFAULT_SETTINGS = {
  enabled: true,
  dailyReelLimit: 10,
  dailyMinuteLimit: 6,
  grayscaleAtPercent: 50,
  breatheAtPercent: 80,
  breatheDurationSec: 10,
  hardAction: "redirect", // "redirect" | "overlay"
  strictMode: false,
  emergencyPhrase: "I am choosing to keep scrolling instead of my real priorities",
  emergencyExtraReels: 3,
  emergencyExtraMinutes: 2,
  maxEmergencyUnlocksPerDay: 2,
  hideReelsNav: true,
  hideFeedReels: false,
  quietHoursEnabled: false,
  quietStart: "22:30",
  quietEnd: "07:30",
  intention: "Check DMs and close Instagram — protect my focus.",
  alternatives: [
    { id: "alt-1", label: "Drink a glass of water & stretch", duration: "2 min" },
    { id: "alt-2", label: "Read 2 pages of a book or saved article", duration: "5 min" },
    { id: "alt-3", label: "Step outside or look 20ft away for 20s", duration: "1 min" },
    { id: "alt-4", label: "Write down the next tiny task to finish", duration: "3 min" }
  ]
};

const DAY_LABELS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

function todayKey(date = new Date()) {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

function newDayRecord(dateStr, resetAt = 0) {
  return {
    date: dateStr,
    resetAt,
    reelsWatched: 0,
    secondsWatched: 0,
    breathePausesCompleted: 0,
    steppedAwayCount: 0,
    blocksTriggered: 0,
    emergencyUnlocks: 0,
    extraReelsGranted: 0,
    extraMinutesGranted: 0,
    recentReels: []
  };
}

function isInQuietHours(settings, now = new Date()) {
  if (!settings.quietHoursEnabled) return false;
  const parseMin = (str, fallback) => {
    const parts = String(str || fallback).split(":").map(Number);
    if (parts.length !== 2 || parts.some(Number.isNaN)) return 0;
    return parts[0] * 60 + parts[1];
  };
  const nowMin = now.getHours() * 60 + now.getMinutes();
  const startMin = parseMin(settings.quietStart, "22:30");
  const endMin = parseMin(settings.quietEnd, "07:30");
  if (startMin === endMin) return false;
  if (startMin < endMin) return nowMin >= startMin && nowMin < endMin;
  return nowMin >= startMin || nowMin < endMin;
}

function computeFrictionState(settings, day) {
  const reelLimit = Math.max(1, Number(settings.dailyReelLimit || 10)) + Number(day.extraReelsGranted || 0);
  const minuteLimit = Math.max(1, Number(settings.dailyMinuteLimit || 6)) + Number(day.extraMinutesGranted || 0);
  const secondLimit = minuteLimit * 60;

  const reels = Math.max(0, Number(day.reelsWatched || 0));
  const seconds = Math.max(0, Number(day.secondsWatched || 0));

  const reelRatio = reels / reelLimit;
  const timeRatio = seconds / secondLimit;
  const progressRatio = Math.max(reelRatio, timeRatio);
  const progressPercent = Math.round(Math.min(progressRatio * 100, 100) * 10) / 10;

  const enabled = Boolean(settings.enabled);
  const quietActive = enabled && isInQuietHours(settings);
  const grayAt = Math.max(10, Math.min(90, Number(settings.grayscaleAtPercent || 50)));
  const breatheAt = Math.max(grayAt + 5, Math.min(98, Number(settings.breatheAtPercent || 80)));

  let stage = 0;
  let stageName = "aware";
  let grayscale = 0;

  if (!enabled) {
    stage = 0;
    stageName = "paused";
    grayscale = 0;
  } else if (quietActive || progressRatio >= 1) {
    stage = 3;
    stageName = "locked";
    grayscale = 1;
  } else if (progressPercent >= breatheAt) {
    stage = 2;
    stageName = "breathe";
    const span = Math.max(1, 100 - grayAt);
    grayscale = Math.min(0.95, Math.max(0.35, (progressPercent - grayAt) / span));
  } else if (progressPercent >= grayAt) {
    stage = 1;
    stageName = "fade";
    const span = Math.max(1, 100 - grayAt);
    grayscale = Math.min(0.9, Math.max(0.18, (progressPercent - grayAt) / span));
  }

  const unlocksUsed = Math.max(0, Number(day.emergencyUnlocks || 0));
  const maxUnlocks = Math.max(1, Math.min(10, Number(settings.maxEmergencyUnlocksPerDay || 2)));

  return {
    stage,
    stageName,
    progressPercent,
    grayscale: Math.round(grayscale * 1000) / 1000,
    quietHoursActive: quietActive,
    reelsWatched: reels,
    effectiveReelLimit: reelLimit,
    reelsRemaining: Math.max(0, reelLimit - reels),
    secondsWatched: seconds,
    effectiveSecondLimit: secondLimit,
    secondsRemaining: Math.max(0, secondLimit - seconds),
    locked: stage === 3,
    emergencyUnlocksUsed: unlocksUsed,
    maxEmergencyUnlocksPerDay: maxUnlocks,
    emergencyUnlocksRemaining: Math.max(0, maxUnlocks - unlocksUsed)
  };
}

function recordEvent(state, kind, detail, source = "extension") {
  state.events.unshift({
    id: `ev-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    timestamp: Date.now(),
    kind,
    detail,
    source
  });
  state.events = state.events.slice(0, 40);
}

async function loadState() {
  const stored = await chrome.storage.local.get([
    "settings",
    "settingsUpdatedAt",
    "today",
    "days",
    "events",
    "companionConnected"
  ]);
  const settings = { ...DEFAULT_SETTINGS, ...(stored.settings || {}) };
  const key = todayKey();
  const days = stored.days && typeof stored.days === "object" ? { ...stored.days } : {};

  let today = days[key] || stored.today;
  if (!today || today.date !== key) {
    today = newDayRecord(key);
  }
  days[key] = today;

  // Prune to latest 30 days
  const allKeys = Object.keys(days).sort();
  if (allKeys.length > 30) {
    for (const oldKey of allKeys.slice(0, allKeys.length - 30)) {
      delete days[oldKey];
    }
  }

  const events = Array.isArray(stored.events) ? stored.events.slice(0, 40) : [];
  const settingsUpdatedAt = stored.settingsUpdatedAt || Date.now();
  const companionConnected = Boolean(stored.companionConnected);
  return { settings, settingsUpdatedAt, today, days, events, companionConnected };
}

async function saveState(state) {
  state.days[state.today.date] = state.today;
  await chrome.storage.local.set({
    settings: state.settings,
    settingsUpdatedAt: state.settingsUpdatedAt,
    today: state.today,
    days: state.days,
    events: state.events,
    companionConnected: state.companionConnected
  });
  updateBadge(state.settings, state.today);
}

function updateBadge(settings, today) {
  const friction = computeFrictionState(settings, today);
  if (!settings.enabled) {
    chrome.action.setBadgeText({ text: "OFF" });
    chrome.action.setBadgeBackgroundColor({ color: "#525866" });
    return;
  }
  if (friction.stage === 3) {
    chrome.action.setBadgeText({ text: "STOP" });
    chrome.action.setBadgeBackgroundColor({ color: "#d96b52" });
  } else if (friction.stage >= 1) {
    chrome.action.setBadgeText({ text: `${today.reelsWatched}/${friction.effectiveReelLimit}` });
    chrome.action.setBadgeBackgroundColor({ color: "#d99b43" });
  } else {
    chrome.action.setBadgeText({ text: today.reelsWatched > 0 ? String(today.reelsWatched) : "" });
    chrome.action.setBadgeBackgroundColor({ color: "#4ea87e" });
  }
}

function buildHistory(days) {
  const now = new Date();
  const history = [];
  for (let offset = 6; offset >= 0; offset -= 1) {
    const d = new Date(now);
    d.setDate(now.getDate() - offset);
    const key = todayKey(d);
    const rec = days[key] || newDayRecord(key);
    history.push({
      date: key,
      label: DAY_LABELS[d.getDay()],
      reelsWatched: Number(rec.reelsWatched || 0),
      secondsWatched: Number(rec.secondsWatched || 0),
      steppedAwayCount: Number(rec.steppedAwayCount || 0),
      blocksTriggered: Number(rec.blocksTriggered || 0)
    });
  }
  return history;
}

function buildSnapshot(state) {
  return {
    todayKey: state.today.date,
    settings: state.settings,
    settingsUpdatedAt: state.settingsUpdatedAt,
    today: state.today,
    friction: computeFrictionState(state.settings, state.today),
    history: buildHistory(state.days),
    events: state.events.slice(0, 20),
    extension: {
      connected: true,
      lastSeenAt: Date.now(),
      version: EXT_VERSION,
      builtin: true
    },
    companionConnected: state.companionConnected,
    companionUrl: chrome.runtime.getURL("dashboard.html")
  };
}

async function broadcastToInstagramTabs(snapshot) {
  try {
    const tabs = await chrome.tabs.query({
      url: ["https://www.instagram.com/*", "https://instagram.com/*"]
    });
    for (const tab of tabs) {
      if (tab.id) {
        chrome.tabs.sendMessage(tab.id, { type: "STATE_UPDATED", snapshot }).catch(() => {});
      }
    }
  } catch {
    // Ignore tab query issues
  }
}

async function syncWithCompanion(state) {
  try {
    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), 1500);
    const res = await fetch(`${COMPANION_ORIGIN}/api/sync`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      signal: controller.signal,
      body: JSON.stringify({
        extensionVersion: EXT_VERSION,
        settings: state.settings,
        settingsUpdatedAt: state.settingsUpdatedAt,
        today: state.today
      })
    });
    clearTimeout(timeoutId);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const remote = await res.json();
    state.companionConnected = true;

    if (remote.settings && Number(remote.settingsUpdatedAt || 0) >= Number(state.settingsUpdatedAt || 0)) {
      state.settings = { ...DEFAULT_SETTINGS, ...remote.settings };
      state.settingsUpdatedAt = Number(remote.settingsUpdatedAt || Date.now());
    }

    if (remote.today && remote.today.date === state.today.date) {
      const remoteReset = Number(remote.today.resetAt || 0);
      const localReset = Number(state.today.resetAt || 0);
      if (remoteReset > localReset) {
        state.today = {
          ...newDayRecord(state.today.date, remoteReset),
          reelsWatched: Number(remote.today.reelsWatched || 0),
          secondsWatched: Number(remote.today.secondsWatched || 0),
          breathePausesCompleted: Number(remote.today.breathePausesCompleted || 0),
          steppedAwayCount: Number(remote.today.steppedAwayCount || 0),
          blocksTriggered: Number(remote.today.blocksTriggered || 0),
          emergencyUnlocks: Number(remote.today.emergencyUnlocks || 0),
          extraReelsGranted: Number(remote.today.extraReelsGranted || 0),
          extraMinutesGranted: Number(remote.today.extraMinutesGranted || 0)
        };
      } else if (remoteReset === localReset) {
        state.today = {
          ...state.today,
          reelsWatched: Math.max(state.today.reelsWatched, Number(remote.today.reelsWatched || 0)),
          secondsWatched: Math.max(state.today.secondsWatched, Number(remote.today.secondsWatched || 0)),
          breathePausesCompleted: Math.max(state.today.breathePausesCompleted, Number(remote.today.breathePausesCompleted || 0)),
          steppedAwayCount: Math.max(state.today.steppedAwayCount, Number(remote.today.steppedAwayCount || 0)),
          blocksTriggered: Math.max(state.today.blocksTriggered, Number(remote.today.blocksTriggered || 0)),
          emergencyUnlocks: Math.max(state.today.emergencyUnlocks, Number(remote.today.emergencyUnlocks || 0)),
          extraReelsGranted: Math.max(state.today.extraReelsGranted, Number(remote.today.extraReelsGranted || 0)),
          extraMinutesGranted: Math.max(state.today.extraMinutesGranted, Number(remote.today.extraMinutesGranted || 0))
        };
      }
    }

    await saveState(state);
    return state;
  } catch {
    state.companionConnected = false;
    await saveState(state);
    return state;
  }
}

async function openDashboardTab() {
  const dashboardUrl = chrome.runtime.getURL("dashboard.html");
  try {
    const existing = await chrome.tabs.query({ url: `${dashboardUrl}*` });
    if (existing.length && existing[0].id) {
      await chrome.tabs.update(existing[0].id, { active: true });
      if (existing[0].windowId) {
        await chrome.windows.update(existing[0].windowId, { focused: true }).catch(() => {});
      }
      return;
    }
  } catch {
    // Fallback to creating a new tab
  }
  await chrome.tabs.create({ url: dashboardUrl });
}

chrome.runtime.onInstalled.addListener(async () => {
  const state = await loadState();
  await saveState(state);
  chrome.alarms.create("reelbrake-sync", { periodInMinutes: 0.5 });
  await syncWithCompanion(state);
});

chrome.alarms.onAlarm.addListener(async (alarm) => {
  if (alarm.name === "reelbrake-sync") {
    const state = await loadState();
    await syncWithCompanion(state);
    await broadcastToInstagramTabs(buildSnapshot(state));
  }
});

chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
  (async () => {
    try {
      const state = await loadState();

    switch (message?.type) {
      case "GET_STATE": {
        if (message.sync) {
          await syncWithCompanion(state);
        }
        sendResponse(buildSnapshot(state));
        return;
      }

      case "RECORD_REEL": {
        const reelId = message.reelId ? String(message.reelId) : null;
        if (reelId && state.today.recentReels.includes(reelId)) {
          sendResponse(buildSnapshot(state));
          return;
        }
        const before = computeFrictionState(state.settings, state.today);
        state.today.reelsWatched += 1;
        if (reelId) {
          state.today.recentReels = [reelId, ...state.today.recentReels].slice(0, 30);
        }
        const after = computeFrictionState(state.settings, state.today);
        if (before.stage < 3 && after.stage === 3) {
          state.today.blocksTriggered += 1;
          recordEvent(state, "brake_engaged", "Daily Reels budget reached — brake locked");
        } else if (before.stage < 2 && after.stage === 2) {
          recordEvent(state, "breathe_triggered", "Breathing pause threshold reached");
        } else if (before.stage < 1 && after.stage === 1) {
          recordEvent(state, "grayscale_started", "Color fade engaged to curb scrolling");
        }
        await saveState(state);
        await syncWithCompanion(state);
        const snap = buildSnapshot(state);
        await broadcastToInstagramTabs(snap);
        sendResponse(snap);
        return;
      }

      case "RECORD_USAGE": {
        const reelsDelta = Math.max(0, Number(message.reelsDelta || 0));
        const secondsDelta = Math.max(0, Number(message.secondsDelta || 0));
        const source = String(message.source || "dashboard");
        const before = computeFrictionState(state.settings, state.today);
        state.today.reelsWatched += reelsDelta;
        state.today.secondsWatched += secondsDelta;
        const after = computeFrictionState(state.settings, state.today);
        if (before.stage < 3 && after.stage === 3) {
          state.today.blocksTriggered += 1;
          recordEvent(state, "brake_engaged", "Daily Reels budget reached — brake locked", source);
        }
        await saveState(state);
        await syncWithCompanion(state);
        const snap = buildSnapshot(state);
        await broadcastToInstagramTabs(snap);
        sendResponse(snap);
        return;
      }

      case "RECORD_SECONDS": {
        const delta = Math.max(0, Math.min(30, Number(message.secondsDelta || 0)));
        if (delta > 0) {
          state.today.secondsWatched += delta;
          await saveState(state);
          const friction = computeFrictionState(state.settings, state.today);
          if (state.today.secondsWatched % 5 === 0 || friction.stage >= 2) {
            await syncWithCompanion(state);
          }
        }
        sendResponse(buildSnapshot(state));
        return;
      }

      case "RECORD_ACTION": {
        const action = String(message.action || "");
        const detail = String(message.detail || "");
        const source = String(message.source || "extension");
        if (action === "step_away") {
          state.today.steppedAwayCount += 1;
          recordEvent(state, "stepped_away", detail || "Chose to leave Reels early", source);
        } else if (action === "breathe_completed") {
          state.today.breathePausesCompleted += 1;
          recordEvent(state, "breathe_completed", detail || "Completed mindful breathing pause", source);
        } else if (action === "block_triggered") {
          state.today.blocksTriggered += 1;
          recordEvent(state, "brake_engaged", detail || "Blocked access to Instagram Reels", source);
        } else if (action === "emergency_unlock" && !state.settings.strictMode) {
          const maxUnlocks = Math.max(1, Math.min(10, Number(state.settings.maxEmergencyUnlocksPerDay || 2)));
          if (state.today.emergencyUnlocks < maxUnlocks) {
            state.today.emergencyUnlocks += 1;
            state.today.extraReelsGranted += Number(state.settings.emergencyExtraReels || 3);
            state.today.extraMinutesGranted += Number(state.settings.emergencyExtraMinutes || 2);
            recordEvent(
              state,
              "emergency_unlock",
              `Granted +${state.settings.emergencyExtraReels || 3} reels / +${state.settings.emergencyExtraMinutes || 2} min (${state.today.emergencyUnlocks}/${maxUnlocks} used)`,
              source
            );
          }
        }
        await saveState(state);
        try {
          await fetch(`${COMPANION_ORIGIN}/api/action`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ action, detail, source })
          });
          state.companionConnected = true;
          await saveState(state);
        } catch {
          // Built-in storage already updated
        }
        const snap = buildSnapshot(state);
        await broadcastToInstagramTabs(snap);
        sendResponse(snap);
        return;
      }

      case "UPDATE_SETTINGS": {
        const patch = { ...(message.patch || {}) };
        const source = String(patch._source || "extension");
        delete patch._source;
        state.settings = { ...state.settings, ...patch };
        if (Number(state.settings.breatheAtPercent) <= Number(state.settings.grayscaleAtPercent)) {
          state.settings.breatheAtPercent = Math.min(98, Number(state.settings.grayscaleAtPercent) + 10);
        }
        state.settingsUpdatedAt = Date.now();
        recordEvent(state, "settings_updated", `Updated ${Object.keys(patch).slice(0, 4).join(", ") || "rules"}`, source);
        await saveState(state);
        await syncWithCompanion(state);
        const snap = buildSnapshot(state);
        await broadcastToInstagramTabs(snap);
        sendResponse(snap);
        return;
      }

      case "LOCK_NOW": {
        const friction = computeFrictionState(state.settings, state.today);
        state.today.reelsWatched = Math.max(state.today.reelsWatched, friction.effectiveReelLimit);
        state.today.blocksTriggered += 1;
        recordEvent(state, "brake_engaged", "Manual lock engaged", "extension");
        await saveState(state);
        await syncWithCompanion(state);
        const snap = buildSnapshot(state);
        await broadcastToInstagramTabs(snap);
        sendResponse(snap);
        return;
      }

      case "REDIRECT_BLOCKED": {
        if (sender.tab?.id) {
          try {
            await chrome.tabs.update(sender.tab.id, {
              url: chrome.runtime.getURL("blocked.html")
            });
          } catch {
            // Tab was already closed or navigated away before redirect completed
          }
        }
        sendResponse({ ok: true });
        return;
      }

      case "OPEN_DASHBOARD": {
        await openDashboardTab();
        sendResponse({ ok: true });
        return;
      }

      default:
        sendResponse({ error: "Unknown message type" });
      }
    } catch (err) {
      sendResponse({ error: String(err?.message || err) });
    }
  })();
  return true;
});
