'use strict';
const $ = id => document.getElementById(id);
const el = (tag, props = {}, ...inside) => { const e = Object.assign(document.createElement(tag), props); e.append(...inside); return e; };
const icon = name => { const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); s.setAttribute('viewBox', '0 0 24 24'); s.innerHTML = `<path d="${ICONS[name]}"/>`; return s; };
const api = async (name, body = {}) => {
  const r = await fetch('api/' + name, { method: 'POST', body: JSON.stringify(body) });
  const v = await r.json();
  if (!r.ok) throw new Error(v.error);
  return v;
};

let common, texts, prefs, home, countries, mutes, country, fx, small, beat, names;
/** Testo tradotto, coi segnaposto di Android: %1$s, %2$d. */
const T = (key, ...v) => (texts[key] ?? key).replace(/%(\d)\$[sd]/g, (_, i) => v[i - 1]);
const countryName = c => c ? names.of(c) : T('world');
/** «🇮🇹 Italia»: le bandiere le disegna il carattere bandiere.woff2, perché Windows non le ha. */
const flagName = c => (/^[A-Z]{2}$/.test(c || '') ? String.fromCodePoint(...[...c].map(l => l.charCodeAt() + 127397)) + ' ' : '') + countryName(c);
const day = t => new Date(t * 1000).toLocaleDateString(document.documentElement.lang, { day: 'numeric', month: 'numeric' });
const clock = s => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`;

// ---- suono ----

const audio = $('audio');
/** state: off, connecting, playing, paused, failed. from: secondo del flusso da cui e' partito l'elemento audio. */
const now = { group: null, state: 'off', station: null, song: '', stream: 0, from: 0, info: null, live: null, queue: [] };
const on = () => now.state === 'playing' || now.state === 'connecting';
const position = () => now.from + (audio.currentTime || 0);
/** Quanto si e' indietro: il tempo passato meno il suono sentito, da quando si era in diretta. */
function lag() {
  if (!now.live || !now.info?.shift) return 0;
  const l = Math.min((performance.now() / 1000 - now.live.time) - (position() - now.live.at), now.info.head - position());
  return l < 3 ? 0 : l;
}

function sound() {
  // Il browser vuole un gesto prima di far suonare: qui si arriva sempre da un clic o da un tasto.
  if (!beat) { try { beat = new RealBeat(audio); beat.gain.gain.value = loud * fade; audio.volume = 1; fx.beat = small.beat = beat; beat.equalize(prefs.eq); } catch (e) { console.warn(e); } }
  beat?.context.resume();
}

let turn = 0;
async function play(station, queue, from = null) {
  now.group = from;
  if (queue) now.queue = queue.slice(0, 5000);
  sound();
  const n = ++turn;
  feeding?.abort(); audio.removeAttribute('src'); audio.load();
  Object.assign(now, { state: 'connecting', station, song: '', info: null, live: null, stream: 0 });
  paint();
  try {
    const { id } = await api('play', { id: station.id });
    if (n !== turn) return;
    now.stream = id;
    // Come nel server: l'ultima in cima. La scheda aperta non si muove sotto il mouse.
    const first = !prefs.recent.length;
    prefs.recent = [station, ...prefs.recent.filter(r => r.id !== station.id)].slice(0, 30);
    if (first) fillTabs();
    open(0);
    poll();
  } catch { if (n === turn) { now.state = 'failed'; paint(); } }
}

function open(from) {
  now.from = from;
  feeding?.abort();
  feeding = new AbortController();
  audio.removeAttribute('src'); audio.load();
  feed(`stream?id=${now.stream}&t=${from}&n=${Date.now()}`, feeding.signal).catch(e => { if (e.name !== 'AbortError') again(); });
}

/**
 * Una diretta MP3 data all'elemento audio col solo indirizzo, in WebView2 parte dopo quasi 1 MB (un minuto di radio): vista
 * con la versione 159. Data a pezzi con MediaSource parte subito. Gli altri formati vanno bene con l'indirizzo.
 */
let feeding = null;
async function feed(url, signal) {
  const r = await fetch(url, { signal });
  if (!r.ok) throw new Error(r.status);
  const kind = r.headers.get('content-type');
  if (kind !== 'audio/mpeg' || !window.MediaSource?.isTypeSupported(kind)) {
    feeding.abort();
    audio.src = url;
    audio.play().catch(() => {}); // se cambia stazione intanto
    return;
  }
  const media = new MediaSource(), reader = r.body.getReader();
  const source = URL.createObjectURL(media);
  audio.src = source;
  audio.play().catch(() => {});
  await new Promise(ok => media.addEventListener('sourceopen', ok, { once: true }));
  URL.revokeObjectURL(source);
  signal.throwIfAborted();
  const buffer = media.addSourceBuffer(kind);
  const done = () => new Promise((ok, no) => {
    buffer.addEventListener('updateend', ok, { once: true });
    signal.addEventListener('abort', () => no(signal.reason), { once: true });
  });
  while (true) {
    const { value, done: end } = await reader.read();
    signal.throwIfAborted();
    if (end) break;
    buffer.appendBuffer(value);
    await done();
    // Il resto lo tiene gia' il server: qui basta poco prima e poco dopo il punto che suona.
    if (audio.currentTime > 60) { buffer.remove(0, audio.currentTime - 30); await done(); }
    while (buffer.buffered.length && buffer.buffered.end(buffer.buffered.length - 1) - audio.currentTime > 60) {
      await new Promise(ok => setTimeout(ok, 1000));
      signal.throwIfAborted();
    }
  }
  if (media.readyState === 'open') media.endOfStream();
}

function pause() {
  if (!on()) return;
  if (now.state === 'connecting' || !now.info?.shift) { turn++; api('stop'); feeding?.abort(); audio.removeAttribute('src'); audio.load(); now.stream = 0; }
  else { audio.pause(); api('pause', { on: true }); }
  now.state = 'paused';
  paint();
}

async function resume() {
  if (on()) return;
  if (now.state === 'paused' && now.stream) {
    sound();
    const full = (await api('now', { t: position() })).stream?.full;
    if (!full) {
      now.state = 'playing';
      await api('pause', { on: false });
      audio.play().catch(() => {});
      return paint();
    }
  }
  const s = now.station || prefs.last || prefs.favorites[0];
  if (s) play(s, now.queue.length ? null : prefs.favorites);
}
const toggle = () => on() ? pause() : resume();

/** Avanti e indietro: fra le preferite se e' una preferita, se no nell'elenco da cui viene. Le mute si saltano. */
function step(by) {
  const s = now.station || prefs.last, inside = now.group && grouped(now.group), from = inside?.some(f => f.id === s?.id) ? now.group : null, fav = from ? inside : prefs.favorites;
  let list = fav.length > 1 && (!now.queue.length || fav.some(f => f.id === s?.id)) ? fav : now.queue.length ? now.queue : fav;
  list = list.filter(x => x.id === s?.id || !mutes[x.id]);
  if (!list.length) return;
  const i = list.findIndex(x => x.id === s?.id);
  const to = i < 0 ? (by > 0 ? list[0] : list.at(-1)) : list[mod(i + by, list.length)];
  if (to.id !== s?.id || !on()) play(to, list, from);
}

async function rewind() {
  if (!now.info?.shift || !now.stream || now.state === 'connecting') return;
  sound();
  if (now.state === 'paused') { await api('pause', { on: false }); now.state = 'playing'; }
  open(Math.max(position() - 30, now.info.first));
  paint();
}
async function goLive() {
  const behind = lag();
  if (!behind) return;
  if (now.info.full || now.state === 'paused' && behind > now.info.head - position() - 1) return play(now.station);
  sound();
  if (now.state === 'paused') { await api('pause', { on: false }); now.state = 'playing'; }
  open(position() + behind);
  now.live = null;
  paint();
}

audio.addEventListener('playing', () => {
  if (now.state === 'paused') return;
  now.state = 'playing';
  now.live ??= { time: performance.now() / 1000, at: position() };
  paint();
});
audio.addEventListener('waiting', () => { if (now.state === 'playing') { now.state = 'connecting'; paint(); } });
for (const e of ['error', 'ended']) audio.addEventListener(e, () => { if (audio.getAttribute('src')) again(); });
function again() {
  if (!on() || now.info?.state === 'failed') return;
  // Il filo che scarica riprova da solo: qui si riattacca la pagina a quello che c'e'.
  now.state = 'connecting'; now.live = null; paint();
  const id = now.stream, at = position();
  setTimeout(() => { if (now.stream === id && on()) open(at); }, 1000);
}

let checkSeen = null, polling = false;
async function poll() {
  if (polling) return;
  polling = true;
  try {
    const { stream, check } = await api('now', { t: position() });
    if (stream && stream.id === now.stream) {
      now.info = stream;
      if (on()) now.song = stream.song;
      if (stream.state === 'failed' && on()) { now.state = 'failed'; now.song = ''; ({ mutes } = await api('state')); drawList(); }
      if (now.state === 'playing' && mutes[now.station.id]) { delete mutes[now.station.id]; drawList(); }
    }
    if (check.running || checkSeen?.running) {
      if (!check.running) { ({ mutes } = await api('state')); fillTabs(); drawList(); if (check.ended) toast(T('check_done', check.ended.total, check.ended.mute)); }
      checkSeen = check;
    }
    paint();
  } finally { polling = false; }
}
setInterval(() => { if (on() || now.state === 'paused' || checkSeen?.running) poll().catch(() => {}); }, 1000);

// ---- lettore ----

function status() {
  const s = now.state;
  if (s === 'off') return '';
  if (s === 'connecting') return T('connecting');
  if (s === 'failed') return T(navigator.onLine ? 'not_answering' : 'no_network');
  if (s === 'paused') return T(now.stream && now.info?.shift && !now.info.full ? 'held' : 'paused');
  const behind = lag();
  return [behind ? '−' + clock(behind) : '', now.song || (behind ? '' : T('on_air'))].filter(Boolean).join(' · ');
}

const logos = new Map();
/** Il logo gia' aperto, per il disegno; null finche' non arriva o se non c'e'. */
function logoOf(s) {
  if (!s) return null;
  if (!logos.has(s.id)) {
    logos.set(s.id, null);
    const i = new Image();
    i.onload = () => { if (i.naturalWidth) { logos.set(s.id, i); paint(); } };
    i.src = 'logo/' + s.id;
  }
  return logos.get(s.id);
}
function art(box, s) {
  box.replaceChildren(s ? initials(s.name) : '');
  box.style.background = s ? colorOf(s.name) : '#2A313C';
  if (s && (s.logo || s.site)) { const i = el('img', { loading: 'lazy', alt: '', src: 'logo/' + s.id }); i.onerror = () => i.remove(); i.onload = () => i.classList.add('on'); box.append(i); }
}

/** I canali della stessa emittente di quella scelta, lei compresa; vuoto se e' sola. */
let family = [], familyOf = null;
async function findFamily(s) {
  familyOf = s?.id ?? null; family = [];
  if (s) try { const l = await api('family', { id: s.id }); if (familyOf === s.id) { family = l; paintFamily(); } } catch { /* senza elenco non c'e' il pulsante */ }
}
function paintFamily() {
  const label = T('channels', family.length);
  $('channels').hidden = $('channels2').hidden = !family.length;
  $('channels').replaceChildren(icon('list'), label);
  $('channels2').title = label; $('channels2').setAttribute('aria-label', label);
}
/** Resta aperta: si passa da un canale all'altro ascoltando. */
function openFamily() {
  const l = family;
  openDialog(T('channels', l.length), el('ol', { className: 'rows' }, ...l.map(s => item(s, l))), end(button(T('close'), closing())));
  markNow();
  dialog.querySelector('li.now')?.scrollIntoView({ block: 'center' });
}
$('channels').onclick = $('channels2').onclick = openFamily;

let artOf = null, played = null;
function paint() {
  const s = now.station || prefs.last, text = s ? status() : T('pick'), fav = s && prefs.favorites.some(f => f.id === s.id);
  $('name').textContent = s?.name ?? 'OpenRadioTuner';
  $('title').textContent = $('name').textContent;
  for (const id of ['song', 'text']) { $(id).textContent = text; $(id).classList.toggle('bad', now.state === 'failed'); }
  if (artOf !== (s?.id ?? '')) { artOf = s?.id ?? ''; art($('art'), s); }
  $('art').hidden = !s;
  if (familyOf !== (s?.id ?? null)) { findFamily(s); paintFamily(); }
  for (const f of [fx, small]) f.set(s?.name ?? '', now.state === 'playing', text, logoOf(s));
  set($('play'), on() ? 'pause' : 'play', T(on() ? 'pause' : 'play'));
  set($('star'), fav ? 'star' : 'empty', T('star')); $('star').classList.toggle('on', !!fav); $('star').hidden = $('more').hidden = !s;
  $('back').disabled = !(now.stream && now.info?.shift && (now.state === 'playing' || now.state === 'paused'));
  $('live').disabled = !lag(); $('live').classList.toggle('on', !!lag());
  if (checkSeen) $('country').textContent = countryLabel();
  for (const line of document.querySelectorAll('li.now small')) line.textContent = status();
  const key = now.state !== 'off' && now.station?.id + on();
  if (played !== key) { played = key; markNow(); }
  if ('mediaSession' in navigator && s && now.state !== 'off') {
    const title = now.song || s.name, artist = now.song ? s.name : 'OpenRadioTuner', key = title + '|' + artist;
    if (paint.key !== key) { paint.key = key; navigator.mediaSession.metadata = new MediaMetadata({ title, artist, artwork: logoOf(s) ? [{ src: new URL('logo/' + s.id, location.href).href }] : [] }); }
    navigator.mediaSession.playbackState = on() ? 'playing' : 'paused';
  }
}
function set(b, i, label) { if (b.dataset.shown !== i) { b.dataset.shown = i; b.replaceChildren(icon(i)); } b.title = label; b.setAttribute('aria-label', label); }

// ---- elenco ----

const style = () => common.styles.find(x => x.id === prefs.style) ?? common.styles[0];
let lists = null, group = null, tab = 'popular', shown = [], asked = 0;
const plainKey = s => s.normalize('NFD').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');

async function load(update = false) {
  const n = ++asked, c = country;
  fillNations();
  $('country').textContent = countryLabel();
  if (tab !== 'favorites') show([], T('loading')); else pick();
  try {
    const l = await api('list', { country: c, update });
    if (n !== asked) return;
    lists = l;
    fillTabs();
    if (!family.length) findFamily(now.station || prefs.last); // col primo elenco si puo' dire
    $('search').placeholder = T('search_hint', l.stations.length);
    pick();
  } catch {
    if (n !== asked) return;
    lists = null; fillTabs();
    if (tab !== 'favorites') show([], T('no_list'), () => load());
  }
}

function pick() {
  const l = lists, text = $('search').value.trim();
  if (text) return search(text);
  if (tab === 'favorites') { const f = grouped(group); return show(f, f.length ? null : T(group ? 'group_empty' : 'no_favorites')); }
  if (tab === 'recent' && prefs.recent.length) return show(prefs.recent);
  if (!l) return;
  const all = l.stations;
  if (tab === 'recent' || tab === 'mute' && !all.some(s => mutes[s.id]) || tab.startsWith('g_') && !l.genres[tab.slice(2)]) { tab = 'popular'; fillTabs(); }
  show(tab === 'popular' ? all.slice(0, 50) : tab === 'mute' ? all.filter(s => mutes[s.id])
    : tab === 'all' ? all.map(s => [plainKey(s.name), s]).sort((a, b) => a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0).map(x => x[1])
    : l.genres[tab.slice(2)].map(i => all[i]));
}

async function search(text) {
  const n = ++asked;
  try {
    const found = await api('search', { text });
    if (n === asked) show(found, found.length ? null : T('none'));
  } catch { if (n === asked) show([], T('no_list'), pick); }
}

function show(list, message = null, click = null) {
  const top = list[0]?.id !== shown[0]?.id;
  shown = list;
  $('note').hidden = !message; $('note').textContent = message ?? '';
  $('note').onclick = click; $('note').classList.toggle('click', !!click);
  drawList();
  if (top) $('list').scrollTop = 0;
}

/** Una stazione: riga, o scheda se sta in «cards». [queue]: dove vanno avanti e indietro; [from]: il gruppo di preferite. */
function item(s, queue, from = null) {
  const muted = mutes[s.id], isFav = prefs.favorites.some(f => f.id === s.id), a = el('div', { className: 'art' });
  const star = el('button', { className: 'icon star' }), go = el('button', { className: 'go', tabIndex: -1 });
  art(a, s);
  set(star, isFav ? 'star' : 'empty', T('star')); star.classList.toggle('on', isFav);
  star.onclick = e => { e.stopPropagation(); favorite(s); };
  go.onclick = e => { e.stopPropagation(); if (now.station?.id === s.id && now.state !== 'off') toggle(); else play(s, queue, from); };
  const place = s.country && s.country !== country ? flagName(s.country) : '';
  const sub = muted ? T('mute_since', day(muted)) : [place, s.place, [s.codec === 'UNKNOWN' ? '' : s.codec, s.bitrate ? s.bitrate + 'k' : ''].filter(Boolean).join(' ')].filter(Boolean).join(' · ');
  const li = el('li', { tabIndex: 0, className: muted ? 'mute' : '', title: s.name }, a, el('div', { className: 'words' }, el('b', { textContent: s.name }), el('small', { textContent: sub })), star, go);
  li.dataset.id = s.id; li.dataset.sub = sub;
  li.onclick = () => play(s, queue, from);
  li.onkeydown = e => { if (e.key === 'Enter' && e.target === li) play(s, queue, from); };
  li.oncontextmenu = () => more(s);
  return li;
}

function drawList() {
  if (moving) return; // una preferita e' in mano: si ridisegna quando la si lascia
  const text = $('search').value.trim(), mine = tab === 'favorites' && !text;
  $('list').classList.toggle('cards', !text && (tab === 'popular' || tab.startsWith('g_')));
  $('list').replaceChildren(...shown.map((s, i) => { const li = item(s, shown, mine ? group : null); if (mine) movable(li, i); return li; }));
  markNow();
}

/** Le preferite, sempre a sinistra quando c'e' posto. */
function drawLibrary() {
  if (moving) return;
  if (!prefs.groups.some(g => g.name === group)) group = null;
  const f = grouped(group);
  fillGroups();
  $('empty').hidden = !!f.length; $('empty').textContent = T(group ? 'group_empty' : 'no_favorites');
  $('favorites').replaceChildren(...f.map((s, i) => { const li = item(s, f, group); movable(li, i); return li; }));
  markNow();
}

function markNow() {
  for (const li of document.querySelectorAll('.rows > li')) {
    const is = now.state !== 'off' && li.dataset.id === now.station?.id;
    if (li.classList.contains('now') !== is) { li.classList.toggle('now', is); li.querySelector('small').textContent = is ? status() : li.dataset.sub; }
    set(li.querySelector('.go'), is && on() ? 'pause' : 'play', T(is && on() ? 'pause' : 'play'));
  }
}

/** Le preferite si riordinano trascinandole: col mouse da tutta la riga, col dito dalla maniglia; da tastiera con Alt e le frecce. */
let moving = false;
function movable(li, i) {
  const grip = el('span', { className: 'grip', title: T('move') }, icon('drag'));
  li.append(grip);
  li.onpointerdown = e => {
    const sure = grip.contains(e.target);
    if (!moving && !e.button && (sure || e.pointerType === 'mouse' && !e.target.closest('button'))) drag(li, e, sure);
  };
  grip.onclick = e => e.stopPropagation();
  li.addEventListener('keydown', async e => {
    const to = i + (e.key === 'ArrowUp' ? -1 : e.key === 'ArrowDown' ? 1 : 0), list = li.parentElement;
    if (!e.altKey || to === i || to < 0 || to >= list.children.length) return;
    e.preventDefault();
    const ids = [...list.children].map(x => x.dataset.id);
    ids.splice(to, 0, ...ids.splice(i, 1));
    await order(ids);
    list.children[to]?.focus();
  });
}

/** Salva l'ordine [ids] e ridisegna; se non riesce torna quello di prima. */
async function order(ids) {
  try { if (ids) prefs.favorites = await api('order', { ids }); } catch (e) { console.warn(e); }
  drawLibrary();
  if (tab === 'favorites' && !$('search').value.trim()) pick();
}

/** La riga [li] segue il puntatore e cambia posto fra le altre. [sure]: dalla maniglia, subito; se no dopo qualche punto, perche' puo' essere un clic. */
function drag(li, down, sure) {
  const list = li.parentElement, grab = down.clientY - li.getBoundingClientRect().top;
  let y = down.clientY, frame = 0;
  const start = () => { moving = true; li.classList.add('moving'); step(); frame = requestAnimationFrame(roll); };
  const step = () => {
    li.style.transform = '';
    const h = li.offsetHeight, top = y - grab;
    for (let o; (o = li.previousElementSibling) && top < o.getBoundingClientRect().top + h / 2;) o.before(li);
    for (let o; (o = li.nextElementSibling) && top > o.getBoundingClientRect().top - h / 2;) o.after(li);
    const box = list.getBoundingClientRect();
    li.style.transform = `translateY(${Math.min(Math.max(top, box.top), box.bottom - h) - li.getBoundingClientRect().top}px)`;
  };
  // Vicino ai bordi l'elenco scorre da solo.
  const roll = () => {
    const box = list.getBoundingClientRect(), by = Math.min(0, y - box.top - 40) || Math.max(0, y - box.bottom + 40);
    if (by) { list.scrollTop += Math.max(-14, Math.min(14, by / 4)); step(); }
    frame = requestAnimationFrame(roll);
  };
  const move = e => { if (e.pointerId !== down.pointerId) return; y = e.clientY; if (moving) step(); else if (Math.abs(y - down.clientY) > 6) start(); };
  const end = e => {
    if (e.type === 'keydown' ? e.key !== 'Escape' : e.pointerId !== down.pointerId) return;
    for (const t of ['pointerup', 'pointercancel', 'keydown']) removeEventListener(t, end);
    removeEventListener('pointermove', move);
    cancelAnimationFrame(frame);
    if (!moving) return;
    moving = false;
    // Lasciandola non deve anche suonare.
    const still = c => { c.stopPropagation(); c.preventDefault(); };
    addEventListener('click', still, true);
    setTimeout(() => removeEventListener('click', still, true), 50);
    order(e.type === 'pointerup' ? [...list.children].map(x => x.dataset.id) : null);
  };
  addEventListener('pointermove', move);
  for (const t of ['pointerup', 'pointercancel', 'keydown']) addEventListener(t, end);
  if (sure) { down.preventDefault(); start(); }
}

async function favorite(s, sure = false) {
  // Aggiunta a mano: fuori dalle preferite l'indirizzo non sta da nessuna parte.
  if (!sure && s.id.startsWith('mia-') && prefs.favorites.some(f => f.id === s.id))
    return openDialog(T('remove'), el('p', { textContent: T('remove_text', s.name) }), end(button(T('cancel'), closing()), button(T('remove'), closing(() => favorite(s, true)), 'strong')));
  prefs.favorites = await api('favorite', { id: s.id });
  drawLibrary();
  if (tab === 'favorites' && !$('search').value.trim()) pick();
  for (const li of document.querySelectorAll('#list > li, dialog .rows > li')) if (li.dataset.id === s.id) { const b = li.querySelector('.star'), is = prefs.favorites.some(f => f.id === s.id); set(b, is ? 'star' : 'empty', T('star')); b.classList.toggle('on', is); }
  paint();
}

/** Con la libreria a sinistra le preferite non servono anche fra le schede. */
const roomy = matchMedia('(min-width: 861px)');
roomy.onchange = () => { if (roomy.matches && tab === 'favorites') { tab = 'popular'; if (lists) pick(); else load(); } fillTabs(); };

function chip(label, isOn, click) { const b = el('button', { textContent: label, onclick: click }); b.classList.toggle('on', isOn); return b; }
function fillTabs() {
  const genres = lists ? common.genres.filter(g => lists.genres[g.id]).map(g => ['g_' + g.id, T(g.label)]) : [];
  const all = [...(roomy.matches ? [] : [['favorites', T('favorites')]]), ['popular', T('popular')], ...(prefs.recent.length ? [['recent', T('recent')]] : []), ...genres, ['all', T('all')]];
  if (lists?.stations.some(s => mutes[s.id])) all.push(['mute', T('mute')]);
  $('tabs').replaceChildren(...all.map(([id, label]) => chip(label, id === tab && !$('search').value.trim(), () => {
    tab = id; $('search').value = ''; asked++;
    api('save', { tab });
    fillTabs();
    if (lists) pick(); else load();
  })), chip(T('random'), false, () => random(shown)),
    ...(!roomy.matches && tab === 'favorites' ? groupChips() : []));
}
function fillNations() {
  $('nations').replaceChildren(...(countries.length > 1 ? countries.map(c => chip(flagName(c), c === country, () => { country = c; lists = null; api('save', { country }); load(); })) : []));
}
const countryLabel = () => (checkSeen?.running ? `${Math.floor(checkSeen.done * 100 / checkSeen.total)}%` : countries.length > 1 ? T('country') : flagName(country));

// ---- impostazioni ----

const dialog = $('dialog');
function openDialog(title, ...inside) { dialog.replaceChildren(el('h2', { textContent: title }), ...inside); if (!dialog.open) dialog.showModal(); }
const button = (label, onclick, className = '') => el('button', { textContent: label, onclick, className });
const end = (...b) => el('div', { className: 'end' }, ...b);
const closing = f => () => { dialog.close(); f?.(); };
dialog.onclick = e => { if (e.target === dialog) dialog.close(); };
dialog.onclose = () => { if (!dialog.open) dialog.replaceChildren(); }; // le anteprime degli stili smettono di girare

function toast(text) { $('toast').textContent = text; $('toast').classList.add('on'); clearTimeout(toast.t); toast.t = setTimeout(() => $('toast').classList.remove('on'), 5000); }

function settings() {
  openDialog(T('settings'), el('div', { className: 'choices' },
    button(`${T('set_tuner')}: ${T('s_' + style().id)}`, chooseStyle),
    button(T('eq'), equalizer),
    button(`${T('country')}: ${countries.map(flagName).join(', ')}`, chooseCountries),
    button(T('add'), addStation),
    button(sleepLabel(), chooseSleep),
    button(T('songs'), songs),
    button(T('backup_save'), saveCopy),
    button(T('backup_read'), readCopy),
    button(T('update') + (lists ? ` (${T('list_of', day(lists.date))})` : ''), closing(updateLists)),
    checkSeen?.running ? button(`${T('check_stop')} · ${T('check_running', checkSeen.done, checkSeen.total, checkSeen.mute)}`, closing(() => api('check'))) : button(T('check'), chooseCheck)),
    end(button(T('close'), closing())));
}

function chooseStyle() {
  openDialog(T('set_tuner'), el('div', { className: 'styles' }, ...common.styles.map(s => {
    const c = el('canvas'), b = el('button', { onclick: closing(async () => { await save({ style: s.id }); dress(); }) }, c, el('b', { textContent: T('s_' + s.id) }), el('small', { textContent: T(`s_${s.id}_hint`) }));
    b.style.background = s.back; b.style.color = s.accent; b.classList.toggle('on', s === style());
    new Fx(c, s, fakeBeat).set('Radio', true, '', null);
    return b;
  })), end(button(T('cancel'), closing())));
}

/** Una radio che manca dall'elenco, col suo indirizzo: si prova, e se suona va fra le preferite. */
function addStation() {
  const url = el('input', { type: 'url', placeholder: T('add_url'), ariaLabel: T('add_url'), spellcheck: false }), name = el('input', { placeholder: T('add_name'), ariaLabel: T('add_name'), maxLength: 100, spellcheck: false });
  const note = el('p', { textContent: T('add_hint') }), go = button(T('add_ok'), null, 'strong');
  const form = el('form', { className: 'add', noValidate: true }, url, name, note, end(el('button', { type: 'button', textContent: T('cancel'), onclick: closing() }), go));
  form.onsubmit = async e => {
    e.preventDefault();
    if (go.disabled || !url.value.trim()) return url.focus();
    go.disabled = true; note.textContent = T('connecting');
    let r = {};
    try { r = await api('add', { url: url.value, name: name.value, country }); } catch { /* come se non rispondesse */ }
    go.disabled = false;
    if (r.station) {
      prefs.favorites = r.favorites;
      drawLibrary();
      if (tab === 'favorites') pick();
      familyOf = null; // puo' essere un canale di quella che suona
      if (form.isConnected) { dialog.close(); play(r.station, prefs.favorites); } else paint();
    } else note.textContent = T('add_none');
  };
  openDialog(T('add'), form);
  url.focus();
}

/** L'equalizzatore: si sente mentre si sposta. */
function equalizer() {
  let g = [...prefs.eq];
  const label = v => (v > 0 ? '+' : v < 0 ? '−' : '') + Math.abs(v);
  const cols = common.bands.map((hz, i) => {
    const e = el('input', { type: 'range', min: -12, max: 12, step: 1, value: g[i], ariaLabel: hz < 1000 ? hz + ' Hz' : hz / 1000 + ' kHz' }), v = el('b', { textContent: label(g[i]) });
    e.oninput = () => { g[i] = Number(e.value); apply(); };
    return { e, v, box: el('div', {}, v, e, el('small', { textContent: hz < 1000 ? hz : hz / 1000 + 'k' })) };
  });
  const chips = common.presets.map(p => chip(T(p.label), false, () => { g = [...p.gains]; apply(); }));
  function apply() {
    prefs.eq = g; beat?.equalize(g); lit();
    cols.forEach((c, i) => { c.e.value = g[i]; c.v.textContent = label(g[i]); });
    common.presets.forEach((p, i) => chips[i].classList.toggle('on', String(p.gains) === String(g)));
    clearTimeout(equalizer.t); equalizer.t = setTimeout(() => api('save', { eq: g }), 400);
  }
  apply();
  openDialog(T('eq'), el('nav', { className: 'presets' }, ...chips), el('div', { className: 'eq' }, ...cols.map(c => c.box)), end(button(T('close'), closing(), 'strong')));
}
const lit = () => $('equalizer').classList.toggle('on', prefs.eq.some(v => v));

function chooseCountries() {
  const main = ['IT', 'GB', 'US', 'FR', 'DE', 'ES'], sort = new Intl.Collator(document.documentElement.lang).compare;
  const rows = [['', T('country_auto', flagName(home))], ...main.map(c => [c, countryName(c)]), ['*', T('world')],
    ...common.countries.filter(c => !main.includes(c)).map(c => [c, countryName(c)]).sort((a, b) => sort(a[1], b[1]))];
  const boxes = rows.map(([c, name]) => { const i = el('input', { type: 'checkbox', value: c, checked: prefs.countries.includes(c) }); return el('label', {}, i, c && c !== '*' ? flagName(c) : name); });
  openDialog(T('country'), el('div', { className: 'checks' }, ...boxes), end(button(T('cancel'), closing()), button(T('ok'), closing(async () => {
    const chosen = boxes.map(b => b.firstChild).filter(i => i.checked).map(i => i.value);
    await save({ countries: chosen.length ? chosen : [''] });
    if (!countries.includes(country)) country = countries[0];
    lists = null;
    load();
  }), 'strong')));
}

async function updateLists() {
  toast(T('loading'));
  const lines = [];
  for (const c of countries) {
    try { const l = await api('list', { country: c, update: true }); lines.push(T('updated', countryName(c), l.stations.length)); } catch { lines.push(`${countryName(c)}: ${T('no_update')}`); }
  }
  toast(lines.join('\n'));
  load();
}

async function chooseCheck() {
  let n;
  try { n = await api('check', {}); } catch { return toast(T('no_update')); }
  const go = start => closing(async () => { await api('check', { start }); checkSeen = { running: true, done: 0, total: n.all, mute: 0 }; paint(); });
  openDialog(T('check'), el('p', { textContent: T('check_text', n.all, countries.map(countryName).join(', '), Math.max(1, Math.round(n.all * 0.15))) }),
    end(...(n.mute ? [button(T('check_mute', n.mute), go('mute'))] : []), button(T('cancel'), closing()), button(T('check_start'), go('all'), 'strong')));
}

// ---- timer ----

let sleepAt = 0, sleepTimer = 0;
const SLEEP = [10, 15, 30, 45, 60, 90, 120], FADE = 15;
const sleepLeft = () => sleepAt ? (sleepAt - Date.now()) / 1000 : 0;
const sleepLabel = () => sleepAt ? T('sleep_left', Math.max(1, Math.ceil(sleepLeft() / 60))) : T('sleep');
/** Fra [minutes] la radio sfuma e si ferma; 0 = togli. */
function sleep(minutes) {
  clearInterval(sleepTimer);
  sleepAt = minutes ? Date.now() + minutes * 60_000 : 0;
  if (sleepAt) sleepTimer = setInterval(sleepTick, 500);
  sleepTick();
}
function sleepTick() {
  const left = sleepLeft(), was = fade;
  const over = sleepAt && left <= 0;
  fade = sleepAt && !over ? Math.min(1, left / FADE) : 1;
  if (over) {
    clearInterval(sleepTimer); sleepAt = 0;
    // Del tutto, non in pausa: in pausa si scaricherebbe ancora.
    turn++; api('stop'); feeding?.abort(); audio.removeAttribute('src'); audio.load();
    Object.assign(now, { state: 'off', stream: 0, song: '', info: null });
    paint();
  }
  if (fade !== was) volume(Number($('volume').value), silent);
  $('sleep').classList.toggle('on', !!sleepAt); $('sleep').title = sleepLabel(); $('sleep').setAttribute('aria-label', sleepLabel());
}
function chooseSleep() {
  openDialog(sleepLabel(), el('div', { className: 'choices' }, ...(sleepAt ? [button(T('sleep_off'), closing(() => sleep(0)), 'strong')] : []),
    ...SLEEP.map(m => button(T('minutes', m), closing(() => sleep(m))))), end(button(T('close'), closing())));
}

// ---- gruppi, cronologia, una stazione ----

/** Le preferite di un gruppo, nel loro ordine; null = tutte. */
function grouped(name) {
  const g = name && prefs.groups.find(x => x.name === name);
  return g ? prefs.favorites.filter(f => g.ids.includes(f.id)) : prefs.favorites;
}
function random(list, from = null) {
  const l = list.filter(s => s.id !== now.station?.id && !mutes[s.id]);
  if (l.length) play(l[Math.floor(Math.random() * l.length)], list, from);
}
function groupChips() {
  if (!prefs.groups.length) return [];
  return [null, ...prefs.groups.map(g => g.name)].map(name => {
    const c = chip(name ?? T('all'), name === group, () => { group = name; redraw(); });
    if (name) c.oncontextmenu = () => editGroup(name);
    return c;
  });
}
const fillGroups = () => $('groups').replaceChildren(...(prefs.favorites.length > 1 ? [chip(T('random'), false, () => random(grouped(group), group))] : []), ...groupChips());
/** Le preferite o i gruppi sono cambiati. */
function redraw() { drawLibrary(); fillTabs(); if (tab === 'favorites' && !$('search').value.trim()) pick(); else drawList(); paint(); }
async function saveGroups(groups) { await save({ groups }); redraw(); }

function askName(title, value, done) {
  const field = el('input', { placeholder: T('group_name'), ariaLabel: T('group_name'), maxLength: 40, value, spellcheck: false });
  const form = el('form', { className: 'add' }, field, end(el('button', { type: 'button', textContent: T('cancel'), onclick: closing() }), button(T('save'), null, 'strong')));
  form.onsubmit = e => { e.preventDefault(); const n = field.value.trim().replace(/\s+/g, ' '); if (!n) return; dialog.close(); done(n); };
  openDialog(title, form);
  field.focus();
}
function editGroup(name) {
  openDialog(name, el('div', { className: 'choices' },
    button(T('group_rename'), () => askName(T('group_rename'), name, n => {
      if (prefs.groups.some(g => g.name === n)) return;
      if (group === name) group = n;
      saveGroups(prefs.groups.map(g => g.name === name ? { ...g, name: n } : g));
    })),
    button(T('remove'), () => openDialog(T('remove'), el('p', { textContent: T('group_remove_text', name) }), end(button(T('cancel'), closing()), button(T('remove'), closing(() => saveGroups(prefs.groups.filter(g => g.name !== name))), 'strong')))),
  ), end(button(T('close'), closing())));
}
/** In quali gruppi sta [s]; mettendola in un gruppo diventa preferita. */
function groupsOf(s) {
  const boxes = prefs.groups.map(g => { const i = el('input', { type: 'checkbox', checked: g.ids.includes(s.id) }); return [g, i, el('label', {}, i, g.name)]; });
  const put = async extra => {
    const groups = boxes.map(([g, i]) => ({ ...g, ids: [...g.ids.filter(x => x !== s.id), ...(i.checked ? [s.id] : [])] }));
    if (extra) { const old = groups.find(g => g.name === extra); if (!old) groups.push({ name: extra, ids: [s.id] }); else if (!old.ids.includes(s.id)) old.ids.push(s.id); }
    if (groups.some(g => g.ids.includes(s.id)) && !prefs.favorites.some(f => f.id === s.id)) prefs.favorites = await api('favorite', { id: s.id });
    await saveGroups(groups);
  };
  const fresh = () => askName(T('group_new'), '', put);
  if (!boxes.length) return fresh();
  openDialog(s.name, el('div', { className: 'checks' }, ...boxes.map(b => b[2])), end(button(T('group_new'), fresh), button(T('cancel'), closing()), button(T('save'), closing(() => put()), 'strong')));
}

const copy = async text => { await navigator.clipboard.writeText(text); toast(T('copied')); };
/** Tasto destro su una stazione, o i tre puntini nella barra. */
function more(s) {
  if (!s) return;
  const song = now.station?.id === s.id && on() && now.song;
  openDialog(s.name, el('div', { className: 'choices' },
    ...(song ? [button(`${T('song_search')}: ${song}`, closing(() => api('look', { text: song }))), button(T('song_copy'), closing(() => copy(song)))] : []),
    button(T('groups'), () => groupsOf(s)),
    button(T('share'), closing(() => copy(`${s.name}\n${s.url}`))),
    button(T('songs'), songs)), end(button(T('close'), closing())));
}

async function songs() {
  const l = await api('songs'), here = document.documentElement.lang, today = new Date().toDateString();
  const when = t => new Date(t).toLocaleString(here, new Date(t).toDateString() === today ? { timeStyle: 'short' } : { dateStyle: 'short', timeStyle: 'short' });
  const clear = () => openDialog(T('history_clear'), el('p', { textContent: T('history_clear_text') }), end(button(T('cancel'), closing()), button(T('remove'), closing(async () => { ({ prefs } = await api('forget')); fillTabs(); if (tab === 'recent') pick(); }), 'strong')));
  openDialog(T('songs'), l.length ? el('div', { className: 'choices songs' }, ...l.map(x => el('button', { onclick: () => openDialog(x.s, el('div', { className: 'choices' },
    button(T('song_search'), closing(() => api('look', { text: x.s }))), button(T('song_copy'), closing(() => copy(x.s)))), end(button(T('close'), songs))) },
    el('b', { textContent: x.s }), el('small', { textContent: `${when(x.t)} · ${x.r}` })))) : el('p', { textContent: T('songs_none') }),
  end(...(l.length || prefs.recent.length ? [button(T('history_clear'), clear)] : []), button(T('close'), closing(), 'strong')));
}

// ---- copia delle preferite ----

function saveCopy() {
  const go = kind => closing(async () => {
    try { const r = await api('export', { kind }); if (r.saved != null) toast(T('backup_saved', r.saved)); } catch { toast(T('backup_fail')); }
  });
  openDialog(T('backup_save'), el('div', { className: 'choices' }, button(T('backup_full'), go('json')), button(T('backup_m3u'), go('m3u'))), end(button(T('close'), closing())));
}
function readCopy() {
  const f = el('input', { type: 'file', accept: '.json,.m3u,.m3u8,.pls,.opml,.xml' });
  f.onchange = async () => {
    dialog.close();
    try {
      if (f.files[0].size > 2_000_000) throw new Error('troppo grande');
      const r = await api('import', { text: await f.files[0].text() });
      if (!r.new && !r.old) throw new Error('vuoto');
      prefs = r.prefs; redraw(); toast(T('backup_got', r.new, r.old));
    } catch { toast(T('backup_bad')); }
  };
  f.click();
}

async function save(what) { const s = await api('save', what); prefs = s.prefs; countries = s.countries; }

function dress() {
  const s = style();
  document.documentElement.style.setProperty('--accent', s.accent);
  document.documentElement.style.setProperty('--back', s.back);
  $('styles').textContent = `${T('set_tuner')}: ${T('s_' + s.id)}`;
  for (const f of [fx, small]) { f.style = s; f.wake(); }
  $('player').classList.toggle('moving', s.id !== 'classic');
  paint();
}

// ---- comandi ----

let loud = 1, fade = 1, silent = false;
function volume(v, muted = false) {
  loud = muted ? 0 : v * v; // all'orecchio e' piu' graduale cosi'
  silent = muted;
  if (beat) beat.gain.gain.value = loud * fade; else audio.volume = loud * fade;
  $('volume').value = v;
  set($('silence'), muted || !v ? 'silent' : 'volume', T('mute_audio'));
}
$('volume').oninput = e => { const v = Number(e.target.value); volume(v); clearTimeout(volume.t); volume.t = setTimeout(() => save({ volume: v }), 500); };
$('silence').onclick = () => volume(Number($('volume').value), !silent);
$('play').onclick = toggle; $('next').onclick = () => step(1); $('previous').onclick = () => step(-1);
$('back').onclick = rewind; $('live').onclick = goLive;
$('star').onclick = () => favorite(now.station || prefs.last);
$('sleep').onclick = chooseSleep; $('more').onclick = () => more(now.station || prefs.last);
$('settings').onclick = settings; $('styles').onclick = chooseStyle; $('equalizer').onclick = equalizer; $('country').onclick = chooseCountries;
$('search').oninput = () => { clearTimeout(search.t); search.t = setTimeout(() => { fillTabs(); if (!lists && !$('search').value.trim()) load(); else pick(); }, 250); };
addEventListener('keydown', e => {
  if (dialog.open || e.ctrlKey && e.key !== 'f' || e.altKey) return;
  if (e.key === 'f' && e.ctrlKey) { e.preventDefault(); $('search').focus(); $('search').select(); }
  else if (e.target.tagName === 'INPUT') { if (e.key === 'Escape') { $('search').value = ''; $('search').oninput(); e.target.blur(); } }
  else if (e.key === ' ' && e.target.tagName !== 'BUTTON') { e.preventDefault(); toggle(); }
  else if (e.key === 'ArrowRight') step(1);
  else if (e.key === 'ArrowLeft') step(-1);
});
addEventListener('contextmenu', e => { if (e.target.tagName !== 'INPUT') e.preventDefault(); });
if ('mediaSession' in navigator) for (const [k, f] of [['play', resume], ['pause', pause], ['stop', pause], ['nexttrack', () => step(1)], ['previoustrack', () => step(-1)], ['seekbackward', rewind]])
  try { navigator.mediaSession.setActionHandler(k, f); } catch { /* non c'e' su questa versione */ }

(async () => {
  common = await (await fetch('comuni.json')).json();
  const s = await api('state');
  ({ prefs, home, countries, mutes } = s);
  texts = common.texts[s.lang];
  document.documentElement.lang = s.lang;
  names = new Intl.DisplayNames([s.lang], { type: 'region' });
  for (const b of document.querySelectorAll('[data-i]')) b.prepend(icon(b.dataset.i));
  for (const b of document.querySelectorAll('[data-t]')) { b.title = T(b.dataset.t); b.setAttribute('aria-label', b.title); }
  $('live').textContent = T('live'); $('volume').title = T('volume'); $('volume').setAttribute('aria-label', T('volume'));
  country = countries.includes(prefs.country) ? prefs.country : countries[0];
  tab = prefs.tab ?? (prefs.favorites.length ? 'favorites' : 'popular');
  if (roomy.matches && tab === 'favorites') tab = 'popular';
  $('mine').textContent = T('favorites');
  now.queue = prefs.favorites;
  fx = new Fx($('fx'), style(), fakeBeat); small = new Fx($('small'), style(), fakeBeat);
  volume(prefs.volume);
  dress();
  lit();
  drawLibrary();
  fillTabs();
  load();
})();
