/* ===========================================================================
   STRIDE — training mode screens
   ---------------------------------------------------------------------------
   The Train tile, and everything between tapping it and the belt starting:
   the five questions, the plan preview, plan home, the whole-plan grid and a
   single workout's card.

   This file lays things out and nothing else. Every label, pace, distance and
   rule comes from Training.kt as JSON, already in the walker's units, so the
   km / miles setting and the plan logic live in one place. Nothing here moves
   the belt except the one call to Stride.chooseTraining.

   Chromium 83 on the console: no flexbox `gap`, no `inset`, no `aspect-ratio`.
   =========================================================================== */
(function (global) {
'use strict';

var S = global.STRIDE, $ = S.$, tap = S.tap, esc = S.esc;

var root = null;        // the #train layer
var view = '';          // setup | plan | home | card
var ans = {};           // the five answers being edited
var opt = null;         // Training.options for them
var state = null;       // Stride.trainingState()
var preview = null;     // a plan built but not saved
var saved = false;      // is the grid showing the saved plan or a preview
var cardId = '', cardFrom = 'home';
var endArmedAt = 0;

function parse(text) {
  try { return text ? JSON.parse(text) : null; } catch (e) { return null; }
}
function has() { return !!(global.Stride && global.Stride.trainingState); }
function plan() { return state && state.plan ? state.plan : null; }
function refresh() { state = has() ? parse(global.Stride.trainingState()) : null; return state; }
function loadOpt() {
  opt = parse(global.Stride.trainingOptions(JSON.stringify(ans)));
  if (opt) ans = opt.answers;
}

/* --- the tile on "On your own, or guided?" -------------------------------- */
function tile() {
  var b = $('pickTrain');
  if (!b) return;
  refresh();
  var ok = !!(state && state.available);
  b.style.display = ok ? '' : 'none';
  var p = plan();
  b.classList.toggle('on', !!p);
  var hint = $('trainHint'), bar = $('trainBar');
  if (p && p.today) {
    hint.innerHTML = '<b>' + esc(p.today.title) + '</b>week ' + p.today.week + ' · run ' + p.today.run;
  } else if (p) {
    hint.textContent = 'every run is done or skipped';
  } else {
    hint.textContent = 'build a plan for a race';
  }
  bar.style.display = p ? 'block' : 'none';
  if (p) bar.firstChild.style.width = Math.round(p.done / Math.max(1, p.total) * 100) + '%';
  /* Four tiles do not fit at full width, should a fourth ever join these. */
  var row = b.parentNode, shown = 0;
  for (var i = 0; i < row.children.length; i++) if (row.children[i].style.display !== 'none') shown++;
  row.classList.toggle('four', shown >= 4);
}

/* --- pieces ---------------------------------------------------------------- */
function chips(key, items, current) {
  return items.map(function (it) {
    return '<button class="tchip' + (String(it[0]) === String(current) ? ' on' : '') +
           '" data-a="set" data-k="' + key + '" data-v="' + esc(String(it[0])) + '">' + esc(it[1]) + '</button>';
  }).join('');
}

function bars(profile) {
  var max = 0;
  profile.forEach(function (s) { if (s[1] > max) max = s[1]; });
  return '<div class="tprof">' + profile.map(function (s) {
    return '<i style="flex-grow:' + Math.max(1, s[0]) + ';height:' +
           Math.round(s[1] / (max || 1) * 100) + '%"></i>';
  }).join('') + '</div>';
}

function progress(p) {
  return '<div class="tprog"><i style="width:' + Math.round(p.done / Math.max(1, p.total) * 100) + '%"></i></div>';
}

function cardHtml(c, label) {
  return '<div class="tcard">' +
    '<div class="tcl">' + esc(label) + '</div>' +
    '<div class="tct"><span>' + esc(c.title) + '</span><small>' + esc(c.meta) + '</small></div>' +
    '<div class="tcn">' + esc(c.note) + '</div>' +
    bars(c.profile) +
    '<div class="tcp">' + esc(c.parts) + '</div>' +
  '</div>';
}

var MARK = { done: '✓', skipped: '–', todo: '○', partial: '◐' };

function gridHtml(p) {
  var per = 1;
  p.grid.forEach(function (w) { if (w.runs.length > per) per = w.runs.length; });
  return '<div class="tgrid">' + p.grid.map(function (w) {
    return '<div class="tweek"><div class="wn">WK ' + w.n + '</div><div class="runs">' +
      w.runs.map(function (r) {
        return '<div class="trun ' + r.status + (r.today ? ' today' : '') + '" style="width:' + (100 / per) + '%"' +
               (saved ? ' data-a="card" data-click="1" data-v="' + esc(r.id) + '"' : '') + '>' +
               '<b>' + MARK[r.status] + '</b> ' + esc(r.title) + '</div>';
      }).join('') + '</div><div class="wnote">' + esc(w.note) + '</div></div>';
  }).join('') + '</div>';
}

function head(p, right) {
  return '<div class="thead"><div><div class="th">' + esc(p.title) + '</div>' +
         '<div class="tsub">' + esc(p.sub) + '</div></div>' + (right || '') + '</div>';
}

function volHtml(p) {
  return '<div class="tvol">' + p.vol.map(function (v) {
    return '<i style="height:' + Math.max(6, v) + '%"></i>';
  }).join('') + '</div>';
}

/* --- views ----------------------------------------------------------------- */
var VIEWS = {

  setup: function () {
    var a = ans, o = opt;
    var timed = a.goal !== 'finish';
    var big = a.goal === 'pace' ? o.paceLabel : o.timeLabel;
    var other = a.goal === 'pace' ? 'finishing in ' + o.timeLabel : 'that is ' + o.paceLabel;
    return '<div class="tv">' +
      '<div class="th tcenter">What are you training for?</div>' +
      '<div class="trows">' +
      '<div class="trow"><div class="tl">Race</div>' +
        chips('race', o.races.map(function (r) { return [r.id, r.name]; }), a.race) + '</div>' +
      '<div class="trow"><div class="tl">Target</div>' +
        chips('goal', [['finish', 'Just finish'], ['time', 'Finish time'], ['pace', 'Pace']], a.goal) +
        (timed
          ? '<button class="tround" id="tMinus">−</button><div class="tbig" id="tBig">' + esc(big) + '</div>' +
            '<button class="tround" id="tPlus">+</button><div class="tnote" id="tOther">' + esc(other) + '</div>'
          : '<div class="tnote">' + esc(o.finishLabel) + '</div>') + '</div>' +
      '<div class="trow"><div class="tl">How long</div>' +
        chips('weeks', o.weeksAllowed.map(function (w) { return [w, w + ' wk']; }), a.weeks) + '</div>' +
      '<div class="trow"><div class="tl">How often</div>' +
        chips('perWeek', o.perWeekAllowed.map(function (n) { return [n, String(n)]; }), a.perWeek) +
        '<div class="tnote">runs a week</div></div>' +
      '<div class="trow"><div class="tl">Right now</div>' +
        chips('level', [['new', 'New to running'], ['some', 'I run sometimes'], ['regular', 'I run every week']], a.level) + '</div>' +
      '<div class="twarn" id="tWarn">' + esc(o.warning) + '</div>' +
      '</div>' +
      '<div class="tbar"><button data-a="close">← BACK</button>' +
      '<button class="primary" data-a="build">BUILD MY PLAN →</button></div></div>';
  },

  plan: function () {
    var p = saved ? plan() : preview;
    if (!p) return '';
    var foot = saved
      ? '<div class="tbar"><button data-a="home">← BACK</button>' +
        '<button class="stop" data-a="end">' + (endArmedAt ? 'TAP AGAIN TO END THE PLAN' : 'END PLAN') + '</button></div>'
      : '<div class="tbar"><button data-a="change">← CHANGE</button>' +
        '<button class="quiet" data-a="save">SAVE FOR LATER</button>' +
        '<button class="primary" data-a="start1">SAVE AND GO TO RUN 1 →</button></div>';
    return '<div class="tv">' + head(p, volHtml(p)) + gridHtml(p) +
      (saved ? '<div class="tfirst">' + p.done + ' of ' + p.total + ' runs done · tap a run to see it</div>'
             : (p.today ? '<div class="tfirst"><span>FIRST UP</span> ' + esc(p.today.title) + ' · ' +
                          esc(p.today.meta) + ' · ' + esc(p.today.pace) + '</div>' : '')) +
      foot + '</div>';
  },

  home: function () {
    var p = plan();
    if (!p) return '';
    var t = p.today;
    var body;
    if (p.away) {
      body = '<div class="tcard"><div class="tcl">WELCOME BACK</div>' +
        '<div class="tct"><span>It has been a little while.</span></div>' +
        '<div class="tcn">Pick up where you left off, or repeat week ' + p.away.week + ' first to ease back in.</div>' +
        '<div class="taway"><button class="primary" data-a="carry">CARRY ON</button>' +
        '<button data-a="repeat">REPEAT WEEK ' + p.away.week + '</button></div></div>';
    } else if (t) {
      body = cardHtml(t, 'TODAY · WEEK ' + t.week + ' · RUN ' + t.run +
        (t.status === 'partial' ? ' · STOPPED SHORT LAST TIME' : ''));
    } else {
      body = '<div class="tcard"><div class="tcl">NOTHING LEFT</div>' +
        '<div class="tct"><span>Every run is done or skipped.</span></div>' +
        '<div class="tcn">Open the whole plan to run one you skipped, or end the plan there.</div></div>';
    }
    var lines = '';
    if (p.hint) lines += '<div class="tline warm">' + esc(p.hint) + '</div>';
    if (p.last) lines += '<div class="tline"><span>LAST</span> ✓ ' + esc(p.last.title) +
      (p.last.when ? ' · ' + esc(p.last.when) : '') + ' · ' + esc(p.last.time) + '</div>';
    if (p.next) lines += '<div class="tline"><span>NEXT</span> ' + esc(p.next.title) + '</div>';
    if (p.tuneNote) lines += '<div class="tline">' + esc(p.tuneNote) + '</div>';
    var canRun = t && !p.away;
    return '<div class="tv">' +
      head(p, '<div class="tright"><div class="tsub">Week ' + p.weekNow + ' of ' + p.weeks + ' · ' +
               p.done + ' of ' + p.total + ' done</div>' +
               '<button class="tauto' + (state.autoPace ? ' on' : '') + '" data-a="auto">BELT FOLLOWS THE PLAN: ' +
               (state.autoPace ? 'ON' : 'OFF') + '</button></div>') +
      progress(p) + body + '<div class="tlines">' + lines + '</div>' +
      (canRun ? '<div class="tfoot">Clip the safety key on first. The belt starts as soon as you press START.</div>' : '') +
      '<div class="tbar"><button data-a="close">← BACK</button>' +
      '<button class="quiet" data-a="whole">WHOLE PLAN</button>' +
      (canRun ? '<button class="quiet" data-a="skip">SKIP THIS ONE</button>' +
                '<button class="primary" data-a="start">START →</button>' : '') +
      '</div></div>';
  },

  card: function () {
    var p = plan();
    var c = parse(global.Stride.trainingCard(cardId));
    if (!p || !c || !c.id) return '';
    var label = 'WEEK ' + c.week + ' · RUN ' + c.run + ' · ' +
      ({ done: 'DONE', skipped: 'SKIPPED', todo: 'TO DO', partial: 'STOPPED SHORT' })[c.status];
    var runnable = c.status !== 'done';
    return '<div class="tv">' + head(p) + cardHtml(c, label) +
      '<div class="tfoot">' + (runnable ? 'Clip the safety key on first. The belt starts as soon as you press RUN.' : '') + '</div>' +
      '<div class="tbar"><button data-a="' + (cardFrom === 'plan' ? 'whole' : 'home') + '">← BACK</button>' +
      (runnable ? '<button class="primary" data-a="run" data-v="' + esc(c.id) + '">RUN THIS ONE →</button>' : '') +
      '</div></div>';
  }
};

/* --- actions --------------------------------------------------------------- */
function act(a, d) {
  var St = global.Stride, p = plan();
  switch (a) {
    case 'close': close(); break;
    case 'set':
      ans[d.k] = (d.k === 'weeks' || d.k === 'perWeek') ? parseInt(d.v, 10) : d.v;
      // A new race or starting point brings its own sensible target.
      if (d.k === 'race' || d.k === 'level') ans.targetSec = 0;
      loadOpt(); render(); break;
    case 'build':
      preview = parse(St.trainingPreview(JSON.stringify(ans)));
      saved = false; show('plan'); break;
    case 'change': show('setup'); break;
    case 'save':
      state = parse(St.trainingCreate(JSON.stringify(ans)));
      close(); break;
    case 'start1':
      state = parse(St.trainingCreate(JSON.stringify(ans)));
      show(plan() ? 'home' : 'setup'); break;
    case 'home': endArmedAt = 0; show('home'); break;
    case 'whole': saved = true; endArmedAt = 0; show('plan'); break;
    case 'card': cardId = d.v; cardFrom = view; show('card'); break;
    case 'skip':
      if (p && p.today) state = parse(St.trainingSkip(p.today.id));
      render(); break;
    case 'carry': state = parse(St.trainingCarryOn()); render(); break;
    case 'repeat': state = parse(St.trainingRepeatWeek()); render(); break;
    case 'auto': state = parse(St.trainingAutoPace(!state.autoPace)); render(); break;
    case 'end':
      // Twice, a few seconds apart at most: a plan is weeks of somebody's ticks.
      if (endArmedAt && Date.now() - endArmedAt < 5000) {
        endArmedAt = 0;
        state = parse(St.trainingEnd());
        close();
      } else { endArmedAt = Date.now(); render(); }
      break;
    case 'start':
      if (p && p.today && St.chooseTraining) St.chooseTraining(p.today.id, false);
      break;
    case 'run':
      if (!St.chooseTraining) break;
      St.trainingUnskip(d.v);
      St.chooseTraining(d.v, false);
      break;
  }
}

function bind() {
  var els = root.querySelectorAll('[data-a]');
  Array.prototype.forEach.call(els, function (el) {
    var go = function () { act(el.dataset.a, el.dataset); };
    /* Rows of the grid take a click, not a touchstart: the grid scrolls, and a
       press that fires on first contact would make it impossible to drag. */
    if (el.dataset.click) el.addEventListener('click', go);
    else tap(el, go);
  });
  var step = function (dir) {
    opt = parse(global.Stride.trainingAdjust(JSON.stringify(ans), dir));
    if (!opt) return;
    ans = opt.answers;
    $('tBig').textContent = ans.goal === 'pace' ? opt.paceLabel : opt.timeLabel;
    $('tOther').textContent = ans.goal === 'pace' ? 'finishing in ' + opt.timeLabel : 'that is ' + opt.paceLabel;
    $('tWarn').textContent = opt.warning;
  };
  /* Hidden, for trying a session on the belt: hold the plan's name on plan home
     and today's run starts with every stretch squeezed to a few seconds. The
     plan itself is left exactly as it was. */
  if (view === 'home') {
    S.hold(root.querySelector('.th'), 1500, function () {
      var p = plan();
      if (p && p.today && !p.away && global.Stride.chooseTraining) {
        global.Stride.chooseTraining(p.today.id, true);
      }
    });
  }
  /* Minus is a quicker finish. Held, it keeps going, like the speed buttons. */
  S.stepper($('tMinus'), function () { step(-1); }, 1, 1);
  S.stepper($('tPlus'), function () { step(1); }, 1, 1);
}

function render() {
  root.innerHTML = VIEWS[view]() || '';
  bind();
}

function show(v) {
  view = v;
  render();
  root.classList.add('show');
}

function open() {
  if (!has()) return;
  root = $('train');
  refresh();
  if (!state || !state.available) return;
  endArmedAt = 0;
  if (plan()) show('home');
  else { ans = {}; loadOpt(); show('setup'); }
}

function close() {
  if (root) { root.classList.remove('show'); root.innerHTML = ''; }
  view = '';
  tile();
}

/* --- the summary -----------------------------------------------------------
   Kotlin puts the plan's verdict on the frame as `trainResult` once the belt
   stops. Drawn once per verdict rather than five times a second: the "count it
   or try again" buttons would otherwise be rebuilt under the finger.

   A run that counted is followed by one question — how did that feel? — and
   the answer moves the paces of the runs still ahead (Training.Store.feel).
   It is asked once; the verdict comes back with `feel` set and the line that
   says what changed, and the buttons give way to that. */
var sumKey = null;

function summaryTitle(s) {
  var r = s.trainResult;
  if (!r) return '';
  var t = r.title || s.plan || 'workout';
  return r.state === 'done' ? t + ' ✓' : r.state === 'bench' ? t + ' · bench run' : t;
}

function summary(s, el) {
  var r = s.trainResult;
  var key = r ? JSON.stringify(r) : '';
  var shown = !!(r && r.state && r.state !== 'none');
  if (key === sumKey) return shown;
  sumKey = key;
  el.style.display = shown ? 'block' : 'none';
  el.innerHTML = '';
  if (!shown) return false;

  var h = '';
  if (r.state === 'bench') {
    h = '<div class="shint">Bench run. Your plan is unchanged.</div>';
  } else if (r.state === 'retry') {
    h = '<div class="shint">Left as your next run. It will be waiting.</div>';
  } else if (r.state === 'ask') {
    h = '<div class="sask">' + esc(r.did) + '</div>' +
        '<div class="srow"><button data-r="1">COUNT IT ANYWAY</button>' +
        '<button class="primary" data-r="0">I’LL TRY IT AGAIN</button></div>';
  } else {
    if (r.line) h += '<div class="sline">' + esc(r.line) + '</div>';
    if (r.complete) {
      h += '<div class="sbig" style="margin-top:14px">' + esc(r.complete.head) + '</div>' +
           '<div class="shint">' + esc(r.complete.stats) + '</div>' +
           '<div class="snext">' + esc(r.complete.race) + '</div>';
    } else {
      h += '<div class="sprog"><span>' + esc(r.plan) + '</span>' +
           '<div class="tprog"><i style="width:' + Math.round(r.done / Math.max(1, r.total) * 100) + '%"></i></div>' +
           '<span>' + r.done + ' of ' + r.total + ' · week ' + r.week + ' of ' + r.weeks + '</span></div>';
      if (r.next) {
        h += '<div class="snext"><span>NEXT UP</span>' + esc(r.next.title) + ' · ' + esc(r.next.meta) + '</div>';
        if (r.next.hint) h += '<div class="shint">' + esc(r.next.hint) + '</div>';
      }
      if (r.feel) {
        if (r.feelLine) h += '<div class="sfelt">' + esc(r.feelLine) + '</div>';
      } else if (global.Stride.trainingFeel) {
        h += '<div class="sfeel"><span>How did that feel?</span>' +
             '<button data-f="1">TOO EASY</button><button data-f="2">ABOUT RIGHT</button>' +
             '<button data-f="3">TOO HARD</button></div>';
      }
    }
  }
  el.innerHTML = h;
  Array.prototype.forEach.call(el.querySelectorAll('[data-r]'), function (b) {
    tap(b, function () { global.Stride.trainingResolve(r.id, b.dataset.r === '1'); });
  });
  Array.prototype.forEach.call(el.querySelectorAll('[data-f]'), function (b) {
    tap(b, function () { global.Stride.trainingFeel(r.id, parseInt(b.dataset.f, 10)); });
  });
  return true;
}

global.STRIDE_TRAIN = {
  summary: summary,
  summaryTitle: summaryTitle,
  available: has,
  tile: tile,
  open: open,
  close: close,
  isOpen: function () { return !!view; }
};

})(window);
