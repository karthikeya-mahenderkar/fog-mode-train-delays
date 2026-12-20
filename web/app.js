"use strict";
// Fog Mode web page: plan a two-train trip, then watch it. Plain JavaScript, no build step.
// Everything from the API is inserted with textContent (never innerHTML).
//
// Layout of this file:
//   helpers → components (station search, date/time, skeleton, error, toast, dialog)
//   → page 1 (plan a journey) → page 2 (watch a journey)

const CFG = window.FOG_CONFIG || { api: "", local: false };
const API = (CFG.api || "").replace(/\/$/, "");
const app = document.getElementById("app");
const notices = document.getElementById("notices");
const STORE_KEY = "fogmode.trips";
const HELD_NOTE = "Alerts are on hold until you click the confirmation link in the email from AWS Notifications.";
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
const setPage = (...parts) => app.replaceChildren(...clean(parts));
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
    const err = new Error("We can't reach Fog Mode right now. Check your connection.");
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

const fmt = (zone) => new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit", timeZone: zone });
const HEL = fmt("Europe/Helsinki");
const IST = fmt("Asia/Kolkata");
const hel = (t) => HEL.format(new Date(t));
const ist = (t) => IST.format(new Date(t));
const both = (t) => `${hel(t)} Helsinki / ${ist(t)} IST`;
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

/** Today's date in Helsinki, as YYYY-MM-DD. */
const helsinkiDate = (t = Date.now()) =>
  new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Helsinki" }).format(new Date(t));

/** A Helsinki wall-clock date and time ("2026-12-17", "18:05") → UTC ISO string. Handles DST. */
function helsinkiToUtc(date, time) {
  const [y, mo, d] = date.split("-").map(Number);
  const [h, mi] = time.split(":").map(Number);
  const wanted = Date.UTC(y, mo - 1, d, h, mi);
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Helsinki", year: "numeric", month: "2-digit",
    day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
  let t = wanted;
  for (let i = 0; i < 2; i++) { // guess, see what Helsinki shows, correct by the difference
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

async function loadStations() {
  if (stations.length) return;
  try { stations = await api("GET", "/stations"); } catch { stations = []; }
  stationNames = new Map(stations.map((s) => [s.code, s.name]));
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
function confirmDialog({ title, body, confirmLabel, cancelLabel = "Cancel" }) {
  return new Promise((resolve) => {
    const dlg = el("dialog", { class: "dialog", "aria-labelledby": "dlg-title" },
      el("h2", { id: "dlg-title" }, title),
      el("p", {}, body),
      el("div", { class: "row" },
        el("button", { class: "danger", value: "yes", onclick: () => dlg.close("yes") }, confirmLabel),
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
        `The clock starts when you begin watching and runs ${info.clockRate}× faster. Emails are shown on the page.`
      : "Running locally with live train data. Emails are shown on the page instead of being sent.";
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
  await Promise.all([loadStations(), loadDemoText()]);
  route();
});

function route() {
  stopTimers();
  const m = location.hash.match(/^#\/j\/([0-9a-f-]{36})$/i);
  if (m) showJourney(m[1].toLowerCase());
  else showPlanner();
}

// ---------- page 1: plan a journey ----------

const freshLeg = () => ({ searched: false, options: [], picked: null, loading: false, error: null, more: true, loadingMore: false });
const plan = { origin: null, transfer: null, destination: null, when: "now", date: null, time: null,
               leg1: freshLeg(), leg2: freshLeg() };

const HOW_IT_WORKS = [
  ["We check every minute", "From 15 minutes before your first train leaves until your connection departs, using live data from Fintraffic."],
  ["We only email when something changes", "You hear from us when the connection becomes tight, very tight, or is lost, not every minute."],
  ["We never say \u201cmissed\u201d too early", "Only once your connecting train has actually left. Until then we tell you how many minutes you have."],
  ["Your email address", "Used only for alerts about this journey. You confirm it once, by clicking a link we send you."],
];

function showPlanner() {
  setNotices();
  const demo = CFG.mode === "replay";
  if (demo && !plan.origin) Object.assign(plan, { origin: "KE", transfer: "PSL", destination: "LPV" });
  const today = helsinkiDate(Date.now() - 86400000); // from yesterday: a trip that started before midnight
  const tomorrow = helsinkiDate(Date.now() + 86400000);
  const trips = savedTrips();

  setPage(el("section", { class: "page wrap" }, el("div", { class: "cols" },
    el("div", {},
      el("h1", {}, "Check your train connection"),
      el("p", { class: "lede" },
        "Tell us your two trains. We follow the first one with live data and email you if your change becomes tight, ",
        "with the next train you could take instead."),
      el("div", { class: "panel" },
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
              el("input", { id: "date", type: "date", min: today, max: tomorrow, value: plan.date || helsinkiDate(),
                            onchange: (e) => { plan.date = e.target.value; } })),
            el("div", {}, el("label", { for: "time" }, "Time (Helsinki)"),
              el("input", { id: "time", type: "time", value: plan.time || "", step: 60,
                            onchange: (e) => { plan.time = e.target.value; } })))),
        el("button", { id: "find", onclick: findLeg1 }, "Find trains"),
        el("div", { id: "stations-error", class: "error", role: "alert" })),
      el("div", { id: "leg1" }), el("div", { id: "leg2" }), el("div", { id: "submit" })),
    el("aside", { class: "side" },
      el("section", { class: "howto" },
        el("h2", {}, "How it works"),
        HOW_IT_WORKS.map(([h, p]) => [el("h3", {}, h), el("p", {}, p)])),
      trips.length ? el("section", { class: "saved" },
        el("h2", {}, "Journeys you are watching"),
        trips.map((t) => el("a", { href: `#/j/${t.id}` }, t.label))) : null))));

  renderLeg("leg1");
  renderLeg("leg2");
  if (plan.leg2.picked) renderSubmit();
}

function swapStations() {
  const o = $("origin"), d = $("destination");
  [o.value, d.value] = [d.value, o.value];
  [o.dataset.code, d.dataset.code] = [d.dataset.code || "", o.dataset.code || ""];
  [plan.origin, plan.destination] = [plan.destination, plan.origin];
  toast("From and To swapped");
}

/** Where leg 1 search starts: now, or the chosen Helsinki date and time. */
function searchStart() {
  if (plan.when !== "later") return null;
  const date = $("date").value, time = $("time").value;
  if (!date || !time) throw new Error("Choose a date and time, or pick \u201cLeaving now\u201d.");
  return helsinkiToUtc(date, time);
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
    const list = await api("GET", `/trains?from=${enc(from)}&to=${enc(to)}` + (after ? `&after=${enc(after)}` : ""));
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
  if (leg.loading) body = skeleton();
  else if (leg.error) body = errorBox(leg.error, retry);
  else if (!leg.options.length) body = el("p", { class: "muted" }, first
    ? "No direct trains found for this time. Check the stations, or try another time."
    : "No connecting trains found after your first train arrives.");
  else body = [
    trainTable(leg.options, leg.picked, (o) => (first ? pickLeg1(o) : pickLeg2(o)), first ? null : plan.leg1.picked.arrival),
    leg.more ? el("button", { class: "quiet more", onclick: () => moreTrains(which), disabled: leg.loadingMore },
      leg.loadingMore ? "Loading…" : "Show later trains") : null,
  ];
  box.replaceChildren(el("div", { class: "leg" }, el("h2", {}, title), body));
}

/** A timetable: one row per train; click a row (or focus it and press Enter) to choose it. */
function trainTable(options, selected, onPick, arrivalForGap) {
  const head = ["Train", "Departs (Helsinki)", "Arrives (Helsinki)", "Track"].concat(arrivalForGap ? ["Time to change"] : []);
  return el("table", { class: "trains" },
    el("thead", {}, el("tr", {}, head.map((h) => el("th", { scope: "col" }, h)))),
    el("tbody", {}, options.map((o) => {
      const gap = arrivalForGap ? minutesBetween(arrivalForGap, o.departure) : null;
      const isPicked = selected && selected.number === o.number && selected.date === o.date;
      const pick = () => { if (!o.cancelled) onPick(o); };
      return el("tr", { class: "pick" + (o.cancelled ? " cancelled" : ""), tabindex: o.cancelled ? null : "0",
                        "aria-selected": String(Boolean(isPicked)), onclick: pick,
                        onkeydown: (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); pick(); } } },
        el("td", { "data-l": "Train" }, badge(o.label), o.label.split(" ").slice(1).join(" "),
          o.cancelled ? el("span", { class: "late" }, "Cancelled") : null),
        el("td", { "data-l": "Departs", class: "time t" }, hel(o.departure), el("span", { class: "alt" }, `${ist(o.departure)} IST`),
          o.delayMinutes > 0 ? el("span", { class: "late" }, `${o.delayMinutes} min late`) : null),
        el("td", { "data-l": "Arrives", class: "time t" }, hel(o.arrival), el("span", { class: "alt" }, `${ist(o.arrival)} IST`)),
        el("td", { "data-l": "Track" }, o.departureTrack || "–"),
        arrivalForGap ? el("td", { "data-l": "Time to change", class: "gap t" + (gap < 5 ? " short" : "") }, `${gap} min`) : null);
    })));
}

async function pickLeg1(o) {
  plan.leg1.picked = o;
  plan.leg2 = freshLeg();
  $("submit").replaceChildren();
  renderLeg("leg1");
  await loadTrains("leg2", o.arrival, false);
  $("leg2")?.scrollIntoView({ behavior: REDUCED_MOTION ? "auto" : "smooth", block: "nearest" });
}

function pickLeg2(o) {
  plan.leg2.picked = o;
  renderLeg("leg2");
  renderSubmit();
  $("submit")?.scrollIntoView({ behavior: REDUCED_MOTION ? "auto" : "smooth", block: "nearest" });
}

function renderSubmit() {
  const l1 = plan.leg1.picked, l2 = plan.leg2.picked;
  $("submit").replaceChildren(el("div", { class: "leg panel" },
    el("h2", {}, "Get alerts by email"),
    el("p", {},
      `${l1.label} at ${hel(l1.departure)}, change at ${stationName(plan.transfer)} `,
      `to ${l2.label} at ${hel(l2.departure)}.`),
    el("div", { class: "field" },
      el("label", { for: "email" }, "Email address"),
      el("input", { id: "email", type: "email", autocomplete: "email", spellcheck: "false", inputmode: "email" })),
    el("div", { class: "field", style: "margin-top:16px;max-width:360px" },
      el("label", { for: "extra" }, "Extra time you need to change trains"),
      el("select", { id: "extra" },
        [0, 1, 2, 3, 5, 8, 10].map((m) => el("option", { value: m },
          m === 0 ? "None" : `${m} more minute${m > 1 ? "s" : ""} (luggage, walking slowly)`)))),
    el("p", { class: "muted small", style: "margin-top:16px" },
      "We use your email address only for alerts about this journey. You will receive a confirmation email first."),
    el("button", { id: "go", onclick: register }, "Start watching this connection"),
    el("div", { id: "submit-error", class: "error", role: "alert" })));
}

async function register() {
  const btn = $("go");
  const err = $("submit-error");
  err.textContent = "";
  const email = $("email").value.trim();
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) { err.textContent = "Enter an email address like name@example.com."; $("email").focus(); return; }
  btn.disabled = true;
  btn.textContent = "Starting…";
  try {
    const l1 = plan.leg1.picked, l2 = plan.leg2.picked;
    const v = await api("POST", "/journeys", {
      email, origin: plan.origin, transfer: plan.transfer, destination: plan.destination,
      leg1Train: l1.number, date: l1.date, leg2Train: l2.number, leg2Date: l2.date,
      extraChangeMinutes: Number($("extra").value),
    });
    saveTrip(v.id, `${v.trip.leg1.train} and ${v.trip.leg2.train}, ${stationName(v.trip.origin)} to ` +
      `${stationName(v.trip.destination)}, ${hel(v.trip.leg1.departure)}`);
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
    view = v;
    fetchedAt = Date.now();
    failures = 0;
    const outbox = CFG.local ? await api("GET", "/dev/outbox").catch(() => []) : [];
    const key = JSON.stringify({ ...v, now: null }) + outbox.length;
    if (key !== lastRendered) {
      lastRendered = key;
      renderJourney(v, outbox);
    }
  } catch (e) {
    failures++;
    if (!view) {
      setPage(el("section", { class: "page wrap" },
        el("h1", {}, e.status === 404 ? "Journey not found" : "This journey could not be loaded"),
        e.status === 404
          ? el("p", { class: "muted" }, "The link may be wrong, or the journey ended some time ago.")
          : errorBox(e.message, () => showJourney(id)),
        el("p", { style: "margin-top:16px" }, el("a", { href: "#/" }, "Check another connection"))));
    }
  }
  tick();
}

const leg2Dep = (v) => v.lastCheck?.leg2Departure || v.trip.leg2.departure;
const leg1Eta = (v) => v.lastCheck?.leg1Eta || v.trip.leg1.arrival;
const hasCheck = (v) => Boolean(v.lastCheck && v.lastCheck.state);

/** Everything that moves with the clock: countdown, freshness, "now" on the change window, the train's dot. */
function tick() {
  if (!view) return;
  const now = serverNow();
  const c = view.lastCheck;
  const count = $("countdown");
  if (count) count.textContent = c?.leg2Departed ? hel(c.leg2Departure) : countdown(Date.parse(leg2Dep(view)) - now);

  const fresh = $("freshness");
  if (fresh) {
    const offline = failures >= 2;
    fresh.classList.toggle("bad", offline);
    fresh.textContent = (offline ? "Connection problem, retrying. " : "") +
      `Updated ${ago(Date.now() - fetchedAt)}` + (view.clockRate > 1 ? ` · Demonstration clock ${hel(now)} Helsinki` : "");
  }

  const mark = $("now-mark");
  if (mark) {
    const { start, end } = windowRange(view);
    const inside = now >= start && now <= end;
    mark.hidden = !inside;
    if (inside) mark.style.left = `${((now - start) / (end - start)) * 100}%`;
  }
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
  const track = c?.leg2Track ? `track\u00a0${c.leg2Track}` : "the departure platform";
  if (!hasCheck(v)) {
    const later = Date.parse(v.monitorFrom) > serverNow();
    return { state: "WAIT", tag: "Not started yet", headline: "We have not checked your journey yet",
      text: later ? `Checks start at ${both(v.monitorFrom)}, 15 minutes before ${v.trip.leg1.train} leaves.`
                  : "The first check runs within a minute." };
  }
  const n = c.minutesToChange, p = c.plannedChangeMinutes, m = c.minimumChangeMinutes;
  switch (c.state) {
    case "SAFE":
      return { state: "SAFE", tag: "On track", headline: `Your connection at ${T} is on track`,
        text: `You will have ${n} minutes to change trains. We plan for ${p}, so you have time to spare.` };
    case "AT_RISK":
      return { state: "AT_RISK", tag: "Tight connection", headline: "Your connection is tight, but you can make it",
        text: (n >= p ? `You will have ${n} minutes to change, only ${n - p} more than the ${p} we plan for.`
                      : `You will have ${n} minutes to change: less than the ${p} we plan for, but more than the ~${m} it takes.`) +
              ` Go to ${track} when you get off.` };
    case "VERY_TIGHT":
      return { state: "VERY_TIGHT", tag: "Very tight", headline: `Go straight to ${track} when you arrive`,
        text: n >= 0
          ? `You will have about ${n} minute${n === 1 ? "" : "s"}, ` +
            (n < m ? `a little less than the ~${m} it usually takes.` : `about the ~${m} it usually takes.`) +
            ` ${nb(leg2)} has not left yet.`
          : `${nb(leg2)} is expected to leave just before you arrive, but it has not left yet.` };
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

/** The time range the change window is drawn over. */
function windowRange(v) {
  const eta = Date.parse(leg1Eta(v)), dep = Date.parse(leg2Dep(v));
  const p = v.lastCheck?.plannedChangeMinutes || 0;
  return { start: Math.min(eta, dep) - 3 * MIN, end: Math.max(dep, eta + p * MIN) + 3 * MIN };
}

function changeWindow(v) {
  const c = hasCheck(v) ? v.lastCheck : null;
  const eta = Date.parse(leg1Eta(v)), dep = Date.parse(leg2Dep(v));
  const { start, end } = windowRange(v);
  const pct = (t) => `${((t - start) / (end - start)) * 100}%`;
  const width = (ms) => `${(ms / (end - start)) * 100}%`;
  const m = c?.minimumChangeMinutes || 0, p = c?.plannedChangeMinutes || 0;
  const n = minutesBetween(leg1Eta(v), leg2Dep(v));
  const extra = v.trip.extraChangeMinutes;
  const platformReason = c && c.leg1Track && c.leg2Track
    ? (c.leg1Track !== c.leg2Track ? `to change platform (track ${c.leg1Track} to ${c.leg2Track})` : "safety margin")
    : "because the platform is not known yet";

  const stateColour = { SAFE: "safe", AT_RISK: "risk", VERY_TIGHT: "tight", MISSED: "missed" }[c?.state] || "wait";
  return el("div", { class: "window", style: `--c: var(--${stateColour})` },
    el("div", { class: "scale", role: "img",
                "aria-label": `You arrive ${hel(eta)}; ${v.trip.leg2.train} leaves ${hel(dep)}: ${n} minutes to change.` },
      el("div", { class: "base" }),
      m ? el("div", { class: "bar min", style: `left:${pct(eta)};width:${width(m * MIN)}` }) : null,
      p > m ? el("div", { class: "bar plat", style: `left:${pct(eta + m * MIN)};width:${width((p - m) * MIN)}` }) : null,
      el("div", { class: "mark arr", style: `left:${pct(eta)}` },
        el("span", {}, el("b", {}, hel(eta)), "You arrive")),
      el("div", { class: "mark dep", style: `left:${pct(dep)}` },
        el("span", {}, el("b", {}, hel(dep)), `${v.trip.leg2.train} ${c?.leg2Departed ? "left" : "leaves"}`)),
      el("div", { class: "mark now", id: "now-mark", hidden: true }, el("span", {}, "Now"))),
    c ? el("div", { class: "legend" },
      el("span", {}, el("i", { class: "min" }), `About ${m} min to change trains` + (extra ? ` (including your ${extra} extra)` : "")),
      p > m ? el("span", {}, el("i", { class: "plat" }), `${p - m} more min ${platformReason}`) : null) : null,
    el("p", { class: "sum" }, el("b", { class: "t" }, `${n} minutes`), ` between arriving at ${hel(eta)} and `,
      `${v.trip.leg2.train} leaving at ${hel(dep)}`, c ? `. We plan for ${p} minutes.` : "."),
    el("p", { class: "muted small" },
      "Change times are approximate: they vary from person to person and station to station."));
}

function strip(v) {
  const now = serverNow();
  const arrived = now > Date.parse(leg1Eta(v));
  const st = (code, time, change) => el("div", { class: "st" + (change ? " change" : "") },
    el("b", {}, stationName(code)), el("div", { class: "t" }, time));
  return el("div", { class: "strip" },
    st(v.trip.origin, hel(v.trip.leg1.departure)),
    el("div", { class: "seg" + (arrived ? " done" : "") },
      el("div", { class: "pos", id: "pos1", hidden: true, title: `${v.trip.leg1.train}, estimated position` }),
      el("span", { class: "lbl" }, badge(v.trip.leg1.train), v.trip.leg1.train.split(" ").slice(1).join(" "))),
    st(v.trip.transfer, `${hel(leg1Eta(v))} – ${hel(leg2Dep(v))}`, true),
    el("div", { class: "seg" + (v.lastCheck?.leg2Departed ? " done" : "") },
      el("span", { class: "lbl" }, badge(v.trip.leg2.train), v.trip.leg2.train.split(" ").slice(1).join(" "))),
    st(v.trip.destination, hel(v.trip.leg2.arrival)));
}

const fact = (k, val, sub) => el("div", {}, el("dt", {}, k), el("dd", {}, val, sub ? el("span", { class: "s" }, sub) : null));

function renderJourney(v, outbox) {
  const c = hasCheck(v) ? v.lastCheck : null;
  const s = stateText(v);
  const T = stationName(v.trip.transfer);
  const active = v.status === "ACTIVE";
  const quality = { ACTUAL: "actual time", LIVE_ESTIMATE: "live estimate", SCHEDULE_ONLY: "timetable only" }[c?.leg1EtaQuality];
  const showAlt = c?.alternative && s.state !== "SAFE";
  if (lastState && lastState !== s.state) announce(`${s.tag}. ${s.headline}`);
  lastState = s.state;

  setNotices(
    !v.emailConfirmed && active ? el("div", { class: "notice info" }, el("div", { class: "wrap" },
      el("span", {}, v.message),
      CFG.local ? el("button", { onclick: () => confirmDemo(v.id) }, "Confirm email (demonstration)") : null)) : null,
    v.lastCheck?.note && v.lastCheck.note !== HELD_NOTE
      ? el("div", { class: "notice warn" }, el("div", { class: "wrap" }, el("span", {}, v.lastCheck.note))) : null,
    !active ? el("div", { class: "notice" }, el("div", { class: "wrap" }, el("span", {}, v.message))) : null);

  setPage(el("section", { class: "page wrap" }, el("div", { class: "cols" },
    el("div", {},
      el("div", { class: `status ${s.state}` },
        el("div", { class: "head" },
          el("div", { class: "tag" }, s.tag),
          el("div", { class: "headline" }, s.headline),
          el("p", { class: "advice" }, s.text)),
        el("div", { class: "clockrow" },
          el("div", {},
            el("div", { class: "k" }, c?.leg2Departed ? `${v.trip.leg2.train} left ${T} at` : `${v.trip.leg2.train} leaves ${T} in`),
            el("div", { class: "count", id: "countdown" }, "…")),
          showAlt
            ? el("div", {}, el("div", { class: "k" }, s.state === "MISSED" ? "Next train" : "If you miss it"),
                el("div", { class: "alt t" }, `${nb(c.alternative)} at ${hel(c.alternativeDeparture)}`),
                el("div", { class: "k" }, `${ist(c.alternativeDeparture)} IST`))
            : el("div", {}, el("div", { class: "k" }, "Time to change trains"),
                el("div", { class: "alt t" }, c ? `${c.minutesToChange} min` : "Not checked yet"),
                el("div", { class: "k" }, c ? `we plan for ${c.plannedChangeMinutes} min` : ""))),
        el("div", { class: "clock", id: "freshness" })),

      el("div", { class: "block" }, el("h2", {}, `Your change at ${T}`), changeWindow(v)),

      el("div", { class: "block" },
        el("h2", {}, `Journey: ${stationName(v.trip.origin)} to ${stationName(v.trip.destination)}`), strip(v))),

    el("aside", { class: "side" },
      el("section", {},
        el("h2", {}, "Journey details"),
        el("dl", { class: "facts" },
          fact(`${v.trip.leg1.train} arrives at ${T}`, both(leg1Eta(v)),
            [quality || "timetable", c?.leg1Track ? `track ${c.leg1Track}` : null].filter(Boolean).join(", ")),
          fact(`${v.trip.leg2.train} ${c?.leg2Departed ? "left" : "leaves"} ${T}`, both(leg2Dep(v)),
            c?.leg2Track ? `track ${c.leg2Track}` : "track not known yet"),
          fact("Next train if you miss it", c?.alternative ? `${c.alternative} at ${hel(c.alternativeDeparture)}` : "Not needed so far",
            c?.alternative ? both(c.alternativeDeparture) : "we look one up if your change becomes tight"),
          fact("Last checked", c ? both(v.lastCheck.checkedAt) : "Not yet", c?.lastAlertSubject ? `Last email: ${c.lastAlertSubject}` : null),
          fact("Alerts sent to", v.email, v.emailConfirmed ? "confirmed" : "waiting for you to confirm"))),
      el("section", {},
        el("div", { class: "row" },
          active ? el("button", { class: "quiet", onclick: () => stop(v.id) }, "Stop watching") : null,
          el("button", { class: "quiet", onclick: copyLink }, "Copy link")),
        el("p", { style: "margin-top:14px" }, el("a", { href: "#/" }, "Check another connection"))),
      CFG.local ? el("section", { class: "mails" },
        el("h2", {}, "Emails sent"),
        outbox.length ? [...outbox].reverse().map((mail, i) => el("details", { open: i === 0 },
          el("summary", {}, el("span", {}, el("b", {}, mail.subject), el("span", { class: "muted small" }, mail.to)),
            el("span", { class: "when t" }, hel(mail.sentAt))),
          el("pre", {}, mail.body))) : el("p", {}, "None yet.")) : null))));
  tick();
}

async function confirmDemo(id) {
  await api("POST", `/dev/confirm/${id}`).catch(() => {});
  toast("Email confirmed. Alerts are on.");
  refresh(id);
}

async function stop(id) {
  const yes = await confirmDialog({
    title: "Stop watching this journey?",
    body: "You will not receive any more emails about it. You can always start again from the home page.",
    confirmLabel: "Stop watching",
  });
  if (!yes) return;
  try {
    await api("DELETE", `/journeys/${id}`);
    toast("Stopped. You won't get more emails about this journey.");
  } catch (e) { toast(e.message); }
  refresh(id);
}

function copyLink() {
  if (!navigator.clipboard) { toast("Copy the address from your browser's address bar."); return; }
  navigator.clipboard.writeText(location.href).then(() => toast("Link copied"), () => toast("Couldn't copy the link."));
}
