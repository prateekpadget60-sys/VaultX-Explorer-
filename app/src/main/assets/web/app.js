/* The page that FilePitara shows on a PC or TV. Plain, old JavaScript, because the browsers of TVs are often years behind. */
(function () {
  'use strict';

  var ICONS = { FOLDER: 'folder', PHOTO: 'image', VIDEO: 'movie', AUDIO: 'music_note', DOCUMENT: 'description', APP: 'apk_document', ARCHIVE: 'folder_zip', OTHER: 'draft' };
  var KINDS = [['PHOTO', 'Photos'], ['VIDEO', 'Videos'], ['AUDIO', 'Audio'], ['DOCUMENT', 'Documents']];
  var READABLE = /\.(pdf|txt|log|md|csv|json|xml|html?)$/i;
  /* Shown as they are: these can move, or have see-through parts. */
  var AS_IS = /\.(gif|webp|png|svg)$/i;
  var CODE_LENGTH = 6;
  var TICKS = 60;

  var home = null;     // The phone's name and its volumes.
  var place = null;    // What is listed: {kind} or {path}, with {q} for a search.
  var items = [];
  var next = null;     // Where the next page of the list starts.
  var round = 0;       // Answers to older questions are ignored.
  var picking = false;
  var picked = {};
  var viewing = null;
  var slideshow = null;

  function $(id) { return document.getElementById(id); }
  function show(node, yes) { node.hidden = !yes; }

  function icon(name) {
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    var use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
    use.setAttributeNS('http://www.w3.org/1999/xlink', 'href', '#i-' + name);
    svg.setAttribute('aria-hidden', 'true');
    svg.appendChild(use);
    return svg;
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined) node.textContent = text;
    return node;
  }

  function bytes(n) {
    var units = ['B', 'KB', 'MB', 'GB', 'TB'];
    var i = 0;
    while (n >= 1000 && i < 4) { n /= 1000; i++; }
    return (i === 0 || n >= 100 ? Math.round(n) : n.toFixed(1)) + ' ' + units[i];
  }

  function date(ms) {
    return new Date(ms).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
  }

  function link(what, item) { return what + '?id=' + encodeURIComponent(item.id); }

  function ask(method, url, body, done, failed) {
    var request = new XMLHttpRequest();
    request.open(method, url);
    if (body) request.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded');
    request.onload = function () {
      if (request.status === 401) return lock('The phone has ended this connection. Enter the code it shows now.');
      var answer = {};
      try { answer = JSON.parse(request.responseText); } catch (e) { /* Not every answer has a body. */ }
      if (request.status === 200) done(answer); else failed(request.status, answer);
    };
    request.onerror = function () { failed(0, {}); };
    request.send(body);
  }

  var GONE = 'The phone can’t be reached. Check that sharing is still on in FilePitara and that both devices are on the same Wi-Fi.';

  // The door

  var ticks = [];
  (function () {
    for (var i = 0; i < TICKS; i++) {
      var angle = i / TICKS * 2 * Math.PI - Math.PI / 2;
      var line = document.createElementNS('http://www.w3.org/2000/svg', 'line');
      var from = i % (TICKS / CODE_LENGTH) === 0 ? 98 : 104;
      line.setAttribute('x1', 120 + Math.cos(angle) * from);
      line.setAttribute('y1', 120 + Math.sin(angle) * from);
      line.setAttribute('x2', 120 + Math.cos(angle) * 114);
      line.setAttribute('y2', 120 + Math.sin(angle) * 114);
      $('ticks').appendChild(line);
      ticks.push(line);
    }
  })();

  function digits() { return $('code').value.replace(/\D/g, '').slice(0, CODE_LENGTH); }

  function lightTicks() {
    var lit = digits().length * TICKS / CODE_LENGTH;
    for (var i = 0; i < TICKS; i++) ticks[i].setAttribute('class', i < lit ? 'lit' : '');
  }

  function lock(message) {
    closeViewer();
    home = null;
    show($('app'), false);
    show($('door'), true);
    $('door').className = '';
    $('code').value = '';
    lightTicks();
    if (message) $('door-note').textContent = message;
    $('code').focus();
  }

  var knocking = false;
  function knock() {
    var code = digits();
    if (knocking) return;
    if (code.length < CODE_LENGTH) {
      $('door-note').textContent = 'The code has ' + CODE_LENGTH + ' digits.';
      return;
    }
    knocking = true;
    ask('POST', 'login', 'code=' + code, function () {
      knocking = false;
      $('door').className = 'open';
      enter();
    }, function (status, answer) {
      knocking = false;
      $('code').value = '';
      lightTicks();
      $('code').focus();
      $('door-note').textContent = answer.wait ? 'Too many wrong codes. Wait ' + answer.wait + ' seconds, then enter the new code on your phone.'
        : answer.left ? 'That’s not the code. ' + answer.left + (answer.left === 1 ? ' try left.' : ' tries left.')
        : GONE;
    });
  }

  $('code').addEventListener('input', function () {
    var code = digits();
    this.value = code.length > 3 ? code.slice(0, 3) + ' ' + code.slice(3) : code;
    lightTicks();
    if (code.length === CODE_LENGTH) knock();
  });
  $('door-form').addEventListener('submit', function (event) { event.preventDefault(); knock(); });

  // Places

  function enter() {
    ask('GET', 'api/home', null, function (answer) {
      home = answer;
      $('phone').textContent = home.phone;
      document.title = home.phone + ' in FilePitara';
      var list = $('places');
      list.textContent = '';
      KINDS.forEach(function (kind) { list.appendChild(placeButton(ICONS[kind[0]], kind[1], null, { kind: kind[0] })); });
      home.volumes.forEach(function (volume, i) {
        list.appendChild(placeButton(i === 0 ? 'smartphone' : 'sd_card', volume.label, bytes(volume.free) + ' free', { path: volume.id }));
      });
      show($('door'), false);
      show($('app'), true);
      place = null;
      if (!openHash()) go({ kind: 'PHOTO' });
      var first = list.querySelector('.on') || list.firstChild;
      if (first) first.focus();
    }, function () { lock(GONE); });
  }

  function placeButton(name, label, detail, target) {
    var button = el('button', 'place');
    var text = el('span', '', label);
    if (detail) text.appendChild(el('small', '', detail));
    button.appendChild(icon(name));
    button.appendChild(text);
    button.target = target;
    button.addEventListener('click', function () { go(target); });
    return button;
  }

  /* The address of the page says what is open, so the Back button of the browser or remote works. */
  function go(target) {
    var hash = '#' + (target.kind ? 'kind=' + target.kind : 'path=' + encodeURIComponent(target.path)) + (target.q ? '&q=' + encodeURIComponent(target.q) : '');
    if (location.hash === hash) load(target); else location.hash = hash;
  }

  function openHash() {
    var found = {};
    location.hash.slice(1).split('&').forEach(function (part) {
      var at = part.indexOf('=');
      if (at > 0) { try { found[part.slice(0, at)] = decodeURIComponent(part.slice(at + 1)); } catch (e) { /* Typed by hand. */ } }
    });
    if (!found.kind && !found.path) return false;
    load(found);
    return true;
  }

  window.addEventListener('hashchange', function () {
    if (!home) return;
    if (viewing !== null) closeViewer();
    openHash();
  });

  function labelOf(target) {
    if (target.kind) return (KINDS.filter(function (kind) { return kind[0] === target.kind; })[0] || ['', 'Files'])[1];
    var volume = home.volumes.filter(function (v) { return v.id === target.path; })[0];
    return volume ? volume.label : target.path.split('/').pop();
  }

  function drawTitle() {
    var title = $('title');
    title.textContent = '';
    if (place.path) {
      var parts = place.path.split('/').filter(Boolean);
      parts.slice(0, -1).forEach(function (part, i) {
        var target = { path: parts.slice(0, i + 1).join('/') };
        var button = el('button', '', labelOf(target));
        button.addEventListener('click', function () { go(target); });
        title.appendChild(button);
        title.appendChild(el('i', '', '/'));
      });
    }
    title.appendChild(document.createTextNode(labelOf(place)));
    $('query').placeholder = 'Search in ' + labelOf(place);
    $('query').value = place.q || '';
    var top = place.path && place.path.split('/')[0];
    Array.prototype.forEach.call($('places').children, function (button) {
      var on = place.kind ? button.target.kind === place.kind : button.target.path === top;
      button.className = on ? 'place on' : 'place';
      if (on) button.setAttribute('aria-current', 'page'); else button.removeAttribute('aria-current');
    });
  }

  // Files

  function load(target) {
    place = target;
    items = [];
    next = null;
    stopPicking();
    drawTitle();
    $('list').textContent = '';
    $('list').className = target.kind === 'PHOTO' || target.kind === 'VIDEO' ? 'tiles ' + target.kind : 'rows';
    show($('more'), false);
    window.scrollTo(0, 0);
    fetchPage(0);
  }

  function fetchPage(from) {
    var mine = ++round;
    var url = 'api/files?from=' + from + (place.kind ? '&kind=' + place.kind : '&path=' + encodeURIComponent(place.path)) + (place.q ? '&q=' + encodeURIComponent(place.q) : '');
    next = null;
    if (from === 0) $('note').textContent = place.q ? 'Searching…' : 'Loading…';
    ask('GET', url, null, function (answer) {
      if (mine !== round) return;
      var start = items.length;
      items = items.concat(answer.items);
      next = answer.next;
      var part = document.createDocumentFragment();
      answer.items.forEach(function (item, i) { part.appendChild(fileButton(item, start + i)); });
      $('list').appendChild(part);
      show($('more'), next !== null);
      $('note').textContent = items.length ? '' : place.q ? 'Nothing called “' + place.q + '” here.' : place.path ? 'This folder is empty.' : 'No files here.';
      show($('pick'), items.length > 0);
    }, function (status) {
      if (mine !== round) return;
      $('note').textContent = status ? 'This folder can’t be opened. It may have been moved, or Android keeps it closed to every file app.' : GONE;
      show($('pick'), items.length > 0);
      if (from > 0) { next = from; show($('more'), true); }
    });
  }

  function fileButton(item, index) {
    var button = el('button', 'file ' + item.kind);
    var tick = el('span', 'tick');
    tick.appendChild(icon('check'));
    var pic = el('span', 'pic');
    pic.appendChild(icon(ICONS[item.kind] || ICONS.OTHER));
    if (item.kind === 'PHOTO' || item.kind === 'VIDEO' || item.kind === 'AUDIO') {
      var img = el('img');
      img.alt = '';
      img.setAttribute('loading', 'lazy');
      img.onerror = function () { pic.removeChild(img); };
      img.src = link('thumb', item);
      pic.appendChild(img);
    }
    button.appendChild(tick);
    button.appendChild(pic);
    button.appendChild(el('span', 'name', item.name));
    button.appendChild(el('span', 'size', item.kind === 'FOLDER' ? '' : bytes(item.size)));
    button.appendChild(el('span', 'date', date(item.date)));
    button.title = item.name;
    button.addEventListener('click', function () { if (picking) toggle(item, button); else open(item, index); });
    return button;
  }

  function open(item, index) {
    if (item.kind === 'FOLDER') go({ path: item.id });
    else if (item.kind === 'PHOTO' || item.kind === 'VIDEO' || item.kind === 'AUDIO') openViewer(index);
    else if (READABLE.test(item.name)) window.open(link('file', item), '_blank', 'noopener');
    else location.href = link('file', item) + '&save=1';
  }

  $('more').addEventListener('click', function () { if (next !== null) fetchPage(next); });
  window.addEventListener('scroll', function () {
    if (next !== null && window.innerHeight + window.pageYOffset > document.documentElement.scrollHeight - 800) fetchPage(next);
  });

  $('search').addEventListener('submit', function (event) {
    event.preventDefault();
    var target = place.kind ? { kind: place.kind } : { path: place.path };
    var text = $('query').value.trim();
    if (text) target.q = text;
    go(target);
  });
  $('query').addEventListener('search', function () { if (!this.value && place && place.q) go(place.kind ? { kind: place.kind } : { path: place.path }); });

  $('leave').addEventListener('click', function () {
    var bye = function () { location.hash = ''; lock('Disconnected. Enter the code to connect again.'); };
    ask('POST', 'logout', null, bye, bye);
  });

  // Choosing several files

  function toggle(item, button) {
    if (picked[item.id]) delete picked[item.id]; else picked[item.id] = item;
    button.classList.toggle('chosen');
    button.setAttribute('aria-pressed', !!picked[item.id]);
    drawPicked();
  }

  function drawPicked() {
    var chosen = Object.keys(picked).map(function (id) { return picked[id]; });
    var size = chosen.reduce(function (sum, item) { return sum + item.size; }, 0);
    var folders = chosen.some(function (item) { return item.kind === 'FOLDER'; });
    $('count').textContent = chosen.length === 0 ? 'Choose files to download'
      : chosen.length + ' selected' + (folders ? '' : ', ' + bytes(size));
    show($('save'), chosen.length > 0);
  }

  function stopPicking() {
    picking = false;
    picked = {};
    document.body.classList.remove('picking');
    show($('chosen'), false);
    show($('pick'), items.length > 0);
    Array.prototype.forEach.call(document.querySelectorAll('.chosen'), function (button) {
      button.classList.remove('chosen');
      button.removeAttribute('aria-pressed');
    });
  }

  $('pick').addEventListener('click', function () {
    picking = true;
    document.body.classList.add('picking');
    show($('chosen'), true);
    show($('pick'), false);
    drawPicked();
    var first = $('list').firstChild;
    if (first) first.focus();
  });
  $('unpick').addEventListener('click', stopPicking);

  $('save').addEventListener('click', function () {
    var ids = Object.keys(picked);
    if (ids.length === 1 && picked[ids[0]].kind !== 'FOLDER') {
      location.href = link('file', picked[ids[0]]) + '&save=1';
    } else {
      var form = $('zip');
      form.textContent = '';
      ids.forEach(function (id) {
        var field = el('input');
        field.type = 'hidden';
        field.name = 'id';
        field.value = id;
        form.appendChild(field);
      });
      form.submit();
    }
    stopPicking();
  });

  // The viewer

  var idleTimer = null;
  function wake() {
    $('viewer').classList.remove('idle');
    clearTimeout(idleTimer);
    idleTimer = setTimeout(function () { if (viewing !== null) $('viewer').classList.add('idle'); }, 3000);
  }

  function openViewer(index) {
    viewing = index;
    show($('viewer'), true);
    document.body.style.overflow = 'hidden';
    drawViewer();
    $('shut').focus();
  }

  function neighbour(step) {
    for (var i = viewing + step; i >= 0 && i < items.length; i += step) if (items[i].kind === items[viewing].kind) return i;
    return null;
  }

  function drawViewer() {
    var item = items[viewing];
    var stage = $('stage');
    clearStage();
    $('viewer-name').textContent = item.name;
    $('viewer-save').href = link('file', item) + '&save=1';
    show($('before'), neighbour(-1) !== null);
    show($('after'), neighbour(1) !== null);
    show($('show'), item.kind === 'PHOTO');
    if (next !== null && viewing > items.length - 10) fetchPage(next);
    var media;
    if (item.kind === 'PHOTO') {
      media = el('img');
      media.alt = item.name;
      var original = link('file', item);
      media.onerror = function () { if (AS_IS.test(item.name) || media.tried) cannotShow(item); else { media.tried = true; media.src = original; } };
      media.onload = function () { if (slideshow) { clearTimeout(slideshow); slideshow = setTimeout(slide, 5000); } };
      media.src = AS_IS.test(item.name) ? original : link('view', item);
    } else {
      media = el(item.kind === 'VIDEO' ? 'video' : 'audio');
      media.controls = true;
      media.autoplay = true;
      media.setAttribute('playsinline', '');
      media.onerror = function () { cannotShow(item); };
      if (item.kind === 'AUDIO') media.onended = function () { step(1); };
      media.src = link('file', item);
    }
    stage.appendChild(media);
    wake();
  }

  function clearStage() {
    var old = $('stage').firstChild;
    if (old) {
      old.onerror = null;
      // Otherwise some browsers go on loading a film that nobody sees.
      if (old.pause) { old.pause(); old.removeAttribute('src'); old.load(); }
    }
    $('stage').textContent = '';
  }

  function cannotShow(item) {
    if (viewing === null || items[viewing] !== item) return;
    clearStage();
    var text = el('p', '', 'This browser can’t ' + (item.kind === 'PHOTO' ? 'show' : 'play') + ' this kind of file. Download it to open it in another app.');
    var save = el('a', 'main', 'Download');
    save.href = link('file', item) + '&save=1';
    text.appendChild(el('br'));
    text.appendChild(save);
    $('stage').appendChild(text);
    if (slideshow) { clearTimeout(slideshow); slideshow = setTimeout(slide, 2000); }
  }

  function step(by) {
    var to = neighbour(by);
    if (to === null) return false;
    viewing = to;
    drawViewer();
    return true;
  }

  function slide() { if (!step(1)) stopSlideshow(); }

  function stopSlideshow() {
    clearTimeout(slideshow);
    slideshow = null;
    drawSlideshow();
  }

  function drawSlideshow() {
    var button = $('show');
    button.textContent = '';
    button.appendChild(icon(slideshow ? 'pause' : 'play_arrow'));
    button.setAttribute('aria-label', slideshow ? 'Pause slideshow' : 'Start slideshow');
  }

  function closeViewer() {
    if (viewing === null) return;
    var button = $('list').children[viewing];
    viewing = null;
    stopSlideshow();
    clearStage();
    show($('viewer'), false);
    document.body.style.overflow = '';
    if (button) button.focus();
  }

  $('shut').addEventListener('click', closeViewer);
  $('before').addEventListener('click', function () { step(-1); });
  $('after').addEventListener('click', function () { step(1); });
  $('show').addEventListener('click', function () {
    if (slideshow) return stopSlideshow();
    slideshow = setTimeout(slide, 5000);
    drawSlideshow();
  });
  $('viewer').addEventListener('mousemove', wake);
  $('viewer').addEventListener('click', wake);

  // Keys, for remotes and keyboards

  /* The nearest thing in the direction of the arrow. */
  function nearest(key) {
    var here = document.activeElement.getBoundingClientRect();
    var best = null;
    var bestScore = Infinity;
    Array.prototype.forEach.call(document.querySelectorAll('button, input:not([type=hidden]), a[href]'), function (node) {
      if (node === document.activeElement) return;
      var box = node.getBoundingClientRect();
      if (!box.width || !box.height) return;
      var dx = (box.left + box.width / 2) - (here.left + here.width / 2);
      var dy = (box.top + box.height / 2) - (here.top + here.height / 2);
      var sideways = key === 'ArrowLeft' || key === 'ArrowRight';
      var ahead = key === 'ArrowRight' ? box.left - here.right : key === 'ArrowLeft' ? here.left - box.right : key === 'ArrowDown' ? box.top - here.bottom : here.top - box.bottom;
      if (ahead < -4) return;
      // Things in the same row or column come first.
      var beside = sideways ? Math.max(0, Math.max(box.top - here.bottom, here.top - box.bottom)) : Math.max(0, Math.max(box.left - here.right, here.left - box.right));
      var score = Math.max(ahead, 0) + beside * 4 + Math.abs(sideways ? dy : dx) * 0.2;
      if (score < bestScore) { bestScore = score; best = node; }
    });
    return best;
  }

  var OLD_KEYS = { 37: 'ArrowLeft', 38: 'ArrowUp', 39: 'ArrowRight', 40: 'ArrowDown', 27: 'Escape', 461: 'Escape', 10009: 'Escape' };
  document.addEventListener('keydown', function (event) {
    var key = OLD_KEYS[event.keyCode] || event.key;
    var focus = document.activeElement;
    if (viewing !== null) {
      wake();
      if (key === 'Escape') { event.preventDefault(); return closeViewer(); }
      if (focus && /^(VIDEO|AUDIO)$/.test(focus.tagName) && !/^Arrow(Up|Down)$/.test(key)) return;
      if (key === 'ArrowUp' || key === 'ArrowDown') {
        event.preventDefault();
        var controls = Array.prototype.filter.call($('viewer').querySelectorAll('button, a[href], video, audio'), function (node) { return node.offsetWidth > 0; });
        var at = controls.indexOf(focus) + (key === 'ArrowDown' ? 1 : controls.length - 1);
        return controls[at % controls.length].focus();
      }
      if (key === 'ArrowLeft' || key === 'ArrowRight') {
        event.preventDefault();
        var media = $('stage').firstChild;
        // On a film the arrows wind back and forth, as they do everywhere else.
        if (media && media.tagName === 'VIDEO') media.currentTime += key === 'ArrowLeft' ? -10 : 10;
        else step(key === 'ArrowLeft' ? -1 : 1);
      }
      return;
    }
    if (key === 'Escape' && picking) return stopPicking();
    if (!/^Arrow/.test(key)) return;
    if (focus && focus.tagName === 'INPUT' && (key === 'ArrowLeft' || key === 'ArrowRight') && focus.value) return;
    var to = nearest(key);
    if (to) {
      event.preventDefault();
      to.focus();
      if (to.scrollIntoView) { try { to.scrollIntoView({ block: 'nearest' }); } catch (e) { to.scrollIntoView(false); } }
    }
  });

  if (/TV|Tizen|Web0S|webOS|BRAVIA|AFT/.test(navigator.userAgent)) document.documentElement.classList.add('tv');
  enterIfKnown();

  function enterIfKnown() {
    var request = new XMLHttpRequest();
    request.open('GET', 'api/home');
    request.onload = function () { if (request.status === 200) enter(); else lock(); };
    request.onerror = function () { lock(GONE); };
    request.send();
  }
})();
