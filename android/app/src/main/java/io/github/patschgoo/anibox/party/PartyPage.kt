package io.github.patschgoo.anibox.party

/** The guests' page (a copy of the PC's web/party.html without its fonts). */
internal object PartyPage {
    val HTML: String = """<!doctype html>
<!-- AniBox party queue on the Shield: the page friends open from the QR code (party/MovieNight.kt; the PC's web/party.html). -->
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="theme-color" content="#07090C">
<meta name="referrer" content="no-referrer">
<title>AniBox party</title>
<style>
:root{--bg:#07090C;--s1:#0F1319;--s2:#161B23;--line:#1A2029;--line2:#252C37;--text:#E9EEF4;--muted:#93A0AF;--acc:#7FD3FF;--on:#04121B;--red:#E0434C}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
body{margin:0;background:var(--bg);color:var(--text);font:16px/1.4 system-ui,sans-serif}
main{max-width:560px;margin:0 auto;padding:calc(16px + env(safe-area-inset-top)) 16px 24px}
h1{font-weight:700;font-size:22px;margin:4px 0 14px}h2{font-size:16px;margin:0 0 10px}
.card{background:var(--s1);border:1px solid var(--line);border-radius:18px;padding:14px;margin-bottom:12px}
.muted{color:var(--muted);font-size:14px}
input{font:inherit;width:100%;min-height:44px;padding:10px 12px;border-radius:12px;border:1px solid var(--line2);background:var(--s2);color:var(--text)}
button{font:inherit;min-height:44px;border:0;border-radius:999px;padding:10px 16px;background:var(--acc);color:var(--on);cursor:pointer}
button.flat{background:var(--s2);color:var(--text);border:1px solid var(--line2)}
.row{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
.list{list-style:none;margin:0;padding:0}.list li{display:flex;gap:8px;align-items:center;justify-content:space-between;padding:8px 0;border-bottom:1px solid var(--line)}
.list li:last-child{border:0}.by{color:var(--muted);font-size:13px}
.bar{height:6px;background:var(--line2);border-radius:3px;overflow:hidden;margin:10px 0}.bar i{display:block;height:100%;background:var(--acc);width:0}
#msg{min-height:20px}
</style>
</head>
<body><main>
<h1>&#127871; Movie night</h1>
<div class="card"><label class="muted" for="name">Your name</label><input id="name" maxlength="40" placeholder="Guest"></div>
<div class="card"><h2>Playing now</h2><div id="now" class="muted">Nothing is playing yet.</div><div class="bar"><i id="pos"></i></div>
<div class="row" id="remote" hidden>
<button class="flat" data-c="prev" aria-label="Previous">&#9198;</button>
<button class="flat" data-c="seek-rel" data-v="-10" aria-label="Back 10 seconds">-10 s</button>
<button data-c="play-pause" id="pp">Pause</button>
<button class="flat" data-c="seek-rel" data-v="30" aria-label="Forward 30 seconds">+30 s</button>
<button class="flat" data-c="next" aria-label="Next">&#9197;</button></div></div>
<div class="card"><h2>Up next</h2><ul class="list" id="items"></ul><p class="muted" id="empty">Nothing picked yet. Add something below.</p></div>
<div class="card"><h2>Add from the library</h2>
<input id="q" type="search" placeholder="Search a show or film" aria-label="Search the library">
<ul class="list" id="results"></ul><p id="msg" class="muted" role="status"></p></div>
</main>
<script>
// Final review #24: German for guests whose phone is set to German (the window's de.js isn't loaded here).
var DE = /^de\b/i.test(navigator.language || "") ? {
  "Movie night": "Filmabend", "\ud83c\udf7f Movie night": "\ud83c\udf7f Filmabend", "Your name": "Dein Name", "Guest": "Gast", "Playing now": "Läuft gerade",
  "Nothing is playing yet.": "Noch läuft nichts.", "Previous": "Zurück", "Next": "Weiter", "Pause": "Pause", "Play": "Abspielen",
  "Back 10 seconds": "10 Sekunden zurück", "Forward 30 seconds": "30 Sekunden vor", "Up next": "Als Nächstes",
  "Nothing picked yet. Add something below.": "Noch nichts ausgewählt. Füg unten etwas hinzu.",
  "Add from the library": "Aus der Bibliothek hinzufügen", "Search a show or film": "Serie oder Film suchen",
  "Search the library": "Bibliothek durchsuchen", "added by": "hinzugefügt von", "Play now": "Jetzt abspielen",
  "Episodes": "Folgen", "episodes": "Folgen", "video": "Video", "Back": "Zurück", "Add": "Hinzufügen", "Added.": "Hinzugefügt.",
  "Nothing found.": "Nichts gefunden.", "paused": "pausiert", "That didn't work.": "Das hat nicht geklappt.",
  "AniBox can't be reached. Is the party still on?": "AniBox ist nicht erreichbar. Läuft der Filmabend noch?",
  "That's on the list already.": "Das steht schon auf der Liste.", "The list is full.": "Die Liste ist voll.",
  "You added a lot already. Wait until some have played.": "Du hast schon viel hinzugefügt. Warte, bis einiges gelaufen ist.",
  "The host turned the remote off.": "Der Gastgeber hat die Fernbedienung ausgeschaltet.",
  "That episode isn't in the library.": "Diese Folge ist nicht in der Bibliothek.", "That isn't on the list.": "Das steht nicht auf der Liste.",
  "Show not found": "Serie nicht gefunden", "The library isn't loaded yet.": "Die Bibliothek ist noch nicht geladen.",
  "That episode can't be played here.": "Diese Folge lässt sich hier nicht abspielen."
} : null;
function t(x) { return DE && DE[x] || x; }
if (DE) {
  document.documentElement.lang = "de"; document.title = "AniBox " + t("Movie night");
  Array.prototype.forEach.call(document.querySelectorAll("h1,h2,label,p,button,#now"), function (el) {
    el.childNodes.forEach(function (n) { if (n.nodeType === 3 && n.nodeValue.trim()) { var k = n.nodeValue.trim(); if (DE[k]) n.nodeValue = n.nodeValue.replace(k, DE[k]); } });
  });
  Array.prototype.forEach.call(document.querySelectorAll("[aria-label],[placeholder]"), function (el) {
    ["aria-label", "placeholder"].forEach(function (a) { var v = el.getAttribute(a); if (v && DE[v]) el.setAttribute(a, DE[v]); });
  });
}
var ${"$"} = function (id) { return document.getElementById(id); }, control = false, openShow = "";
try { ${"$"}("name").value = localStorage.getItem("name") || ""; } catch (e) {}
${"$"}("name").onchange = function () { try { localStorage.setItem("name", ${"$"}("name").value); } catch (e) {} };
function esc(t) { var d = document.createElement("div"); d.textContent = t == null ? "" : String(t); return d.innerHTML; }
function fmt(s) { s = Math.floor(s || 0); return Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0"); }
function say(t) { ${"$"}("msg").textContent = t; }
function get(p) { return fetch(p).then(function (r) { return r.json(); }); }
function post(p, b) { return fetch(p, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(b) }).then(function (r) { return r.json(); }); }
function answer(r, ok) { if (r && r.ok === false) say(t(r.error || "That didn't work.")); else if (ok) say(t(ok)); poll(); }
function draw(s) {
  control = s.control; ${"$"}("remote").hidden = !(control && s.active);
  ${"$"}("now").textContent = s.active ? s.title + (s.sub ? " · " + s.sub : "") + (s.dur ? " · " + fmt(s.pos) + " / " + fmt(s.dur) : "") + (s.paused ? " · " + t("paused") : "") : t("Nothing is playing yet.");
  ${"$"}("pos").style.width = (s.dur ? Math.min(100, 100 * s.pos / s.dur) : 0) + "%";
  ${"$"}("pp").textContent = t(s.paused ? "Play" : "Pause");
  ${"$"}("empty").hidden = s.items.length > 0;
  ${"$"}("items").innerHTML = s.items.map(function (i) {
    return "<li><div>" + esc(i.title) + '<div class="by">' + t("added by") + " " + esc(i.by) + "</div></div>" +
      (control ? '<button class="flat" data-jump="' + esc(i.key) + '">' + t("Play now") + '</button>' : "") + "</li>";
  }).join("");
}
function poll() { return get("api/state").then(draw).catch(function () { say(t("AniBox can't be reached. Is the party still on?")); }); }
function search() {
  openShow = "";
  get("api/shows?q=" + encodeURIComponent(${"$"}("q").value)).then(function (d) {
    ${"$"}("results").innerHTML = d.shows.map(function (s) {
      return '<li><div>' + esc(s.title) + '<div class="by">' + s.episodes + " " + t(s.episodes === 1 ? "video" : "episodes") + '</div></div><button class="flat" data-show="' + esc(s.id) + '">' + t("Episodes") + '</button></li>';
    }).join("") || '<li class="muted">' + t("Nothing found.") + '</li>';
  });
}
function episodes(id) {
  get("api/episodes?show=" + encodeURIComponent(id)).then(function (d) {
    if (d.ok === false) { say(t(d.error)); return; }
    openShow = id;
    ${"$"}("results").innerHTML = '<li><b>' + esc(d.title) + '</b><button class="flat" id="back">' + t("Back") + '</button></li>' + d.episodes.map(function (e) {
      return "<li><div>" + esc(e.label) + '</div><button data-add="' + esc(e.key) + '">' + t("Add") + '</button></li>';
    }).join("");
    ${"$"}("back").onclick = search;
  });
}
var timer;
${"$"}("q").addEventListener("input", function () { clearTimeout(timer); timer = setTimeout(search, 300); });
document.body.addEventListener("click", function (e) {
  var b = e.target.closest("button"); if (!b) return;
  if (b.dataset.show) episodes(b.dataset.show);
  else if (b.dataset.add) post("api/add", { key: b.dataset.add, name: ${"$"}("name").value }).then(function (r) { answer(r, "Added."); });
  else if (b.dataset.jump) post("api/cmd", { cmd: "jump", key: b.dataset.jump }).then(function (r) { answer(r); });
  else if (b.dataset.c) post("api/cmd", { cmd: b.dataset.c, value: b.dataset.v ? Number(b.dataset.v) : null }).then(function (r) { answer(r); });
});
search(); poll(); setInterval(poll, 2000);
</script>
</body></html>
"""
}
