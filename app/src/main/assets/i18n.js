/* Spanish for Spanish phones (founder, Oct 28: "a Spanish version of it all"). A page sets window.ES = {"English": "Español"}
   and calls translate() once it has drawn itself: every visible English text found in ES is swapped. Text the page changes
   later goes through T(). Any other language stays English. In Spanish a sign is a "gesto" (founder: "Mis gestos"). */
var LANG = (navigator.language || "en").slice(0, 2).toLowerCase();
function T(s) { return LANG === "es" && window.ES && Object.prototype.hasOwnProperty.call(ES, s) ? ES[s] : s; }
function translate(root) {
  if (LANG !== "es" || !window.ES) return;
  document.documentElement.lang = "es";
  var w = document.createTreeWalker(root || document.body, NodeFilter.SHOW_TEXT, null), n, list = [];
  while ((n = w.nextNode())) list.push(n);
  list.forEach(function (n) { var k = n.nodeValue.trim(); if (k && Object.prototype.hasOwnProperty.call(ES, k)) n.nodeValue = n.nodeValue.replace(k, ES[k]); });
  document.querySelectorAll("[alt],[aria-label],[placeholder],[title]").forEach(function (e) {
    ["alt", "aria-label", "placeholder", "title"].forEach(function (a) { var v = e.getAttribute(a); if (v && Object.prototype.hasOwnProperty.call(ES, v)) e.setAttribute(a, ES[v]); });
  });
}
