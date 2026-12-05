/* ===========================================================================
   STRIDE — the progress screen
   ---------------------------------------------------------------------------
   One person's history, looked at between runs: totals, the last eight weeks,
   how the pace has moved, bests, and the workouts themselves.

   This file lays things out and nothing else. Every figure and label comes
   from Progress.kt as JSON, already in the walker's units — the same division
   of labour as stride-training.js, whose frame (.tv, .th, .tbar) it borrows.
   Nothing here can move the belt: it reads one bridge call and draws it.

   Chromium 83 on the console: no flexbox `gap`, no `inset`, no `aspect-ratio`.
   =========================================================================== */
(function (global) {
'use strict';

var S = global.STRIDE, $ = S.$, tap = S.tap, esc = S.esc;

var root = null;
var FEEL = ['', 'TOO EASY', 'ABOUT RIGHT', 'TOO HARD'];

function has() { return !!(global.Stride && global.Stride.progress); }

function load() {
  try { return JSON.parse(global.Stride.progress()); } catch (e) { return null; }
}

/** Is there somebody to have a history? A guest has no name and keeps none. */
function available() {
  if (!has()) return false;
  var d = load();
  return !!(d && d.who);
}

function bars(items, nowLast) {
  var b = '<div class="pbars">', l = '<div class="plabs">';
  items.forEach(function (it, i) {
    b += '<div class="pb' + (nowLast && i === items.length - 1 ? ' now' : '') + '">' +
         (it.text ? '<em>' + esc(it.text) + '</em>' : '') +
         '<i style="height:' + Math.max(0, Math.min(100, it.pct)) * 0.78 + '%"></i></div>';
    l += '<span>' + esc(it.label || '') + '</span>';
  });
  return b + '</div>' + l + '</div>';
}

function html(d) {
  var h = '<div class="tv">';
  var t = d.totals;
  h += '<div class="thead"><div><div class="th">' + esc(d.who) + '</div>' +
       '<div class="tsub">' + (d.count ? 'Every workout recorded on this treadmill' : 'Nothing recorded yet') +
       '</div></div>';
  if (t) {
    h += '<div class="ptot">' +
         '<div><b>' + t.workouts + '</b><span>workouts</span></div>' +
         '<div><b>' + esc(t.distance) + '</b><span>distance</span></div>' +
         '<div><b>' + esc(t.time) + '</b><span>time</span></div>' +
         '<div><b>' + esc(t.climb) + '</b><span>climbed</span></div></div>';
  }
  h += '</div>';

  if (d.plan) {
    var p = d.plan;
    h += '<div class="pplan"><span>' + esc(p.title) + '</span>' +
         '<div class="tprog"><i style="width:' + Math.round(p.done / Math.max(1, p.total) * 100) + '%"></i></div>' +
         '<span>' + p.done + ' of ' + p.total + ' runs · week ' + p.week + ' of ' + p.weeks + '</span></div>';
    if (p.note) h += '<div class="pnote">' + esc(p.note) + '</div>';
  }

  if (!d.count) {
    h += '<div class="pempty"><b>Your first workout starts the record.</b>' +
         '<span>Anything over three minutes and 300 m is kept here, on the console.</span></div>';
  } else {
    h += '<div class="pcols">';
    h += '<div class="pcol"><div class="pk">Last eight weeks</div>' +
         (d.weeks ? bars(d.weeks, true) + '<div class="pnote">' + esc(d.weeksNote || '') + '</div>'
                  : '<div class="pnote">The console’s clock is not set yet, so there are no dates to sort by.</div>') +
         '</div>';
    h += '<div class="pcol"><div class="pk">Pace</div>' +
         (d.trend ? bars(d.trend.map(function (x) { return { pct: x.pct }; }), true) +
                    '<div class="pnote">' + esc(d.trendNote || '') + '</div>'
                  : '<div class="pnote">Shown once there are two workouts of a kilometre or more.</div>') +
         '</div>';
    h += '<div class="pcol"><div class="pk">Bests</div>' +
         (d.bests || []).map(function (b) {
           return '<div class="pbest"><span class="bk">' + esc(b.k) + '</span><span class="bv">' +
                  esc(b.v) + (b.when ? '<small>' + esc(b.when) + '</small>' : '') + '</span></div>';
         }).join('') + '</div>';
    h += '</div>';

    h += '<div class="plist">' + (d.recent || []).map(function (r) {
      return '<div class="prow"><span class="w">' + esc(r.when || 'no date') + '</span>' +
             '<span class="n">' + esc(r.title) + '</span>' +
             '<span class="d">' + esc(r.dist) + '</span>' +
             '<span class="t">' + esc(r.time) + '</span>' +
             '<span class="p">' + esc(r.pace) + '</span>' +
             '<span class="h">' + esc(r.pulse) + '</span>' +
             '<span class="f f' + (r.feel || 0) + '">' + FEEL[r.feel || 0] + '</span></div>';
    }).join('') + '</div>';
  }

  h += '<div class="tbar"><button id="pClose">← BACK</button></div></div>';
  return h;
}

function open() {
  if (!has()) return;
  var d = load();
  if (!d || !d.who) return;
  root = $('progressLayer');
  root.innerHTML = html(d);
  tap($('pClose'), close);
  root.classList.add('show');
}

function close() {
  if (root) { root.classList.remove('show'); root.innerHTML = ''; }
}

global.STRIDE_PROGRESS = {
  available: available,
  open: open,
  close: close
};

})(window);
