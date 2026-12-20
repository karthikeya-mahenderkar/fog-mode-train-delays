"use strict";
// Railbridge web page: plan a two-train trip, then watch it. Plain JavaScript, no build step.
// Everything from the API is inserted with textContent (never innerHTML).
//
// Layout of this file:
//   helpers → components (station search, date/time, skeleton, error, toast, dialog)
//   → page 1 (plan a journey) → page 2 (watch a journey)

const CFG = window.FOG_CONFIG || { api: "", local: false };
const API = (CFG.api || "").replace(/\/$/, "");
const app = document.getElementById("app");
const notices = document.getElementById("notices");
const STORE_KEY = "railbridge.trips";
const COUNTRY_KEY = "railbridge.country";
// The app was called Fog Mode: keep journeys and the chosen country saved under the old names.
for (const [old, now] of [["fogmode.trips", STORE_KEY], ["fogmode.country", COUNTRY_KEY]]) {
  try {
    if (localStorage.getItem(old) !== null && localStorage.getItem(now) === null) localStorage.setItem(now, localStorage.getItem(old));
    localStorage.removeItem(old);
  } catch { /* storage unavailable: nothing to move */ }
}
const REDUCED_MOTION = window.matchMedia("(prefers-reduced-motion: reduce)").matches;

// ---------- helpers ----------

function el(tag, attrs, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === null || v === undefined || v === false) continue;
    if (k.startsWith("on")) e.addEventListener(k.slice(2), v);
    else if (k === "class") e.className = v;
    else e.setAttribute(k, v === true ? "" : v);
  }
  for (const kid of kids.flat(Infinity)) {
    if (kid === null || kid === undefined || kid === false) continue;
    e.append(kid instanceof Node ? kid : String(kid));
  }
  return e;
}

const clean = (parts) => parts.flat(Infinity).filter((p) => p !== null && p !== undefined && p !== false);
let animateNext = true;  // slide in the next page (set on navigation, not on live refreshes)
const setPage = (...parts) => {
  app.replaceChildren(...clean(parts));
  if (animateNext && app.firstElementChild) app.firstElementChild.classList.add("enter");
  animateNext = false;
};
const $ = (id) => document.getElementById(id);

async function api(method, path, body) {
  let res;
  try {
    res = await fetch(API + path, {
      method,
      headers: body ? { "content-type": "application/json" } : {},
      body: body ? JSON.stringify(body) : undefined,
    });
  } catch {
    const err = new Error("We can't reach Railbridge right now. Check your connection.");
    err.status = 0;
    throw err;
  }
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = new Error(data.error || `Something went wrong (${res.status}).`);
    err.status = res.status;
    throw err;
  }
  return data;
}

// ---------- countries and time zones ----------
// Finland times are shown in Helsinki time and IST; India times in IST only.

const ZONES = { FI: "Europe/Helsinki", IN: "Asia/Kolkata" };
let countries = [{ code: "FI", name: "Finland", timeZone: ZONES.FI, defaultChangeMinutes: null,
                   minChangeMinutes: 3, maxChangeMinutes: 15, travellerTypes: [] }];
let COUNTRY = "FI";
let ZONE = ZONES.FI;
const countryInfo = (cc = COUNTRY) => countries.find((c) => c.code === cc) || countries[0];
function setCountry(cc) {
  COUNTRY = countries.some((c) => c.code === cc) ? cc : countries[0].code;
  ZONE = countryInfo().timeZone || ZONES[COUNTRY];
}
const zoneName = () => (COUNTRY === "IN" ? "IST" : "Helsinki");
/** Indian stations have platforms; Finnish ones have tracks. */
const trackWord = () => (COUNTRY === "IN" ? "platform" : "track");

const fmtCache = {};
const fmt = (zone) => (fmtCache[zone] ||= new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit", timeZone: zone }));
const loc = (t) => fmt(ZONE).format(new Date(t));            // the country's local time
const ist = (t) => fmt(ZONES.IN).format(new Date(t));
const both = (t) => (COUNTRY === "IN" ? `${loc(t)} IST` : `${loc(t)} Helsinki / ${ist(t)} IST`);
/** The extra "IST" line under a Finnish time; nothing for India (it already is IST). */
const alsoIst = (t) => (COUNTRY === "IN" ? null : `${ist(t)} IST`);
const MIN = 60000;
const minutesBetween = (a, b) => Math.floor((Date.parse(b) - Date.parse(a)) / MIN);
const nb = (label) => (label || "").replace(" ", "\u00a0"); // keep "E 8577" on one line
const enc = encodeURIComponent;

function countdown(ms) {
  if (ms <= 0) return "Due now";
  const s = Math.floor(ms / 1000);
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
  const pad = (n) => String(n).padStart(2, "0");
  return h > 0 ? `${h}:${pad(m)}:${pad(sec)}` : `${m}:${pad(sec)}`;
}

function ago(ms) {
  const s = Math.max(0, Math.round(ms / 1000));
  if (s < 5) return "just now";
  if (s < 60) return `${s} s ago`;
  return `${Math.floor(s / 60)} min ago`;
}

/** Today's date in the country's time, as YYYY-MM-DD. */
const localDate = (t = Date.now()) =>
  new Intl.DateTimeFormat("en-CA", { timeZone: ZONE }).format(new Date(t));

/** A local wall-clock date and time ("2026-12-17", "18:05") → UTC ISO string. Handles DST. */
function localToUtc(date, time) {
  const [y, mo, d] = date.split("-").map(Number);
  const [h, mi] = time.split(":").map(Number);
  const wanted = Date.UTC(y, mo - 1, d, h, mi);
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: ZONE, year: "numeric", month: "2-digit",
    day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
  let t = wanted;
  for (let i = 0; i < 2; i++) { // guess, see what the local clock shows, correct by the difference
    const p = Object.fromEntries(parts.formatToParts(new Date(t)).map((x) => [x.type, x.value]));
    t += wanted - Date.UTC(+p.year, +p.month - 1, +p.day, +p.hour, +p.minute);
  }
  return new Date(t).toISOString();
}

/** "R 9671" → a small line badge "R". */
const badge = (label) => el("span", { class: "badge", "aria-hidden": "true" }, (label || "?").split(" ")[0]);

// ---------- stations ----------

let stations = [];
let stationNames = new Map();
const stationCache = {};

/** The current country's stations (India: about 9,000), loaded once per country. */
async function loadStations() {
  if (!stationCache[COUNTRY]) {
    try { stationCache[COUNTRY] = await api("GET", `/stations?country=${COUNTRY}`); } catch { stationCache[COUNTRY] = null; }
  }
  stations = stationCache[COUNTRY] || [];
  stationNames = new Map(stations.map((s) => [s.code, s.name]));
}

async function loadCountries() {
  try { countries = await api("GET", "/countries"); } catch { /* keep Finland */ }
  setCountry(localStorage.getItem(COUNTRY_KEY) || "FI");
}

const stationName = (code) => stationNames.get(code) || code;
const stationLabel = (code) => (stationNames.has(code) ? `${stationNames.get(code)} (${code})` : code);

/** Lower case, accents removed: "Leppävaara" and "leppavaara" match. */
const fold = (s) => s.normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase();

/** Best matches first: exact code, name starts with, a word starts with, name contains. */
function searchStations(query) {
  const q = fold(query.replace(/\([^)]*\)\s*$/, "").trim());
  if (!q) return [];
  return stations
    .map((s) => {
      const name = fold(s.name), code = s.code.toLowerCase();
      const score = code === q ? 0 : name.startsWith(q) ? 1 : name.split(/[\s-]/).some((w) => w.startsWith(q)) ? 2
        : name.includes(q) ? 3 : code.startsWith(q) ? 4 : 9;
      return { s, score };
    })
    .filter((x) => x.score < 9)
    .sort((a, b) => a.score - b.score || a.s.name.localeCompare(b.s.name, "fi"))
    .slice(0, 8)
    .map((x) => x.s);
}

/** "Pasila (PSL)", "Pasila", "psl" → "PSL"; null if unknown. */
function parseStation(text) {
  const t = (text || "").trim();
  if (!t) return null;
  const m = t.match(/\(([^)]+)\)\s*$/);
  if (m) return m[1].toUpperCase();
  const exact = stations.find((s) => fold(s.name) === fold(t));
  if (exact) return exact.code;
  if (stationNames.has(t.toUpperCase())) return t.toUpperCase();
  return stations.length ? null : t.toUpperCase();
}

// ---------- components ----------

/**
 * Station search box (ARIA combobox): type part of a name or a code, pick with the mouse or
 * the arrow keys and Enter. The chosen code is kept in input.dataset.code.
 */
function stationPicker(id, label, code, onChange) {
  const listId = `${id}-list`;
  const input = el("input", { id, role: "combobox", "aria-autocomplete": "list", "aria-expanded": "false",
    "aria-controls": listId, autocomplete: "off", spellcheck: "false", placeholder: "Station name or code",
    value: code ? stationLabel(code) : "" });
  if (code) input.dataset.code = code;
  const list = el("ul", { id: listId, role: "listbox", class: "options", hidden: true, "aria-label": `${label} suggestions` });
  let matches = [];
  let active = -1;

  const render = () => {
    list.replaceChildren(...matches.map((s, i) => el("li", { id: `${id}-opt-${i}`, role: "option",
      "aria-selected": String(i === active), onmousedown: (e) => { e.preventDefault(); choose(s); } },
      el("span", {}, s.name), el("span", { class: "code" }, s.code))));
    list.hidden = matches.length === 0;
    input.setAttribute("aria-expanded", String(!list.hidden));
    if (active >= 0) input.setAttribute("aria-activedescendant", `${id}-opt-${active}`);
    else input.removeAttribute("aria-activedescendant");
  };
  const close = () => { matches = []; active = -1; render(); };
  const choose = (s) => {
    input.value = `${s.name} (${s.code})`;
    input.dataset.code = s.code;
    close();
    onChange?.(s.code);
  };

  input.addEventListener("input", () => {
    delete input.dataset.code;
    matches = searchStations(input.value);
    active = matches.length ? 0 : -1;
    render();
  });
  input.addEventListener("keydown", (e) => {
    if (e.key === "ArrowDown" && list.hidden) {
      matches = searchStations(input.value); active = matches.length ? 0 : -1; render(); e.preventDefault(); return;
    }
    if (list.hidden) return;
    if (e.key === "ArrowDown") { active = (active + 1) % matches.length; render(); e.preventDefault(); }
    else if (e.key === "ArrowUp") { active = (active - 1 + matches.length) % matches.length; render(); e.preventDefault(); }
    else if (e.key === "Enter" && active >= 0) { choose(matches[active]); e.preventDefault(); }
    else if (e.key === "Escape") { close(); e.preventDefault(); }
  });
  input.addEventListener("blur", () => {
    close();
    if (!input.dataset.code) { // typed a full name or code without picking: accept it if it is real
      const c = parseStation(input.value);
      if (c && stationNames.has(c)) { input.value = stationLabel(c); input.dataset.code = c; onChange?.(c); }
    }
  });
  input.addEventListener("focus", () => input.select());

  return el("div", { class: "combo" }, el("label", { for: id }, label), input, list);
}

const pickedCode = (id) => $(id)?.dataset.code || parseStation($(id)?.value);

/** Grey placeholder rows while trains load. */
function skeleton(rows = 3) {
  return el("div", { class: "skeleton", "aria-busy": "true", "aria-label": "Loading trains" },
    Array.from({ length: rows }, () => el("div", { class: "sk-row" },
      el("span", { style: "width:14%" }), el("span", { style: "width:18%" }), el("span", { style: "width:18%" }),
      el("span", { style: "width:10%" }))));
}

/** An error with a way out. */
function errorBox(message, onRetry) {
  return el("div", { class: "error-box", role: "alert" },
    el("span", {}, message),
    onRetry ? el("button", { class: "quiet", onclick: onRetry }, "Try again") : null);
}

/** A friendly "nothing here" or "something went wrong" panel, with ways forward. */
function emptyState(icon, title, text, ...actions) {
  return el("div", { class: "empty", role: "status" },
    el("div", { class: "empty-icon", "aria-hidden": "true" }, icon),
    el("h3", {}, title), el("p", { class: "muted" }, text),
    actions.length ? el("div", { class: "row" }, actions) : null);
}

/** A small ⓘ button that explains something in a sheet. */
function infoButton(title, ...paragraphs) {
  return el("button", { class: "info", type: "button", "aria-label": `About: ${title}`, onclick: (e) => {
    e.stopPropagation();
    const dlg = el("dialog", { class: "dialog sheet", "aria-labelledby": "info-title" },
      el("h2", { id: "info-title" }, title), paragraphs.map((t) => el("p", {}, t)),
      el("div", { class: "row" }, el("button", { onclick: () => dlg.close() }, "Got it")));
    dlg.addEventListener("close", () => dlg.remove());
    document.body.append(dlg);
    dlg.showModal();
  } }, "i");
}

const INFO = {
  chance: ["How the chance is worked out",
    "We compare the time you'll have to change trains with the time you need (your change time). If you'd have exactly that, it's 50%; more time pushes it up, less pushes it down.",
    "How sure we are depends on the data: an actual arrival is very sure, a live estimate less so, and the older the last train report, the less sure we get. That's why it's shown between 5% and 95% until the change has happened.",
    "It's an estimate to help you decide, not a promise."],
  change: ["Your change time",
    "The time you need to get off one train and onto the next, from 3 to 15 minutes. It's your call: choose more for luggage, children, a wheelchair or a big station.",
    "We plan a little more on top when the platform changes or isn't known yet, and when the weather at the station is bad (snow, ice, fog)."],
  data: ["Where the train data comes from",
    "Finland: Fintraffic Digitraffic, the official live data for every Finnish train, free and updated continuously. We check every minute.",
    "India: RailRadar, which works out train positions from the phones of passengers on board (crowdsourced GPS). It's approximate, and the free plan allows 500 calls a month, so we check every 15 minutes, then every 5 in the last 45 minutes before you reach the change station.",
    "Weather: Open-Meteo."],
};

/** A short message at the bottom of the screen that goes away by itself. */
function toast(message) {
  let box = $("toasts");
  if (!box) { box = el("div", { id: "toasts", class: "toasts", role: "status", "aria-live": "polite" }); document.body.append(box); }
  [...box.children].filter((x) => x.textContent === message).forEach((x) => x.remove()); // no duplicates
  const t = el("div", { class: "toast" }, message);
  box.append(t);
  setTimeout(() => t.classList.add("out"), 2600);
  setTimeout(() => t.remove(), 3000);
}

/** A modal question with our own look (instead of window.confirm). Resolves true or false. */
function confirmDialog({ title, body, confirmLabel, cancelLabel = "Cancel", danger = true }) {
  return new Promise((resolve) => {
    const dlg = el("dialog", { class: "dialog", "aria-labelledby": "dlg-title" },
      el("h2", { id: "dlg-title" }, title),
      el("p", {}, body),
      el("div", { class: "row" },
        el("button", { class: danger ? "danger" : null, value: "yes", onclick: () => dlg.close("yes") }, confirmLabel),
        el("button", { class: "quiet", value: "no", onclick: () => dlg.close("no") }, cancelLabel)));
    dlg.addEventListener("close", () => { resolve(dlg.returnValue === "yes"); dlg.remove(); });
    document.body.append(dlg);
    dlg.showModal();
  });
}

/** Tells screen readers about a change without re-reading the page. */
function announce(text) {
  const live = $("sr-live");
  if (live) live.textContent = text;
}

// ---------- saved journeys (this browser only) ----------

function savedTrips() {
  try { return JSON.parse(localStorage.getItem(STORE_KEY)) || []; } catch { return []; }
}

function saveTrip(id, label) {
  const trips = [{ id, label, at: Date.now() }, ...savedTrips().filter((t) => t.id !== id)].slice(0, 5);
  localStorage.setItem(STORE_KEY, JSON.stringify(trips));
}

// ---------- notices (demo banner, "check your inbox", data problems) ----------

let demoText = null;

async function loadDemoText() {
  if (!CFG.local) return;
  try {
    const info = await api("GET", "/dev/info");
    demoText = info.mode === "replay"
      ? `Demonstration: a replay of a delayed evening journey (made-up data). Use Kerava → Pasila → Leppävaara. ` +
        `The clock starts when you begin watching and runs ${info.clockRate}× faster.`
      : "Running locally with live train data.";
  } catch { /* not a local server */ }
}

function setNotices(...extra) {
  notices.replaceChildren(...clean([
    demoText ? el("div", { class: "notice" }, el("div", { class: "wrap" }, el("span", {}, demoText))) : null, extra]));
}

// ---------- routing ----------

let timers = [];
function stopTimers() { timers.forEach(clearInterval); timers = []; }

window.addEventListener("hashchange", route);
window.addEventListener("DOMContentLoaded", async () => {
  document.body.append(el("div", { id: "sr-live", class: "sr-only", "aria-live": "polite" }));
  await Promise.all([loadCountries(), loadDemoText()]);
  await loadStations();
  route();
});

function route() {
  stopTimers();
  animateNext = true;
  document.body.classList.remove("watching");
  const m = location.hash.match(/^#\/j\/([0-9a-f-]{36})$/i);
  if (m) showJourney(m[1].toLowerCase());
  else showPlanner();
}


// ---------- page 1: plan a journey ----------

const freshLeg = () => ({ searched: false, options: [], picked: null, loading: false, error: null, more: true, loadingMore: false });
const plan = { origin: null, transfer: null, destination: null, when: "now", date: null, time: null,
               leg1: freshLeg(), leg2: freshLeg(), traveller: "LIGHT", changeMinutes: null };

function howItWorks() {
  const checks = COUNTRY === "IN"
    ? ["We check a few times, then often", "From 2 hours before your first train reaches the change station: every 15 minutes, then every 5 minutes in the last 45. Live data from RailRadar (crowdsourced GPS, approximate) has a small monthly limit, so we save calls."]
    : ["We check every minute", "From 15 minutes before your first train leaves until your connection departs, using live data from Fintraffic."];
  return [checks,
    ["Live status on this page", "Keep the page open: it shows whether your connection is on track, tight, or can't be made, and your chance of making it. If you can't make it, it lists the next trains you can take."],
    ["Your change time, your call", "Tell us how long you need to change trains (3 to 15 minutes). Bad weather at the change station adds a little to the plan."],
    ["We never say \u201cmissed\u201d too early", "Only once your connecting train has actually left. Until then we tell you how many minutes you have."]];
}

/** Why the app covers both countries: shown at the top of the main page. */
function whyTwoCountries() {
  return el("details", { class: "why", open: true },
    el("summary", {}, "Why Finland and India?"),
    el("p", {},
      el("b", {}, "India"), " is the problem we care about: in winter, fog delays trains by hours and people miss " +
      "connections at junctions. But India has no official open live train data: we use RailRadar, which is " +
      "crowdsourced, approximate and limited to 500 calls a month."),
    el("p", {},
      el("b", {}, "Finland"), " publishes official, free, unlimited live data for every train (Fintraffic). " +
      "That lets us prove the same connection logic on reliable data, every minute, and keeps a working demo " +
      "when India's data is thin or its monthly quota runs out."),
    el("p", { class: "muted small" },
      "Both run on the same engine: only the data source changes."));
}

/** Finland / India. Switching clears the stations and trains chosen so far. */
function countrySwitch() {
  if (countries.length < 2) return null;
  return el("div", { class: "seg-ctl country", role: "radiogroup", "aria-label": "Country" },
    countries.map((c) => el("label", { class: "seg-opt" },
      el("input", { type: "radio", name: "country", value: c.code, checked: COUNTRY === c.code,
                    onchange: () => switchCountry(c.code) }),
      el("span", {}, c.name))));
}

async function switchCountry(cc) {
  if (cc === COUNTRY) return;
  setCountry(cc);
  localStorage.setItem(COUNTRY_KEY, cc);
  Object.assign(plan, { origin: null, transfer: null, destination: null, date: null, time: null,
                        leg1: freshLeg(), leg2: freshLeg(), changeMinutes: null });
  setPage(el("section", { class: "page wrap" }, skeleton(3)));
  await loadStations();
  showPlanner();
}

function showPlanner() {
  const afterStop = plan.afterStop;
  plan.afterStop = null;
  setNotices(afterStop ? el("div", { class: "notice info" }, el("div", { class: "wrap" }, el("span", {}, afterStop))) : null);
  const demo = CFG.mode === "replay";
  if (demo && !plan.origin) Object.assign(plan, { origin: "KE", transfer: "PSL", destination: "LPV" });
  const today = localDate(Date.now() - 86400000); // from yesterday: a trip that started before midnight
  const tomorrow = localDate(Date.now() + 86400000);
  const trips = savedTrips();

  setPage(el("section", { class: "page wrap" }, el("div", { class: "cols" },
    el("div", {},
      el("h1", {}, "Check your train connection"),
      demo ? el("div", { class: "demo-card" },
        el("div", {}, el("b", {}, "See it in 2 minutes"),
          el("p", { class: "muted small" }, "A recorded evening trip where the first train runs late: watch it go from on track to tight to not reachable.")),
        el("button", { id: "demo-btn", onclick: startDemo }, "▶ Start the demo")) : null,
      whyTwoCountries(),
      countrySwitch(),
      el("p", { class: "lede" },
        "Tell us your two trains. We follow the first one with live data and show you if your change becomes tight ",
        "or can't be made, with the next trains you could take instead."),
      el("ol", { id: "stepper", class: "steps", "aria-label": "Planning steps" }),
      el("div", { class: "panel", id: "planner-panel" },
        el("div", { class: "panel-head" },
          el("h2", {}, "Your journey"),
          el("button", { class: "quiet small-btn", type: "button", onclick: swapStations,
                         title: "Swap From and To" }, "⇅ Reverse")),
        el("div", { class: "route" },
          el("div", { class: "rail first" }), stationPicker("origin", "From", plan.origin, (c) => { plan.origin = c; }),
          el("div", { class: "rail change" }), stationPicker("transfer", "Change trains at", plan.transfer, (c) => { plan.transfer = c; }),
          el("div", { class: "rail last" }), stationPicker("destination", "To", plan.destination, (c) => { plan.destination = c; })),
        el("fieldset", { class: "when" },
          el("legend", {}, "When"),
          el("div", { class: "seg-ctl", role: "radiogroup" },
            ["now", "later"].map((w) => el("label", { class: "seg-opt" },
              el("input", { type: "radio", name: "when", value: w, checked: plan.when === w,
                            onchange: () => { plan.when = w; $("when-later").hidden = w !== "later"; } }),
              el("span", {}, w === "now" ? "Leaving now" : "Leaving later")))),
          el("div", { id: "when-later", class: "when-later", hidden: plan.when !== "later" },
            el("div", {}, el("label", { for: "date" }, "Date"),
              el("input", { id: "date", type: "date", min: today, max: tomorrow, value: plan.date || localDate(),
                            onchange: (e) => { plan.date = e.target.value; } })),
            el("div", {}, el("label", { for: "time" }, `Time (${zoneName()})`),
              el("input", { id: "time", type: "time", value: plan.time || "", step: 60,
                            onchange: (e) => { plan.time = e.target.value; } })))),
        el("button", { id: "find", onclick: findLeg1 }, "Find trains"),
        el("div", { id: "stations-error", class: "error", role: "alert" })),
      el("div", { id: "leg1" }), el("div", { id: "leg2" }), el("div", { id: "submit" })),
    el("aside", { class: "side" },
      el("section", { class: "howto" },
        el("h2", {}, "How it works"),
        howItWorks().map(([h, p]) => [el("h3", {}, h), el("p", {}, p)]),
        el("p", { class: "muted small" }, `Live data: ${countryInfo().dataSource || "Fintraffic"}.`)),
      trips.length ? el("section", { class: "saved" },
        el("h2", {}, "Journeys you are watching"),
        trips.map((t) => el("a", { href: `#/j/${t.id}` }, t.label))) : null))));

  renderLeg("leg1");
  renderLeg("leg2");
  if (plan.leg2.picked) renderSubmit();
  renderStepper();
  if (afterStop) {
    findLeg1();
    $("leg1")?.scrollIntoView({ behavior: REDUCED_MOTION ? "auto" : "smooth", block: "start" });
  }
}

/** The demo: Kerava → Pasila → Leppävaara on R 9671 and U 8573, picked and started for you. */
async function startDemo() {
  const btn = $("demo-btn");
  if (btn) { btn.disabled = true; btn.textContent = "Starting…"; }
  Object.assign(plan, { origin: "KE", transfer: "PSL", destination: "LPV", when: "now", leg1: freshLeg(), leg2: freshLeg(),
                        changeMinutes: null, traveller: "LIGHT" });
  showPlanner();
  await loadTrains("leg1", null, false);
  const first = plan.leg1.options.find((o) => o.number === 9671) || plan.leg1.options[0];
  if (!first) { toast("The demo trains were not found."); return; }
  await pickLeg1(first);
  const second = plan.leg2.options.find((o) => o.number === 8573) || plan.leg2.options[0];
  if (!second) { toast("The demo connection was not found."); return; }
  pickLeg2(second);
  await register();
}

function swapStations() {
  const o = $("origin"), d = $("destination");
  [o.value, d.value] = [d.value, o.value];
  [o.dataset.code, d.dataset.code] = [d.dataset.code || "", o.dataset.code || ""];
  [plan.origin, plan.destination] = [plan.destination, plan.origin];
  toast("From and To swapped");
}

/** Where leg 1 search starts: now, or the chosen local date and time. */
function searchStart() {
  if (plan.when !== "later") return null;
  const date = $("date").value, time = $("time").value;
  if (!date || !time) throw new Error("Choose a date and time, or pick \u201cLeaving now\u201d.");
  return localToUtc(date, time);
}

async function findLeg1() {
  const err = $("stations-error");
  err.textContent = "";
  const codes = ["origin", "transfer", "destination"].map(pickedCode);
  if (codes.some((c) => !c || (stations.length && !stationNames.has(c)))) {
    err.textContent = "Choose each station from the suggestions.";
    return;
  }
  if (new Set(codes).size < 3) { err.textContent = "From, change and To must be three different stations."; return; }
  let after;
  try { after = searchStart(); } catch (e) { err.textContent = e.message; return; }
  [plan.origin, plan.transfer, plan.destination] = codes;
  plan.leg1 = freshLeg();
  plan.leg2 = freshLeg();
  $("submit").replaceChildren();
  renderLeg("leg2");
  await loadTrains("leg1", after, false);
}

/** Fetch trains for a leg; append=true adds later trains to the list. */
async function loadTrains(which, after, append) {
  const leg = plan[which];
  const [from, to] = which === "leg1" ? [plan.origin, plan.transfer] : [plan.transfer, plan.destination];
  leg.searched = true;
  if (append) leg.loadingMore = true; else { leg.loading = true; leg.error = null; leg.options = []; }
  renderLeg(which);
  try {
    const list = await api("GET", `/trains?country=${COUNTRY}&from=${enc(from)}&to=${enc(to)}` + (after ? `&after=${enc(after)}` : ""));
    const seen = new Set(leg.options.map((o) => `${o.number}/${o.date}`));
    const fresh = list.filter((o) => !seen.has(`${o.number}/${o.date}`));
    leg.options = leg.options.concat(fresh);
    leg.more = fresh.length > 0;
    if (append && !fresh.length) toast("No later trains found");
  } catch (e) {
    if (append) toast(e.message); else leg.error = e.message;
  } finally {
    leg.loading = leg.loadingMore = false;
    renderLeg(which);
  }
}

function moreTrains(which) {
  const last = plan[which].options.at(-1);
  if (last) loadTrains(which, new Date(Date.parse(last.departure) + MIN).toISOString(), true);
}

function renderLeg(which) {
  const box = $(which);
  if (!box) return;
  const leg = plan[which];
  const first = which === "leg1";
  if (!leg.searched) { box.replaceChildren(); return; }
  const title = first
    ? `Choose your first train: ${stationName(plan.origin)} to ${stationName(plan.transfer)}`
    : `Choose your connection: ${stationName(plan.transfer)} to ${stationName(plan.destination)}`;
  const retry = () => (first ? findLeg1() : loadTrains("leg2", plan.leg1.picked.arrival, false));

  let body;
  if (leg.picked && !leg.open && !leg.loading) {
    // Chosen: show just that train, with a way back to the list.
    box.replaceChildren(el("div", { class: "leg" },
      el("div", { class: "leg-head" }, el("h2", {}, first ? "Your first train" : "Your connection"),
        el("button", { class: "quiet small-btn", onclick: () => { leg.open = true; renderLeg(which); renderStepper(); } }, "Change")),
      trainTable([leg.picked], leg.picked, () => {}, first ? null : plan.leg1.picked.arrival)));
    renderStepper();
    return;
  }
  if (leg.loading) body = skeleton();
  else if (leg.error) body = errorBox(leg.error, retry);
  else if (!leg.options.length) body = first
    ? emptyState("🚉", "No direct trains found", "There's no train between these two stations around this time. Check the stations, or try a later time.",
        el("button", { class: "quiet", onclick: () => { plan.when = "later"; showPlanner(); $("date")?.focus(); } }, "Choose a later time"))
    : emptyState("🔁", "No connections found", "No train leaves the change station after your first train arrives. Try an earlier first train, or another change station.",
        el("button", { class: "quiet", onclick: () => { plan.leg1.open = true; renderLeg("leg1"); } }, "Pick another first train"));
  else body = [
    trainTable(leg.options, leg.picked, (o) => (first ? pickLeg1(o) : pickLeg2(o)), first ? null : plan.leg1.picked.arrival),
    leg.more ? el("button", { class: "quiet more", onclick: () => moreTrains(which), disabled: leg.loadingMore },
      leg.loadingMore ? "Loading…" : "Show later trains") : null,
  ];
  box.replaceChildren(el("div", { class: "leg" }, el("h2", {}, title), body));
  renderStepper();
}

/** ① Stations → ② First train → ③ Connection: where you are in planning. Done steps can be clicked. */
function renderStepper() {
  const box = $("stepper");
  if (!box) return;
  const step = !plan.leg1.searched ? 1 : !plan.leg1.picked ? 2 : 3;
  const done = (n) => n < step || (n === 3 && plan.leg2.picked);
  const target = { 1: "planner-panel", 2: "leg1", 3: plan.leg2.picked ? "submit" : "leg2" };
  box.replaceChildren(...[["Stations", 1], ["First train", 2], ["Connection", 3]].map(([label, n]) =>
    el("li", { class: done(n) ? "done" : n === step ? "now" : "",
               "aria-current": n === step ? "step" : null,
               onclick: () => (done(n) || n === step) && $(target[n])?.scrollIntoView({ behavior: REDUCED_MOTION ? "auto" : "smooth", block: "start" }) },
      el("span", { class: "n" }, done(n) ? "✓" : String(n)), el("span", {}, label))));
}

/** "1 h 58 min" / "42 min". */
function duration(fromIso, toIso) {
  const m = Math.max(0, minutesBetween(fromIso, toIso));
  return m >= 60 ? `${Math.floor(m / 60)} h ${String(m % 60).padStart(2, "0")} min` : `${m} min`;
}

/**
 * Trains as tappable cards: departure → arrival with the duration between, delay and platform,
 * and for the connection a coloured "N min to change" chip (green: plenty, amber: about your
 * change time, red: less). Keyboard: Tab to a card, Enter or Space to choose it.
 */
function trainTable(options, selected, onPick, arrivalForGap) {
  const need = suggestedChange();
  return el("div", { class: "trainlist", role: "listbox", "aria-label": "Trains" },
    options.map((o) => {
      const gap = arrivalForGap ? minutesBetween(arrivalForGap, o.departure) : null;
      const isPicked = selected && selected.number === o.number && selected.date === o.date;
      const gapClass = gap == null ? "" : gap < need ? "tight" : gap < need + 5 ? "risk" : "safe";
      const pick = () => { if (!o.cancelled) onPick(o); };
      return el("div", { class: "tcard" + (o.cancelled ? " cancelled" : ""), role: "option", tabindex: o.cancelled ? null : "0",
                         "aria-selected": String(Boolean(isPicked)), onclick: pick,
                         onkeydown: (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); pick(); } } },
        el("div", { class: "tc-top" },
          badge(o.label), el("span", { class: "name" }, o.label.split(" ").slice(1).join(" ") || o.label),
          o.cancelled ? el("span", { class: "chip tight" }, "Cancelled")
            : o.delayMinutes > 0 ? el("span", { class: "chip risk" }, `${o.delayMinutes} min late`) : null,
          gap != null && !o.cancelled ? el("span", { class: `chip ${gapClass}` }, `${gap} min to change`) : null),
        el("div", { class: "tc-times" },
          el("b", {}, loc(o.departure)),
          el("span", { class: "dur" }, el("span", {}, duration(o.departure, o.arrival))),
          el("b", {}, loc(o.arrival))),
        el("div", { class: "tc-meta" },
          o.departureTrack ? el("span", {}, `${trackWord() === "platform" ? "Platform" : "Track"} ${o.departureTrack}`) : null,
          alsoIst(o.departure) ? el("span", {}, `${alsoIst(o.departure)} → ${alsoIst(o.arrival)}`) : null));
    }));
}

async function pickLeg1(o) {
  plan.leg1.picked = o;
  plan.leg1.open = false;
  plan.leg2 = freshLeg();
  $("submit").replaceChildren();
  renderLeg("leg1");
  await loadTrains("leg2", o.arrival, false);
  $("leg2")?.scrollIntoView({ behavior: REDUCED_MOTION ? "auto" : "smooth", block: "nearest" });
}

function pickLeg2(o) {
  plan.leg2.picked = o;
  plan.leg2.open = false;
  renderLeg("leg2");
  renderSubmit();
  $("submit")?.scrollIntoView({ behavior: REDUCED_MOTION ? "auto" : "smooth", block: "nearest" });
}

/** The suggested change time: the country's base (India 10, Finland 3) plus the traveller type's extra. */
function suggestedChange(type = plan.traveller || "LIGHT") {
  const info = countryInfo();
  const t = (info.travellerTypes || []).find((x) => x.code === type);
  const base = info.defaultChangeMinutes ?? info.minChangeMinutes ?? 3;
  return Math.min(info.maxChangeMinutes ?? 15, base + (t ? t.extraMinutes : 0));
}

/** "Who's travelling?" suggests a change time; the passenger can set their own (3–15 min). */
const TRAVELLER_ICONS = { LIGHT: "🧍", LUGGAGE: "🧳", SENIOR_OR_CHILD: "👪", WHEELCHAIR: "♿" };

/** "Who's travelling?" chips suggest a change time; the − / + stepper sets your own (3–15 min). */
function changeTimeFields() {
  const info = countryInfo();
  const min = info.minChangeMinutes ?? 3, max = info.maxChangeMinutes ?? 15;
  if (plan.changeMinutes == null) plan.changeMinutes = suggestedChange();
  const why = COUNTRY === "IN"
    ? "Indian junctions often mean a footbridge and long platforms, so we suggest 10 minutes or more."
    : "Most Finnish stations take about 3 minutes; bigger ones (Helsinki, Tampere) a little more.";
  const setChange = (m) => {
    plan.changeMinutes = Math.max(min, Math.min(max, m));
    $("change").value = plan.changeMinutes;
    $("change-out").textContent = `${plan.changeMinutes} min`;
    $("minus").disabled = plan.changeMinutes <= min;
    $("plus").disabled = plan.changeMinutes >= max;
    loadEstimate();
  };
  return el("div", { class: "change-fields" },
    el("fieldset", { class: "chips" },
      el("legend", {}, "Who's travelling?"),
      (info.travellerTypes || []).map((t) => el("label", { class: "chip-opt" },
        el("input", { type: "radio", name: "traveller", value: t.code, checked: (plan.traveller || "LIGHT") === t.code,
                      onchange: () => { plan.traveller = t.code; setChange(suggestedChange(t.code)); } }),
        el("span", {}, el("i", { "aria-hidden": "true" }, TRAVELLER_ICONS[t.code] || "•"), t.label,
          t.extraMinutes ? el("small", {}, ` +${t.extraMinutes}`) : null)))),
    el("div", { class: "field" },
      el("label", { id: "change-label" }, "Your change time"),
      el("div", { class: "stepper-ctl", role: "group", "aria-labelledby": "change-label" },
        el("button", { id: "minus", type: "button", class: "quiet", "aria-label": "One minute less",
                       disabled: plan.changeMinutes <= min, onclick: () => setChange(plan.changeMinutes - 1) }, "−"),
        el("output", { id: "change-out", "aria-live": "polite" }, `${plan.changeMinutes} min`),
        el("button", { id: "plus", type: "button", class: "quiet", "aria-label": "One minute more",
                       disabled: plan.changeMinutes >= max, onclick: () => setChange(plan.changeMinutes + 1) }, "+")),
      el("input", { id: "change", type: "hidden", value: plan.changeMinutes }),
      el("p", { class: "muted small" }, `${min} to ${max} minutes. ${why}`)));
}

/** The request for this trip, as both the estimate and "Start watching" send it. */
function tripRequest() {
  const l1 = plan.leg1.picked, l2 = plan.leg2.picked;
  return { origin: plan.origin, transfer: plan.transfer, destination: plan.destination,
           leg1Train: l1.number, date: l1.date, leg2Train: l2.number, leg2Date: l2.date,
           country: COUNTRY, changeMinutes: plan.changeMinutes, travellerType: plan.traveller || "LIGHT" };
}

let estimateTimer = null;
let estimateSeq = 0;

/** "How does it look right now?" before you start watching. Debounced, so − / + clicks don't flood the API. */
function loadEstimate() {
  clearTimeout(estimateTimer);
  const box = $("estimate");
  if (!box || !plan.leg2.picked) return;
  box.classList.add("loading");
  estimateTimer = setTimeout(async () => {
    const seq = ++estimateSeq;
    try {
      const c = await api("POST", "/estimate", tripRequest());
      if (seq === estimateSeq) renderEstimate(c);
    } catch (e) {
      if (seq === estimateSeq) { box.classList.remove("loading"); box.replaceChildren(el("p", { class: "muted small" }, `No estimate right now: ${e.message}`)); }
    }
  }, 450);
}

function renderEstimate(c) {
  const box = $("estimate");
  if (!box) return;
  box.classList.remove("loading");
  const state = c.rawState || c.state;
  const look = { SAFE: ["safe", "On track"], AT_RISK: ["risk", "Tight"], UNREACHABLE: ["tight", "Not reachable"],
                 MISSED: ["missed", "Not possible"] }[state] || ["wait", "Unknown"];
  box.style.setProperty("--c", `var(--${look[0]})`);
  box.replaceChildren(
    el("div", { class: "est-top" },
      el("span", { class: `chip ${look[0]}` }, look[1]),
      c.chancePercent != null && state !== "MISSED" ? el("b", { class: "t" }, `About ${c.chancePercent}% chance`) : null),
    el("p", {}, `Right now: ${c.minutesToChange} min between arriving (${loc(c.leg1Eta)}) and leaving (${loc(c.leg2Departure)}). ` +
      `You need about ${c.minimumChangeMinutes}, we plan for ${c.plannedChangeMinutes}.`),
    c.weather ? el("p", { class: "muted small" }, `Weather at ${stationName(plan.transfer)}: ${c.weather}` +
      (c.weatherExtraMinutes ? ` (+${c.weatherExtraMinutes} min planned for it)` : "")) : null,
    state !== "SAFE" && c.nextTrains?.length
      ? el("p", { class: "muted small" }, `If you miss it: ${c.nextTrains[0].train} at ${loc(c.nextTrains[0].departure)}.`) : null,
    el("p", { class: "muted small" }, "An estimate from live data. Start watching to follow it until you change trains."));
}

function renderSubmit() {
  const l1 = plan.leg1.picked, l2 = plan.leg2.picked;
  $("submit").replaceChildren(el("div", { class: "leg panel" },
    el("h2", {}, "Watch this connection"),
    el("p", {},
      `${l1.label} at ${loc(l1.departure)}, change at ${stationName(plan.transfer)} `,
      `to ${l2.label} at ${loc(l2.departure)}.`),
    changeTimeFields(),
    el("div", { id: "estimate", class: "estimate loading", "aria-live": "polite" },
      el("p", { class: "muted small" }, "Estimating your connection…")),
    el("button", { id: "go", onclick: register }, "Start watching this connection"),
    el("div", { id: "submit-error", class: "error", role: "alert" })));
  renderStepper();
  loadEstimate();
}

async function register() {
  const btn = $("go");
  const err = $("submit-error");
  err.textContent = "";
  const info = countryInfo();
  const change = Number($("change").value);
  if (!Number.isInteger(change) || change < (info.minChangeMinutes ?? 3) || change > (info.maxChangeMinutes ?? 15)) {
    err.textContent = `Choose a change time between ${info.minChangeMinutes ?? 3} and ${info.maxChangeMinutes ?? 15} minutes.`;
    $("change").focus();
    return;
  }
  btn.disabled = true;
  btn.textContent = "Starting…";
  try {
    const v = await api("POST", "/journeys", { ...tripRequest(), changeMinutes: change });
    saveTrip(v.id, `${v.trip.leg1.train} and ${v.trip.leg2.train}, ${stationName(v.trip.origin)} to ` +
      `${stationName(v.trip.destination)}, ${loc(v.trip.leg1.departure)}`);
    toast("We're watching your connection");
    location.hash = `#/j/${v.id}`;
  } catch (e) {
    err.textContent = e.message;
    btn.disabled = false;
    btn.textContent = "Start watching this connection";
  }
}

// ---------- page 2: watch a journey ----------

let view = null;        // last good response
let fetchedAt = 0;      // Date.now() when it arrived
let failures = 0;       // refreshes failed in a row
let lastRendered = "";
let lastState = null;

/** The server's clock now (it runs faster in the replay demo). */
const serverNow = () => Date.parse(view.now) + (Date.now() - fetchedAt) * (view.clockRate || 1);

async function showJourney(id) {
  setNotices();
  setPage(el("section", { class: "page wrap" }, el("div", { class: "cols" }, el("div", {}, skeleton(4)))));
  view = null;
  failures = 0;
  lastRendered = "";
  lastState = null;
  await refresh(id);
  if (!view) return;
  timers.push(setInterval(() => refresh(id), view.clockRate > 1 ? 1000 : 10000));
  timers.push(setInterval(tick, 250));
}

async function refresh(id) {
  try {
    const v = await api("GET", `/journeys/${id}`);
    if (v.country && v.country !== COUNTRY) {
      setCountry(v.country);
      await loadStations();
    }
    view = v;
    fetchedAt = Date.now();
    failures = 0;
    const key = JSON.stringify({ ...v, now: null });
    if (key !== lastRendered) {
      lastRendered = key;
      renderJourney(v);
    }
  } catch (e) {
    failures++;
    if (!view) {
      setPage(el("section", { class: "page wrap" },
        e.status === 404
          ? emptyState("🔍", "Journey not found", "The link may be wrong, or the journey ended a while ago (journeys are kept for 2 days).",
              el("button", { onclick: () => { location.hash = "#/"; } }, "Check a connection"))
          : emptyState("📡", "This journey could not be loaded", e.message,
              el("button", { onclick: () => showJourney(id) }, "Try again"),
              el("button", { class: "quiet", onclick: () => { location.hash = "#/"; } }, "Home"))));
    }
  }
  tick();
}

const leg2Dep = (v) => v.lastCheck?.leg2Departure || v.trip.leg2.departure;
const leg1Eta = (v) => v.lastCheck?.leg1Eta || v.trip.leg1.arrival;
const hasCheck = (v) => Boolean(v.lastCheck && v.lastCheck.state);

/**
 * How fresh the information is: live (green), late (amber: the last check is older than it should
 * be), paused (grey: India's monthly quota is nearly used), or offline (red: we can't reach the server).
 */
function freshness(v, now) {
  if (failures >= 2) return { level: "bad", text: "Can't reach Railbridge, retrying…" };
  const c = v.lastCheck;
  if (v.status !== "ACTIVE") return { level: "off", text: c?.checkedAt ? `Last checked ${both(c.checkedAt)}` : "Not checked" };
  if (c?.note && /paused/i.test(c.note)) return { level: "off", text: "Live data paused (monthly limit)" };
  if (!c?.checkedAt) return { level: "", text: "Waiting for the first check" };
  const age = now - Date.parse(c.checkedAt);
  const every = checkEvery(v, now);
  const startsLater = Date.parse(v.monitorFrom) > now;
  const next = startsLater ? Date.parse(v.monitorFrom) : Date.parse(c.checkedAt) + every;
  const late = !startsLater && age > every + 2 * MIN;
  const nextText = next > now ? ` · next check in ~${Math.max(1, Math.round((next - now) / MIN))} min` : " · checking now";
  return { level: late ? "late" : "", text: `${late ? "Data is" : "Live · checked"} ${ago(age)}${late ? " old" : ""}${every > MIN ? nextText : ""}` };
}

/** Mirrors the server's CheckCadence: Finland every minute; India hourly, 15 min, then 5 min near arrival. */
function checkEvery(v, now) {
  if (v.country !== "IN") return MIN;
  const untilArrival = Date.parse(leg1Eta(v)) - now;
  return untilArrival > 120 * MIN ? 60 * MIN : untilArrival > 45 * MIN ? 15 * MIN : 5 * MIN;
}

/** Everything that moves with the clock: countdown, freshness, "now" on the change window, the train's dot. */
function tick() {
  if (!view) return;
  const now = serverNow();
  const c = view.lastCheck;
  const count = $("countdown");
  const countText = c?.leg2Departed ? loc(c.leg2Departure) : countdown(Date.parse(leg2Dep(view)) - now);
  if (count) count.textContent = countText;
  const count2 = $("countdown2");
  if (count2) count2.textContent = countText;

  const fresh = $("freshness");
  if (fresh) {
    const f = freshness(view, now);
    fresh.className = `clock ${f.level}`;
    fresh.textContent = f.text + (view.clockRate > 1 ? ` · demonstration clock ${loc(now)} ${zoneName()}` : "");
  }

  document.querySelectorAll(".strip .st[data-t]").forEach((x) => x.classList.toggle("passed", Number(x.dataset.t) < now));
  const dot = $("pos1");
  if (dot) {
    const dep = Date.parse(view.trip.leg1.departure), arr = Date.parse(leg1Eta(view));
    const f = (now - dep) / (arr - dep);
    dot.hidden = !(f > 0 && f < 1);
    dot.style.setProperty("--f", Math.min(Math.max(f, 0), 1));
  }
}

function stateText(v) {
  const c = v.lastCheck;
  const T = stationName(v.trip.transfer);
  const leg2 = v.trip.leg2.train;
  const track = c?.leg2Track ? `${trackWord()}\u00a0${c.leg2Track}` : "the departure platform";
  if (!hasCheck(v)) {
    const later = Date.parse(v.monitorFrom) > serverNow();
    return { state: "WAIT", tag: "Not started yet", headline: "We have not checked your journey yet",
      text: later
        ? (v.country === "IN"
          ? `Checks start at ${both(v.monitorFrom)}, 2 hours before ${v.trip.leg1.train} reaches ${T} (to save live-data calls).`
          : `Checks start at ${both(v.monitorFrom)}, 15 minutes before ${v.trip.leg1.train} leaves.`)
        : "The first check runs within a minute." };
  }
  const n = c.minutesToChange, p = c.plannedChangeMinutes, m = c.minimumChangeMinutes;
  switch (c.state) {
    case "SAFE":
      return { state: "SAFE", tag: "On track", headline: `Your connection at ${T} is on track`,
        text: `You will have ${n} minutes to change trains. We plan for ${p}, so you have time to spare.` };
    case "AT_RISK":
      return { state: "AT_RISK", tag: "Tight connection", headline: "Your connection is tight, but you can make it",
        text: (n === p ? `You will have ${n} minutes to change: exactly the ${p} we plan for.`
              : n > p ? `You will have ${n} minutes to change, only ${n - p} more than the ${p} we plan for.`
                      : `You will have ${n} minutes to change: less than the ${p} we plan for, but more than the ~${m} it takes.`) +
              ` Go to ${track} when you get off.` };
    case "UNREACHABLE":
      return { state: "UNREACHABLE", tag: "Not reachable",
        headline: c.alternative ? `You can't make ${nb(leg2)}. Take ${nb(c.alternative)} instead.`
                                : `You can't make ${nb(leg2)}`,
        text: (n >= m
          // The state is held until a better estimate repeats (hysteresis), so say that plainly.
          ? `The latest estimate gives you ${n} minutes, about the ~${m} it takes, but estimates have been jumping; we'll tell you if it holds.`
          : n >= 0
          ? `You arrive only ${n} minute${n === 1 ? "" : "s"} before it leaves, and changing trains at ${T} takes about ${m}.`
          : `${nb(leg2)} is expected to leave ${-n} minute${n === -1 ? "" : "s"} before you arrive.`) +
          (c.alternative ? ` ${nb(c.alternative)} leaves ${T} at ${both(c.alternativeDeparture)}.`
                         : " Please check the departure screens for the next train.") +
          ` ${nb(leg2)} has not left yet; if it is held or runs late, this page will show it.` };
    default:
      return c.leg2Departed
        ? { state: "MISSED", tag: "Connection missed",
            headline: c.alternative ? `${nb(leg2)} has left. Take ${nb(c.alternative)} instead.` : `${nb(leg2)} has left`,
            text: c.alternative ? `${nb(c.alternative)} leaves ${T} at ${both(c.alternativeDeparture)}. There is no need to rush.`
                                : "Please check the departure screens for the next train." }
        : { state: "MISSED", tag: "Cancellation", headline: "A train on your journey is cancelled",
            text: c.alternative ? `Take ${nb(c.alternative)} at ${both(c.alternativeDeparture)} instead.`
                                : "Please check the departure screens for the next train." };
  }
}

/** "12710 Simhapuri SF Express" → "12710"; short Finnish labels ("U 8573") stay as they are. */
const shortTrain = (label) => (label.length > 12 ? label.split(" ")[0] : label);

const ICONS = {
  train: '<rect x="5" y="3" width="14" height="14" rx="3"/><path d="M5 11h14M9 21l-2-4M15 21l2-4"/>',
  walk: '<circle cx="13" cy="4" r="2"/><path d="M9 20l3-6 3 3v4M7 12l3-4 4 2 3 3"/>',
  check: '<path d="M5 12l5 5L20 7"/>',
  cross: '<path d="M6 6l12 12M18 6L6 18"/>',
  alert: '<path d="M12 8v5M12 17h.01"/><circle cx="12" cy="12" r="9"/>',
  arrow: '<path d="M4 12h14M13 6l6 6-6 6"/>',
};
/** A small stroke icon. The SVG markup is our own constant, never data from the API. */
function icon(name) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  svg.innerHTML = ICONS[name];
  return svg;
}

const addMin = (iso, m) => new Date(Date.parse(iso) + m * MIN).toISOString();

/**
 * The change, step by step, in the order it happens: you arrive, you're on the other platform,
 * the time to spare, the connection leaves. When it doesn't fit, the failing step turns red and
 * moves to where it really happens in time (the train leaves before you get there).
 */
function changeSteps(v) {
  const c = hasCheck(v) ? v.lastCheck : null;
  const eta = leg1Eta(v), dep = leg2Dep(v);
  const n = minutesBetween(eta, dep);
  const m = c?.minimumChangeMinutes ?? v.trip.changeMinutes ?? 3;
  const p = Math.max(m, c?.plannedChangeMinutes ?? m);
  const weather = Math.min(c?.weatherExtraMinutes || 0, p - m);
  const platform = p - m - weather;
  const tw = trackWord();
  const at = (track) => (track ? `${tw} ${track}` : stationName(v.trip.transfer));
  const leg1 = shortTrain(v.trip.leg1.train), leg2 = shortTrain(v.trip.leg2.train);
  const late = minutesBetween(v.trip.leg1.arrival, eta);
  const quality = { ACTUAL: "arrived", LIVE_ESTIMATE: "live estimate", SCHEDULE_ONLY: "timetable" }[c?.leg1EtaQuality] || "timetable";
  const extras = [`${m} min to change trains${v.trip.changeMinutes != null ? " (your choice)" : ""}`,
    platform > 0 ? `${platform} min to change ${tw}` : null, weather > 0 ? `${weather} min for the weather` : null].filter(Boolean);

  const step = (time, kind, iconName, title, sub) => el("li", { class: `chg-step ${kind}` },
    el("span", { class: "time t" }, time),
    el("span", { class: "dot" }, icon(iconName)),
    el("div", {}, el("b", {}, title), sub ? el("span", {}, sub) : null));

  const arrive = step(loc(eta), "", "train", `You arrive on ${at(c?.leg1Track)}`,
    `${leg1} · ${quality}${late > 0 ? `, ${late} min late` : late < 0 ? `, ${-late} min early` : ""}`);
  const leaves = (kind, sub) => step(loc(dep), kind, kind === "bad" ? "cross" : kind === "done" ? "check" : "train",
    `${leg2} ${c?.leg2Departed ? "left" : "leaves"} ${at(c?.leg2Track)}`, sub);

  let rows;
  if (c?.state === "MISSED" && !c.leg2Departed) {
    rows = [arrive, step("", "bad", "cross", "A train on your journey is cancelled", "See the next trains below")];
  } else if (n < m) {
    // You can't make it: the connection leaves before you can be on the platform.
    const short = m - n;
    rows = [arrive,
      leaves("bad", n < 0 ? `${-n} min before you even arrive` : `${short} min before you can get there`),
      step(loc(addMin(eta, m)), "muted", "walk", `You'd be on ${at(c?.leg2Track)}`, extras[0])];
  } else {
    const ready = n >= p ? p : m;
    const spare = n - ready;
    const calm = spare >= 5 ? ["good", "check", "to spare: no need to rush"]
      : spare > 0 ? ["warn", "alert", "to spare: go straight there"]
      : ["warn", "alert", "to spare: go straight there"];
    rows = [arrive,
      step(loc(addMin(eta, ready)), "", "walk", `You're on ${at(c?.leg2Track)}`,
        n >= p ? extras.join(" + ") : `${extras[0]}; the ${tw} change may take ${p - m} min more`),
      step(spare > 0 ? `${spare} min` : "<1 min", calm[0], calm[1], calm[2], null),
      leaves(c?.leg2Departed && c?.state === "SAFE" ? "done" : "",
        `to ${stationName(v.trip.destination)}, arrives ${loc(v.trip.leg2.arrival)}`)];
  }
  return el("div", { class: "chg" },
    el("div", { class: "chg-head" }, "Your change, step by step", infoButton(...INFO.change)),
    el("ol", { class: "chg-list" }, rows),
    c ? null : el("p", { class: "muted small" }, "From the timetable until the first live check."));
}

/** When it's tight or lost: the next train you can take, with a one-tap switch. */
function nextMove(v, state) {
  const c = v.lastCheck;
  const t = c?.nextTrains?.[0];
  if (!t || state === "SAFE") return null;
  const m = c.minimumChangeMinutes ?? 3;
  const spare = minutesBetween(addMin(leg1Eta(v), m), t.departure);
  const lead = state === "AT_RISK" ? "If you miss it, take" : "Take";
  return el("div", { class: `chg-next ${state === "AT_RISK" ? "soft" : ""}` },
    el("span", { class: "dot" }, icon("arrow")),
    el("div", {},
      el("b", {}, `${lead} ${t.train} at ${loc(t.departure)}${t.track ? `, ${trackWord()} ${t.track}` : ""}`),
      el("span", {}, [spare >= 0 && !c.leg2Departed ? `${spare} min to spare after your change` : null,
        t.arrival ? `arrives ${loc(t.arrival)}` : null].filter(Boolean).join(" · "))),
    v.status === "ACTIVE" && t.number
      ? el("button", { class: state === "AT_RISK" ? "quiet small-btn" : "small-btn", onclick: () => watchInstead(v, t) }, "Watch this instead")
      : null);
}

/** The other trains you can still catch from the transfer station (after the one in the status card). */
function nextTrains(v) {
  const list = (v.lastCheck.nextTrains || []).slice(1); // the first is in the status card already
  if (!list.length) return null;
  const T = stationName(v.trip.transfer), D = stationName(v.trip.destination);
  return el("div", { class: "block" },
    el("h2", {}, `Later trains from ${T} to ${D}`),
    el("ol", { class: "nexts" }, list.map((t) => el("li", {},
      el("div", {},
        el("span", { class: "t" }, badge(t.train), t.train.split(" ").slice(1).join(" ")),
        el("span", {}, `leaves ${both(t.departure)}`, t.track ? `, ${trackWord()}\u00a0${t.track}` : ""),
        t.arrival ? el("span", { class: "muted small" }, `arrives at ${D} ${both(t.arrival)}`) : null),
      v.status === "ACTIVE" && t.number
        ? el("button", { class: "quiet small-btn", onclick: () => watchInstead(v, t) }, "Watch this instead") : null))));
}

/** Switch the journey to another connecting train: stop this one, start the same trip with that train. */
async function watchInstead(v, t) {
  const yes = await confirmDialog({
    title: `Watch ${shortTrain(t.train)} instead?`,
    body: `We'll stop watching ${v.trip.leg2.train} and watch ${t.train} (leaves ${stationName(v.trip.transfer)} at ` +
      `${loc(t.departure)}) with the same first train and change time.`,
    confirmLabel: "Switch", danger: false,
  });
  if (!yes) return;
  try {
    const next = await api("POST", "/journeys", {
      country: v.country, origin: v.trip.origin, transfer: v.trip.transfer, destination: v.trip.destination,
      leg1Train: v.trip.leg1.number, date: v.trip.leg1.date, leg2Train: t.number, leg2Date: t.date,
      changeMinutes: v.trip.changeMinutes ?? undefined, extraChangeMinutes: v.trip.changeMinutes == null ? v.trip.extraChangeMinutes : undefined,
      travellerType: v.trip.travellerType,
    });
    await api("DELETE", `/journeys/${v.id}`).catch(() => {});
    saveTrip(next.id, `${next.trip.leg1.train} and ${next.trip.leg2.train}, ${stationName(next.trip.origin)} to ` +
      `${stationName(next.trip.destination)}, ${loc(next.trip.leg1.departure)}`);
    toast(`Now watching ${shortTrain(t.train)}`);
    location.hash = `#/j/${next.id}`;
  } catch (e) { toast(e.message); }
}

/**
 * The whole trip as a vertical timeline: one row per station (time, dot, name) and one per train,
 * so long station and train names (common in India) never overlap.
 */
function strip(v) {
  const arrived = serverNow() > Date.parse(leg1Eta(v));
  const n = minutesBetween(leg1Eta(v), leg2Dep(v));
  const stop = (code, time, note, cls = "", at = null) => el("li", { class: `st ${cls}`, "data-t": at },
    el("span", { class: "when t" }, time),
    el("span", { class: "rail" }, el("i", { class: "dot" })),
    el("div", { class: "what" }, el("b", {}, stationName(code)), note ? el("span", { class: "muted small" }, note) : null));
  const ride = (label, done, withPos) => el("li", { class: "ride" + (done ? " done" : "") },
    el("span", { class: "when" }),
    el("span", { class: "rail" }, withPos
      ? el("i", { class: "pos", id: "pos1", hidden: true, title: `${label}, estimated position` }) : null),
    el("div", { class: "what" }, badge(label), el("span", {}, label.split(" ").slice(1).join(" "))));
  return el("ol", { class: "strip" },
    stop(v.trip.origin, loc(v.trip.leg1.departure), "Board here", "", Date.parse(v.trip.leg1.departure)),
    ride(v.trip.leg1.train, arrived, true),
    stop(v.trip.transfer, loc(leg1Eta(v)), `Change trains: arrive ${loc(leg1Eta(v))}, leave ${loc(leg2Dep(v))} (${n} min)`, "change",
      Date.parse(leg2Dep(v))),
    ride(v.trip.leg2.train, v.lastCheck?.leg2Departed, false),
    stop(v.trip.destination, loc(v.trip.leg2.arrival), "Arrive"));
}

/** Before the regular checks begin, say that this is the estimate from when you started watching. */
function firstEstimateLine(v) {
  if (!hasCheck(v) || v.status !== "ACTIVE" || Date.parse(v.monitorFrom) <= serverNow()) return null;
  return el("p", { class: "muted small first" },
    `First estimate, from when you started watching (${both(v.lastCheck.checkedAt)}). Regular checks start at ${both(v.monitorFrom)}` +
    (v.country === "IN" ? ", 2 hours before you reach the change station." : "."));
}

/** A ring that fills to the chance of making the connection, while it is still open. */
function chanceRing(c) {
  if (!c || c.chancePercent == null || c.leg2Departed || c.state === "MISSED") return null;
  const r = 50, len = 2 * Math.PI * r, pct = Math.max(0, Math.min(100, c.chancePercent));
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 116 116");
  svg.setAttribute("aria-hidden", "true");
  for (const [cls, dash] of [["track", `${len} ${len}`], ["val", `${(pct / 100) * len} ${len}`]]) {
    const circle = document.createElementNS(ns, "circle");
    Object.entries({ cx: 58, cy: 58, r, class: cls, "stroke-dasharray": dash }).forEach(([k, val]) => circle.setAttribute(k, val));
    svg.append(circle);
  }
  return el("div", { class: "ring", role: "img", "aria-label": `About ${pct}% chance you make it` },
    svg,
    el("div", { class: "num" }, `${pct}%`, el("small", {}, "chance")),
    el("div", { class: "cap", title: "An estimate: less sure when the train data is old" },
      el("span", { class: "m" }, el("b", {}, `About ${pct}%`), " chance you make it"),
      el("span", { class: "d" }, "estimate"), infoButton(...INFO.chance)));
}

/** "What changed": the journey's history, newest first. */
function changeFeed(v) {
  const events = [...(v.history || [])].reverse();
  if (!events.length) return null;
  const label = { SAFE: ["safe", "On track"], AT_RISK: ["risk", "Tight"], UNREACHABLE: ["tight", "Not reachable"], MISSED: ["missed", "Missed"] };
  return el("div", { class: "block" },
    el("h2", {}, "What changed"),
    el("ol", { class: "feed" }, events.map((e, i) => {
      const older = events[i + 1];
      const eta = loc(e.leg1Eta);
      const shift = older ? Math.round((Date.parse(e.leg1Eta) - Date.parse(older.leg1Eta)) / MIN) : 0;
      const [cls, text] = label[e.state] || ["wait", e.state];
      return el("li", {},
        el("span", { class: "when t" }, loc(e.at)),
        el("span", { class: `chip ${cls}` }, text),
        el("span", {}, `${e.minutesToChange} min to change`,
          e.chancePercent != null && e.state !== "MISSED" ? ` · ${e.chancePercent}%` : "",
          ` · ${shortTrain(v.trip.leg1.train)} due ${eta}`,
          shift ? el("span", { class: shift > 0 ? "worse" : "better" }, ` (${shift > 0 ? "+" : ""}${shift} min)`) : null));
    })),
    el("p", { class: "muted small" }, "A line is added when the state changes, the chance moves 10 points, or your time to change moves 2 minutes."));
}

const fact = (k, val, sub) => el("div", {}, el("dt", {}, k), el("dd", {}, val, sub ? el("span", { class: "s" }, sub) : null));

function renderJourney(v) {
  const c = hasCheck(v) ? v.lastCheck : null;
  const s = stateText(v);
  const T = stationName(v.trip.transfer);
  const active = v.status === "ACTIVE";
  const quality = { ACTUAL: "actual time", LIVE_ESTIMATE: "live estimate", SCHEDULE_ONLY: "timetable only" }[c?.leg1EtaQuality];
  const showAlt = c?.alternative && s.state !== "SAFE";
  const changed = lastState && lastState !== s.state;
  if (changed) announce(`${s.tag}. ${s.headline}`);
  lastState = s.state;
  document.body.classList.add("watching");

  setNotices(
    v.lastCheck?.note
      ? el("div", { class: "notice warn" }, el("div", { class: "wrap" }, el("span", {}, v.lastCheck.note))) : null,
    !active ? el("div", { class: "notice" }, el("div", { class: "wrap" }, el("span", {}, v.message))) : null);

  setPage(el("section", { class: "page wrap" }, el("div", { class: "cols" },
    el("div", {},
      el("div", { class: `status ${s.state}` + (changed ? " pulse" : "") },
        el("div", { class: "head" },
          el("div", {},
            el("div", { class: "tag" }, s.tag),
            el("div", { class: "headline" }, s.headline),
            el("p", { class: "countline" }, `${shortTrain(v.trip.leg2.train)} ${c?.leg2Departed ? "left at" : "leaves in"} `,
              el("b", { class: "t", id: "countdown" }, "…")),
            hasCheck(v) ? null : el("p", { class: "advice" }, s.text),
            firstEstimateLine(v)),
          chanceRing(c)),
        changeSteps(v),
        nextMove(v, s.state),
        el("div", { class: "clock", id: "freshness" })),

      showAlt && (v.lastCheck.nextTrains || []).length > 1 ? nextTrains(v) : null,

      changeFeed(v),

      el("div", { class: "block" },
        el("h2", {}, `Journey: ${stationName(v.trip.origin)} to ${stationName(v.trip.destination)}`), strip(v))),

    el("aside", { class: "side" },
      el("section", {},
        el("h2", {}, "Journey details"),
        el("dl", { class: "facts" },
          fact(`${v.trip.leg1.train} arrives at ${T}`, both(leg1Eta(v)),
            [quality || "timetable", c?.leg1Track ? `${trackWord()} ${c.leg1Track}` : null].filter(Boolean).join(", ")),
          fact(`${v.trip.leg2.train} ${c?.leg2Departed ? "left" : "leaves"} ${T}`, both(leg2Dep(v)),
            c?.leg2Track ? `${trackWord()} ${c.leg2Track}` : `${trackWord()} not known yet`),
          fact("Next train if you miss it", c?.alternative ? `${c.alternative} at ${loc(c.alternativeDeparture)}` : "Not needed so far",
            c?.alternative ? alsoIst(c.alternativeDeparture) : "we look one up if your change becomes tight"),
          fact(el("span", {}, "Your change time", infoButton(...INFO.change)), v.trip.changeMinutes != null ? `${v.trip.changeMinutes} min` : `About ${c?.minimumChangeMinutes ?? "3"} min`,
            v.trip.travellerLabel || null),
          fact(`Weather at ${T}`, c?.weather || (v.clockRate > 1 ? "Not used in the demo" : c ? "Not available" : "Not known yet"),
            c?.weatherExtraMinutes ? `+${c.weatherExtraMinutes} min planned for it` : (c?.weather ? "no extra time needed" : null)),
          fact(el("span", {}, "Last checked", infoButton(...INFO.data)), c ? both(v.lastCheck.checkedAt) : "Not yet",
            v.dataSource ? `Live data: ${v.dataSource}` : null))),
      el("section", {},
        el("div", { class: "row" },
          active ? el("button", { class: "quiet", onclick: () => stop(v.id) }, "Stop watching") : null,
          el("button", { class: "quiet", onclick: copyLink }, "Copy link")),
        el("p", { style: "margin-top:14px" }, el("a", { href: "#/" }, "Check another connection"))))),
    el("div", { class: "mbar", "aria-hidden": "true",
                style: `--c: var(--${{ SAFE: "safe", AT_RISK: "risk", UNREACHABLE: "tight", MISSED: "missed" }[s.state] || "wait"})` },
      el("span", { class: "dot" }),
      el("div", {},
        el("span", { class: "k" }, c?.leg2Departed ? `${shortTrain(v.trip.leg2.train)} left at` : `${shortTrain(v.trip.leg2.train)} leaves in`),
        el("b", { id: "countdown2" }, "…")),
      active ? el("button", { class: "quiet small-btn", onclick: () => stop(v.id) }, "Stop") : null)));
  tick();
}


/**
 * Stop watching, then go back to the main page with the same stations filled in and the other
 * trains for that journey already listed, so the passenger can pick a different pair.
 */
async function stop(id) {
  const yes = await confirmDialog({
    title: "Stop watching this journey?",
    body: "We will stop checking it, and show you other trains for the same journey.",
    confirmLabel: "Stop watching",
  });
  if (!yes) return;
  try {
    await api("DELETE", `/journeys/${id}`);
  } catch (e) { toast(e.message); refresh(id); return; }
  const t = view.trip;
  localStorage.setItem(COUNTRY_KEY, COUNTRY);
  Object.assign(plan, { origin: t.origin, transfer: t.transfer, destination: t.destination, when: "now",
                        date: null, time: null, leg1: freshLeg(), leg2: freshLeg(), changeMinutes: null,
                        afterStop: `You stopped watching ${t.leg1.train} and ${t.leg2.train}. ` +
                          `Here are other trains from ${stationName(t.origin)} via ${stationName(t.transfer)} ` +
                          `to ${stationName(t.destination)}.` });
  toast("Stopped watching this journey.");
  location.hash = "#/";
}

function copyLink() {
  if (!navigator.clipboard) { toast("Copy the address from your browser's address bar."); return; }
  navigator.clipboard.writeText(location.href).then(() => toast("Link copied"), () => toast("Couldn't copy the link."));
}
