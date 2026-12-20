// Builds a standalone, no-login preview of the Car home prototype from the
// design canvas screens (src/*.dc.html, copied from the claude.ai design).
// Output: dist/index.html, published at https://docunest.github.io/ANDROID-APPS/dock-preview/
// Usage: node dock/tools/preview/build.mjs [outDir]
import { readFileSync, writeFileSync, mkdirSync, readdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { createHash } from "node:crypto";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const out = process.argv[2] || join(here, "dist");
const order = ["Main", "Camper", "Apps"];
const files = readdirSync(join(here, "src")).filter((f) => f.endsWith(".dc.html"))
  .map((f) => f.replace(".dc.html", ""))
  .sort((a, b) => (order.indexOf(a) + 99) % 99 - (order.indexOf(b) + 99) % 99);

const pick = (s, re) => (s.match(re) || [, ""])[1];
const head = new Set();
const screens = {};
for (const name of files) {
  const src = readFileSync(join(here, "src", name + ".dc.html"), "utf8");
  const helmet = pick(src, /<helmet>([\s\S]*?)<\/helmet>/);
  for (const m of helmet.matchAll(/<link[^>]*>|<style>[\s\S]*?<\/style>/g)) head.add(m[0]);
  const xdc = pick(src, /<x-dc>([\s\S]*?)<\/x-dc>/).replace(/<helmet>[\s\S]*?<\/helmet>/, "").trim();
  const code = pick(src, /<script type="text\/x-dc"[^>]*>([\s\S]*?)<\/script>/);
  screens[name] = { html: xdc, code };
}

// The builder's own code counts too: a fix in the page runtime must reload the head unit as well.
const HASH = createHash("sha256").update(JSON.stringify(screens)).update(readFileSync(fileURLToPath(import.meta.url))).digest("hex").slice(0, 12);
const page = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Car home — preview</title>
${[...head].join("\n")}
<style>
html,body{margin:0;height:100%;background:#000;overflow:hidden}
#live{position:fixed;left:10px;bottom:10px;z-index:9;padding:6px 12px;border-radius:14px;background:rgba(0,0,0,0.75);color:#3DDC97;font:600 13px system-ui,sans-serif;pointer-events:none}
#live.up{background:#2E8BFF;color:#fff;font-size:20px;padding:12px 20px}
#stage{position:absolute;left:0;top:0;width:1920px;height:720px;transform-origin:0 0}
</style>
</head>
<body>
<div id="stage"></div>
<div id="live">LIVE · ${HASH}</div>
<script>
const SCREENS = ${JSON.stringify(screens)};
const stage = document.getElementById("stage");
let current = null;

function fit() {
  const s = Math.min(innerWidth / 1920, innerHeight / 720);
  stage.style.transform = "translate(" + (innerWidth - 1920 * s) / 2 + "px," + (innerHeight - 720 * s) / 2 + "px) scale(" + s + ")";
}
addEventListener("resize", fit);
addEventListener("load", fit); // a WebView can report 0×0 until its first layout

class DCLogic {
  constructor(props) { this.props = props || {}; this.state = {}; }
  setState(p) { Object.assign(this.state, p); render(); }
  forceUpdate() { render(); }
}

const instances = {};
const templates = {};
function logic(name) {
  if (!instances[name]) {
    const C = new Function("DCLogic", SCREENS[name].code + "\\nreturn Component;")(DCLogic);
    instances[name] = new C({});
    const t = document.createElement("template");
    t.innerHTML = SCREENS[name].html;
    templates[name] = t.content;
  }
  return instances[name];
}

function look(scope, path) {
  path = path.trim();
  if (path === "true") return true;
  if (path === "false") return false;
  if (/^-?\\d+(\\.\\d+)?$/.test(path)) return Number(path);
  return path.split(".").reduce((o, k) => (o == null ? undefined : o[k]), scope);
}
function interp(scope, s) {
  return s.replace(/\\{\\{([^}]+)\\}\\}/g, (_, p) => { const v = look(scope, p); return v == null ? "" : String(v); });
}
const WHOLE = /^\\s*\\{\\{([^}]+)\\}\\}\\s*$/;

// Events: handlers live on the element (el.__h) behind one listener per type, so a re-render can
// hand fresh handlers to the SAME DOM nodes. render() patches the live DOM instead of replacing it:
// scroll position, smooth scrolling, swipes and focus survive setState().
function dispatch(e) {
  const h = this.__h && this.__h[e.type];
  if (h) h(e);
  if (e.type === "click" && this.__link) this.__link(e);
}
function listen(el, type) {
  el.__ht = el.__ht || {};
  if (!el.__ht[type]) { el.__ht[type] = 1; el.addEventListener(type, dispatch); }
}
function build(node, scope, parent) {
  if (node.nodeType === 3) { parent.appendChild(document.createTextNode(interp(scope, node.data))); return; }
  if (node.nodeType !== 1) return;
  const tag = node.localName;
  if (tag === "sc-for") {
    const list = look(scope, (node.getAttribute("list").match(WHOLE) || [, ""])[1]) || [];
    const as = node.getAttribute("as") || "item";
    list.forEach((item, i) => node.childNodes.forEach((c) => build(c, Object.assign({}, scope, { [as]: item, $index: i }), parent)));
    return;
  }
  if (tag === "sc-if") {
    const v = look(scope, (node.getAttribute("value").match(WHOLE) || [, ""])[1]);
    if (v) node.childNodes.forEach((c) => build(c, scope, parent));
    return;
  }
  const el = node.cloneNode(false);
  el.__h = {};
  for (const a of [...node.attributes]) {
    const whole = a.value.match(WHOLE);
    if (a.name.startsWith("on")) {
      el.removeAttribute(a.name);
      const fn = whole ? look(scope, whole[1]) : null;
      if (typeof fn === "function") { el.__h[a.name.slice(2)] = fn; listen(el, a.name.slice(2)); }
    } else if (a.value.includes("{{")) {
      el.setAttribute(a.name, interp(scope, a.value));
    }
  }
  if (tag === "a") {
    el.__link = function (e) {
      const href = this.getAttribute("href") || "";
      const m = href.match(/([A-Za-z0-9_-]+)\\.dc\\.html$/);
      if (m && SCREENS[m[1]]) { e.preventDefault(); go(m[1]); }
      else if (href.startsWith("#")) e.preventDefault();
    };
    listen(el, "click");
  }
  node.childNodes.forEach((c) => build(c, scope, el));
  parent.appendChild(el);
}

function patch(oldP, newP) {
  const nn = Array.prototype.slice.call(newP.childNodes);
  for (let i = 0; i < nn.length; i++) {
    const n = nn[i], o = oldP.childNodes[i];
    if (!o) { oldP.appendChild(n); continue; }
    if (o.nodeType !== n.nodeType || o.nodeName !== n.nodeName) { oldP.replaceChild(n, o); continue; }
    if (n.nodeType === 3) { if (o.data !== n.data) o.data = n.data; continue; }
    if (n.nodeType !== 1) continue;
    for (const a of Array.prototype.slice.call(o.attributes)) if (!n.hasAttribute(a.name)) o.removeAttribute(a.name);
    for (const a of Array.prototype.slice.call(n.attributes)) if (o.getAttribute(a.name) !== a.value) o.setAttribute(a.name, a.value);
    o.__h = n.__h || {};
    o.__link = n.__link;
    for (const t in o.__h) listen(o, t);
    if (o.__link) listen(o, "click");
    patch(o, n);
  }
  while (oldP.childNodes.length > nn.length) oldP.removeChild(oldP.lastChild);
}

function render() {
  const L = logic(current);
  const scope = L.renderVals();
  const fresh = document.createElement("div");
  templates[current].childNodes.forEach((c) => build(c, scope, fresh));
  // Patch, never replaceChildren(): the head unit's WebView predates it (Chrome 86).
  if (stage.__screen !== current) { stage.textContent = ""; stage.__screen = current; }
  patch(stage, fresh);
}
function go(name) { current = name; location.hash = name; render(); }

// Auto-refresh: check version.json every 3 s; reload when the build hash changes.
const MY_HASH = "${HASH}";
const live = document.getElementById("live");
let lastOk = Date.now();
setInterval(async () => {
  try {
    const r = await fetch("version.json?t=" + Date.now(), { cache: "no-store" });
    const v = await r.json();
    lastOk = Date.now();
    if (v.hash && v.hash !== MY_HASH) {
      live.className = "up"; live.textContent = "New version — updating…";
      setTimeout(() => location.replace(location.pathname + "?v=" + v.hash + location.hash), 600);
    }
  } catch (e) {}
  if (live.className !== "up") live.textContent = (Date.now() - lastOk < 10000 ? "LIVE · " : "OFFLINE · ") + MY_HASH;
}, 3000);

fit();
go(SCREENS[location.hash.slice(1)] ? location.hash.slice(1) : Object.keys(SCREENS)[0]);
</script>
</body>
</html>
`;
mkdirSync(out, { recursive: true });
writeFileSync(join(out, "index.html"), page);
// Tiny file the head unit polls every few seconds; reload the page only when "hash" changes.
writeFileSync(join(out, "version.json"), JSON.stringify({ hash: HASH, built: new Date().toISOString() }) + "\n");
console.log("preview: " + files.join(", ") + " → " + join(out, "index.html"));
