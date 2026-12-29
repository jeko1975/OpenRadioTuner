'use strict';
/* I dodici stili di OpenBoxAuto, disegnati qui su canvas: vedi RadioStyle.kt e RadioBeat.kt nella versione Android. */

const BANDS = 16, WAVE = 96;
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const levels = () => ({ bands: new Float32Array(BANDS), wave: new Float32Array(WAVE), left: 0, right: 0 });

/** Un suono qualunque, per le anteprime. */
const fakeBeat = {
  band: (i, t) => Math.abs(Math.sin(t * 2.3 + i * 1.7) * 0.5 + Math.sin(t * 5.1 + i * 0.9) * 0.3 + Math.sin(t * 9 + i * 2.6) * 0.2),
  read(o, t) {
    for (let i = 0; i < BANDS; i++) o.bands[i] = this.band(i, t);
    o.left = this.band(0, t); o.right = this.band(3, t);
    for (let i = 0; i < WAVE; i++) { const u = i / 95; o.wave[i] = Math.sin(u * 28 + t * 7) * 0.55 + Math.sin(u * 61 - t * 11) * 0.3 * this.band(3, t) + Math.sin(u * 9 + t * 3) * 0.25; }
  },
};

/** Il suono vero, da un elemento audio: bande su una scala come la sente l'orecchio, picchi a sinistra e a destra. */
class RealBeat {
  constructor(audio) {
    const c = this.context = new AudioContext();
    const source = c.createMediaElementSource(audio);
    // Il volume sta dopo: gli effetti si muovono uguale anche a volume basso.
    this.gain = c.createGain(); this.gain.connect(c.destination);
    // Fra il suono e il volume, l'equalizzatore: gli effetti ascoltano prima, come su Android.
    this.pre = c.createGain(); source.connect(this.pre);
    this.eq = common.bands.map((hz, i) => { const f = c.createBiquadFilter(); f.type = i === 0 ? 'lowshelf' : i === common.bands.length - 1 ? 'highshelf' : 'peaking'; f.frequency.value = i === 0 ? 100 : i === common.bands.length - 1 ? 10000 : hz; f.Q.value = 1; f.gain.value = 0; return f; });
    [this.pre, ...this.eq, this.gain].reduce((a, b) => (a.connect(b), b));
    const listen = node => { const a = c.createAnalyser(); a.fftSize = 1024; a.smoothingTimeConstant = 0; node.connect(a); return a; };
    this.all = listen(source);
    const split = c.createChannelSplitter(2);
    // Una radio mono riempie tutti e due i lati.
    const stereo = c.createGain(); stereo.channelCount = 2; stereo.channelCountMode = 'explicit';
    source.connect(stereo); stereo.connect(split);
    this.sides = [0, 1].map(i => { const a = c.createAnalyser(); a.fftSize = 1024; split.connect(a, i); return a; });
    this.db = new Float32Array(512); this.x = new Float32Array(1024); this.top = 0.5;
    this.edges = Array.from({ length: BANDS + 1 }, (_, i) => clamp(Math.floor(60 * (10000 / 60) ** (i / BANDS) * 1024 / c.sampleRate), 1, 511));
  }
  /** Alzando una banda si abbassa tutto altrettanto: un suono gia' pieno non si rovina. */
  equalize(gains) {
    const t = this.context.currentTime;
    this.eq.forEach((f, i) => f.gain.setTargetAtTime(gains[i], t, 0.03));
    this.pre.gain.setTargetAtTime(10 ** (-Math.max(0, ...gains) / 20), t, 0.03);
  }
  read(o) {
    this.all.getFloatFrequencyData(this.db);
    let most = 0;
    for (let b = 0; b < BANDS; b++) {
      let m = -200;
      for (let k = this.edges[b]; k <= Math.max(this.edges[b], this.edges[b + 1] - 1); k++) m = Math.max(m, this.db[k]);
      // 13,5: un suono pieno qui segna -13,5 dB. Gli acuti sono sempre piu' deboli: 1,2 dB in piu' a banda.
      o.bands[b] = clamp((m + 13.5 + b * 1.2 + 55) / 50, 0, 1);
      most = Math.max(most, o.bands[b]);
    }
    this.top = Math.max(this.top * 0.995, most, 0.35);
    for (let b = 0; b < BANDS; b++) o.bands[b] /= this.top;
    const peak = a => { a.getFloatTimeDomainData(this.x); let p = 0; for (const v of this.x) p = Math.max(p, Math.abs(v)); return p; };
    o.left = peak(this.sides[0]); o.right = peak(this.sides[1]);
    const loud = Math.max(0.05, peak(this.all));
    for (let i = 0; i < WAVE; i++) o.wave[i] = this.x[Math.floor(i * 1024 / WAVE)] / loud * 0.9;
  }
}

/** Il numero di un nome, come hashCode di Kotlin: stesso colore e stesso punto sulla scala di Android. */
const hash = s => { let h = 0; for (let i = 0; i < s.length; i++) h = Math.imul(31, h) + s.charCodeAt(i) | 0; return h; };
const mod = (a, n) => ((a % n) + n) % n;
function colorOf(name) { // HSV(tinta, 0.45, 0.5)
  const h = mod(hash(name), 360) / 60, f = n => { const k = (n + h) % 6; return Math.round(255 * (0.5 - 0.225 * Math.max(0, Math.min(k, 4 - k, 1)))); };
  return `rgb(${f(5)},${f(3)},${f(1)})`;
}
function initials(name) {
  const words = name.split(/[ \-|]/).filter(w => /[\p{L}\p{N}]/u.test(w) && w.toLowerCase() !== 'radio');
  return words.slice(0, 2).map(w => w.match(/[\p{L}\p{N}]/u)[0]).join('').toUpperCase() || 'R';
}

/** Quanto puo' essere alto un disegno rispetto alla larghezza, dove quasi quadrato starebbe male. */
const TALL = { eighties: 0.6, scope: 0.75, bars: 0.8 };

class Fx {
  constructor(canvas, style, beat) {
    Object.assign(this, { canvas, style, beat, playing: false, name: '', text: '', logo: null, lev: 0, turn: 0, last: 0, now: levels(), shown: levels(), running: false });
    this.c = canvas.getContext('2d');
    new ResizeObserver(() => this.wake()).observe(canvas);
  }
  set(name, playing, text, logo) {
    if (this.name === name && this.playing === playing && this.text === text && this.logo === logo) return;
    Object.assign(this, { name, playing, text, logo });
    this.wake();
  }
  /** Va finche' suona; in pausa si posa e poi si ferma. */
  wake() {
    this.until = performance.now() + 1500;
    if (this.running) return;
    this.running = true;
    const tick = now => {
      if (!this.canvas.isConnected) { this.running = false; return; }
      if (now / 1000 - this.last >= 0.03) this.frame(now / 1000);
      if (this.playing && this.style.id !== 'classic' || now < this.until) requestAnimationFrame(tick); else this.running = false;
    };
    requestAnimationFrame(tick);
  }
  frame(t) {
    const dt = t - this.last > 0.2 ? 0.033 : t - this.last;
    this.last = t;
    this.lev += ((this.playing ? 1 : 0) - this.lev) * Math.min(1, dt * 5);
    this.turn += dt * 1.9 * this.lev;
    const n = this.now, s = this.shown;
    if (this.playing) this.beat.read(n, t); else { n.bands.fill(0); n.wave.fill(0); n.left = n.right = 0; }
    for (let i = 0; i < BANDS; i++) s.bands[i] += (n.bands[i] - s.bands[i]) * Math.min(1, dt * (n.bands[i] > s.bands[i] ? 22 : 7));
    for (const k of ['left', 'right']) s[k] += (n[k] - s[k]) * Math.min(1, dt * (n[k] > s[k] ? 18 : 5));
    for (let i = 0; i < WAVE; i++) s.wave[i] += (n.wave[i] - s.wave[i]) * 0.6;
    const { canvas, c } = this, d = devicePixelRatio, w = canvas.clientWidth, h = canvas.clientHeight;
    if (w < 8 || h < 8) return;
    if (canvas.width !== Math.round(w * d) || canvas.height !== Math.round(h * d)) { canvas.width = Math.round(w * d); canvas.height = Math.round(h * d); }
    c.setTransform(d, 0, 0, d, 0, 0);
    c.clearRect(0, 0, w, h);
    // In grande si disegna in scala, cosi' tratti e scritte crescono col resto; troppo alto, si sta in mezzo.
    const tall = Math.min(h, w * (TALL[this.style.id] ?? 0.95)), z = clamp(Math.min(w / 340, tall / 200), 1, 5);
    c.translate(0, (h - tall) / 2); c.scale(z, z);
    this.draw(c, w / z, tall / z, t % 3600);
  }
  band(i, n) {
    const x = i * (BANDS - 1) / Math.max(1, n - 1), a = Math.floor(x), b = this.shown.bands;
    return b[a] + (b[Math.min(a + 1, BANDS - 1)] - b[a]) * (x - a);
  }

  // ---- pennello ----
  box(x, y, w, h, r, color) { const c = this.c; c.fillStyle = color; c.beginPath(); c.roundRect(x, y, Math.max(0, w), Math.max(0, h), Math.max(0, r)); c.fill(); }
  disc(x, y, r, color) { const c = this.c; c.fillStyle = color; c.beginPath(); c.arc(x, y, Math.max(0, r), 0, 7); c.fill(); }
  ring(x, y, r, color, width) { this.arc(x, y, r, 0, 360, color, width); }
  arc(x, y, r, from, sweep, color, width) {
    const c = this.c; c.strokeStyle = color; c.lineWidth = width; c.lineCap = 'butt';
    c.beginPath(); c.arc(x, y, Math.max(0, r), from * Math.PI / 180, (from + sweep) * Math.PI / 180); c.stroke();
  }
  line(x1, y1, x2, y2, color, width) { const c = this.c; c.strokeStyle = color; c.lineWidth = width; c.lineCap = 'round'; c.beginPath(); c.moveTo(x1, y1); c.lineTo(x2, y2); c.stroke(); }
  font(size, mono) { this.c.font = `700 ${size}px ${mono ? 'Consolas, monospace' : '"Segoe UI", sans-serif'}`; }
  write(s, x, y, size, color, align = 'center', mono = false) { const c = this.c; this.font(size, mono); c.fillStyle = color; c.textAlign = align; c.fillText(s, x, y); }
  fade(color, a) { return color + Math.round(clamp(a, 0, 1) * 255).toString(16).padStart(2, '0'); }
  turned(x, y, deg, f) { const c = this.c; c.save(); c.translate(x, y); c.rotate(deg * Math.PI / 180); c.translate(-x, -y); f(); c.restore(); }
  drawLogo(x, y, side, round) {
    const c = this.c, l = this.logo, x0 = x - side / 2, y0 = y - side / 2;
    c.save(); c.beginPath(); c.roundRect(x0, y0, side, side, Math.min(round, side / 2)); c.clip();
    if (l) {
      c.fillStyle = '#fff'; c.fillRect(x0, y0, side, side);
      const k = Math.min(side / l.naturalWidth, side / l.naturalHeight), w = l.naturalWidth * k, h = l.naturalHeight * k;
      c.imageSmoothingQuality = 'high';
      c.drawImage(l, x - w / 2, y - h / 2, w, h);
    } else {
      c.fillStyle = this.name ? colorOf(this.name) : '#2A313C'; c.fillRect(x0, y0, side, side);
      if (this.name) { c.textBaseline = 'middle'; this.write(initials(this.name), x, y + side * 0.02, side * 0.36, '#fff'); c.textBaseline = 'alphabetic'; }
      else { // la radio del logo
        c.translate(x, y); c.scale(side / 40, side / 40); c.translate(-12, -12); c.fillStyle = this.style.accent; c.fill(new Path2D(ICONS.radio));
      }
    }
    c.restore();
  }

  draw(c, w, h, t) {
    const a = this.style.accent, m = w / 2, n = h / 2, { lev, turn, shown } = this, B = shown.bands;
    const bass = (B[0] + B[1] + B[2] + B[3]) / 4, sin = Math.sin;
    switch (this.style.id) {
      case 'bars': {
        const k = clamp(Math.floor(w / 11), 6, 40), step = w / k;
        for (let i = 0; i < k; i++) { const b = Math.max(3, this.band(i, k) * h * 0.96); this.box(i * step + 1, h - b, step - 3, b, 2, i > k * 0.75 ? '#FFD45C' : a); }
        break;
      }
      case 'waves': {
        const side = Math.min(h * 0.62, w * 0.5);
        for (let i = 0; i < 4; i++) { const f = (turn * 0.24 + i / 4) % 1; this.ring(m, n, side * 0.5 + f * Math.max(w * 0.42, 40), this.fade(a, (1 - f) * lev * (0.35 + 0.65 * bass)), 2 + 2 * bass); }
        this.drawLogo(m, n, side * (1 + 0.06 * bass * lev), side);
        break;
      }
      case 'dial': {
        const top = Math.max(4, n - 44), hh = Math.min(h - 8, 88), brown = '#5A3712', mid = top + hh / 2, every = w < 190 ? 8 : 4;
        this.box(0, top, w, hh, 6, '#F2D9A0');
        for (let i = 0; i <= 24; i++) {
          const u = 12 + i * (w - 24) / 24;
          this.line(u, mid + 3, u, mid + (i % 4 ? 9 : 16), brown, 1.2);
          if (i % every === 0) this.write(`${88 + Math.floor(i * 20 / 24)}`, u, mid - 5, 11, brown);
        }
        // Ogni stazione ha il suo punto sulla scala; in pausa l'ago va a riposo.
        const spot = mod(hash(this.name), 1000) / 1000 * 0.8 + 0.1, u = 12 + (w - 24) * spot * lev + sin(t * 9) * 1.2 * bass * lev;
        this.line(u, top + 5, u, top + hh - 5, '#D8232A', 2.5);
        this.box(0, top, w, 5, 3, this.fade('#FFE9B8', 0.35 + 0.6 * lev * (0.5 + 0.5 * bass)));
        break;
      }
      case 'eye': {
        const rad = Math.min(w, h) * 0.47, open = clamp(0.95 - 0.8 * bass * lev, 0.05, 1) * 60;
        const wedge = (from, sweep, color) => { c.fillStyle = color; c.beginPath(); c.moveTo(m, n); c.arc(m, n, rad, from * Math.PI / 180, (from + sweep) * Math.PI / 180); c.fill(); };
        this.disc(m, n, rad, '#0C2A16');
        wedge(90 + open / 2, 360 - open, lev > 0.1 ? a : '#1F5C35');
        wedge(200, 90, this.fade('#FFFFFF', 0.12 * lev));
        this.disc(m, n, rad * 0.34, '#111111'); this.ring(m, n, rad, '#3A3A3A', 3);
        const dots = Math.min(8, Math.floor((m - rad - 14) / 9));
        for (let i = 0; i < dots; i++) for (const s of [-1, 1]) this.disc(m + s * (rad + 12 + i * 9), n, 3.2, this.fade(a, 0.12 + 0.88 * this.band(i * 2, 16) * lev));
        break;
      }
      case 'vu': {
        const z = w / 2 - 5;
        for (let i = 0; i < 2; i++) {
          const x = i * (z + 10), hh = Math.min(h - 4, z * 0.95), top = n - hh / 2;
          c.save(); c.beginPath(); c.rect(x, top, z, hh); c.clip();
          this.box(x, top, z, hh, 6, '#F6E6C0');
          if (lev > 0.05) this.box(x, top, z, hh, 6, this.fade('#FFC04D', 0.22 * lev));
          const ox = x + z / 2, oy = top + hh + 6, rad = Math.min(hh * 0.86, z * 0.62);
          this.arc(ox, oy, rad, 230, 50, '#4A3A1C', 2); this.arc(ox, oy, rad, 280, 30, '#D8232A', 4);
          const an = (230 + 80 * clamp((i ? shown.right : shown.left) * lev, 0, 1)) * Math.PI / 180;
          this.line(ox, oy, ox + Math.cos(an) * (rad + 5), oy + sin(an) * (rad + 5), '#1A1A1A', 2);
          this.write(i ? 'R' : 'L', x + 9, top + hh - 7, 11, '#4A3A1C');
          if (z > 70) this.write('VU', ox, top + hh - 7, 10, '#4A3A1C');
          c.restore();
        }
        break;
      }
      case 'vinyl': {
        const rad = Math.min(w * 0.42, h * 0.48), deg = turn * 57.3 % 360;
        this.disc(m, n, rad, '#0B0B0B');
        for (const k of [0.94, 0.82, 0.7, 0.58]) this.ring(m, n, rad * k, k === 0.82 ? this.fade(a, 0.25 + 0.5 * bass * lev) : '#333333', 1);
        this.turned(m, n, deg, () => {
          this.line(m - rad * 0.95, n, m - rad * 0.55, n, '#FFFFFF26', 2); this.line(m + rad * 0.55, n, m + rad * 0.95, n, '#FFFFFF26', 2);
          this.drawLogo(m, n, rad * 0.86, rad);
        });
        this.disc(m, n, 2.5, '#0B0B0B');
        const ax = Math.min(w - 6, m + rad + 14); // il braccio si alza in pausa
        this.turned(ax, 6, 24 * lev + 1.2 * sin(t * 4) * lev, () => { this.line(ax, 6, ax, 6 + h * 0.62, '#C9C9C9', 3); this.box(ax - 4, 4 + h * 0.6, 8, 11, 2, a); });
        this.disc(ax, 7, 5, '#8C8C8C');
        break;
      }
      case 'tape': {
        const bw = Math.min(w * 0.94, h * 1.6), bh = Math.min(h - 4, bw * 0.66), x = m - bw / 2, y = n - bh / 2, label = this.name.slice(0, 18);
        this.box(x, y, bw, bh, 7, '#E9E2D0'); this.box(x + bw * 0.07, y + bh * 0.08, bw * 0.86, bh * 0.24, 3, a);
        const size = Math.max(12, bh * 0.1); this.font(size);
        this.write(label, m, y + bh * 0.24, Math.min(size, size * bw * 0.8 / Math.max(1, c.measureText(label).width)), '#5A2438');
        this.box(x + bw * 0.14, y + bh * 0.4, bw * 0.72, bh * 0.42, bh * 0.21, '#2A2A33');
        for (const s of [-1, 1]) {
          const ox = m + s * bw * 0.2, oy = y + bh * 0.61;
          this.disc(ox, oy, bh * (0.185 + s * 0.012), '#5B4A3A');
          this.turned(ox, oy, turn * 57.3 % 360, () => {
            this.disc(ox, oy, bh * 0.14, '#F4F4F4');
            for (let i = 0; i < 6; i++) this.turned(ox, oy, 60 * i, () => this.box(ox - 1.5, oy + bh * 0.06, 3, bh * 0.07, 1, '#2A2A33'));
            this.disc(ox, oy, bh * 0.045, '#2A2A33');
          });
        }
        for (let i = 0; i < 5; i++) this.box(m - 12 + i * 5, y + bh * 0.88, 3, bh * 0.07, 1, this.fade('#D8232A', 0.15 + 0.85 * this.band(i * 3, 16) * lev));
        break;
      }
      case 'eighties': {
        this.box(0, 2, w, h - 4, 5, '#06231D');
        c.save(); c.beginPath(); c.rect(6, 2, w - 12, h - 4); c.clip();
        const size = Math.min(h * 0.32, 34), s = ([...new Set([this.name, this.text].filter(x => x.trim()))].join('   ·   ') + '   ·   ').toUpperCase();
        this.font(size, true);
        const long = Math.max(1, c.measureText(s).width);
        for (let x = 8 - turn * 26 % long; x < w; x += long) this.write(s, x, h * 0.42, size, lev > 0.1 ? a : '#1F7A66', 'left', true);
        c.restore();
        const k = clamp(Math.floor(w / 10), 6, 40), step = (w - 16) / k;
        for (let i = 0; i < k; i++) for (let q = 0; q < 5; q++)
          this.box(8 + i * step, h * 0.88 - q * h * 0.075, step - 2, h * 0.052, 1, this.band(i, k) * lev * 5 > q + 0.2 ? (q > 3 ? '#FF6B5C' : a) : '#0F3A31');
        break;
      }
      case 'neon': {
        const side = Math.min(h * 0.86, w * 0.6), glow = 0.4 + 0.6 * bass;
        for (const [width, alpha] of [[11, 0.12], [7, 0.22], [2.5, 1]]) {
          c.lineWidth = width; c.strokeStyle = this.fade(a, alpha * (0.3 + 0.7 * glow * lev));
          c.beginPath(); c.roundRect(m - side / 2, n - side / 2, side, side, 16); c.stroke();
        }
        const count = clamp(Math.floor((m - side / 2) / 12), 0, 6);
        for (const s of [-1, 1]) for (let i = 1; i <= count; i++)
          this.arc(m + s * side * 0.36, n, side * 0.2 + i * 12, s > 0 ? -38 : 142, 76, this.fade('#3DDCFF', 0.1 + 0.9 * this.band(i * 2, 16) * lev), 2.5);
        this.drawLogo(m, n, side * 0.7, 10);
        break;
      }
      case 'scope': {
        this.box(0, 0, w, h, 6, '#08140A');
        for (let i = 1; i < 4; i++) this.line(0, h * i / 4, w, h * i / 4, '#17301A', 1);
        for (let i = 1; i < 9; i++) this.line(w * i / 9, 0, w * i / 9, h, '#17301A', 1);
        c.beginPath();
        shown.wave.forEach((v, i) => { const u = i / (WAVE - 1); c.lineTo(u * w, n + sin(u * Math.PI) * h * 0.45 * lev * v); });
        c.lineJoin = 'round';
        c.lineWidth = 6; c.strokeStyle = this.fade(a, 0.2); c.stroke();
        c.lineWidth = 2; c.strokeStyle = a; c.stroke();
        break;
      }
      case 'kitt': {
        const rows = 9, cw = Math.min(30, w * 0.13), hh = (h - 6) / rows;
        // Cinque colonne: quella in mezzo e' sempre la piu' alta, ai lati calano.
        const loud = Math.min(1, Math.max(shown.left, shown.right) * 0.4 + Math.max(...B) * 0.3 + bass * 0.5);
        for (const q of [-2, -1, 0, 1, 2]) {
          const v = loud * (1 - 0.27 * Math.abs(q)) * lev;
          for (let i = 0; i < rows; i++) {
            const far = Math.abs(i - 4) / 5;
            this.box(m - cw / 2 + q * (cw + Math.min(7, cw * 0.22)), 3 + i * hh, cw, hh - 3, 1.5, far < v * 1.05 || i === 4 && lev > 0.1 ? a : '#3A0F0C');
          }
        }
        break;
      }
      default: { const side = Math.min(w, h, 240); this.drawLogo(m, n, side, side * 0.2); }
    }
  }
}

const ICONS = {
  equalizer: 'M10,20h4V4h-4v16zM4,20h4v-8H4v8zM16,9v11h4V9h-4z',
  radio: 'M3.24,6.15C2.51,6.43 2,7.17 2,8v12c0,1.1 0.89,2 2,2h16c1.11,0 2,-0.9 2,-2V8c0,-1.11 -0.89,-2 -2,-2H8.3l8.26,-3.34L15.88,1 3.24,6.15zM7,20c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3 3,1.34 3,3 -1.34,3 -3,3zM20,12h-2v-2h-2v2H4V8h16v4z',
  play: 'M8,5v14l11,-7z', pause: 'M6,19h4V5H6zM14,5v14h4V5z', next: 'M6,18l8.5,-6L6,6zM16,6v12h2V6z', previous: 'M6,6h2v12H6zM9.5,12l8.5,6V6z',
  back: 'M12,5V1L7,6l5,5V7a6,6 0 1,1 -6,6H4a8,8 0 1,0 8,-8z',
  star: 'M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z',
  empty: 'M22,9.24l-7.19,-0.62L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21 12,17.27 18.18,21l-1.63,-7.03L22,9.24zM12,15.4l-3.76,2.27 1,-4.28 -3.32,-2.88 4.38,-0.38L12,6.1l1.71,4.04 4.38,0.38 -3.32,2.88 1,4.28L12,15.4z',
  search: 'M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z',
  settings: 'M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z',
  volume: 'M3,9v6h4l5,5V4L7,9zM16.5,12A4.5,4.5 0 0,0 14,7.97v8.05A4.5,4.5 0 0,0 16.5,12zM14,3.23v2.06a7,7 0 0,1 0,13.42v2.06a9,9 0 0,0 0,-17.54z',
  silent: 'M16.5,12A4.5,4.5 0 0,0 14,7.97v2.21l2.45,2.45a4,4 0 0,0 0.05,-0.63zM19,12c0,0.94 -0.2,1.82 -0.54,2.64l1.51,1.51A8.8,8.8 0 0,0 21,12a9,9 0 0,0 -7,-8.77v2.06A7,7 0 0,1 19,12zM4.27,3L3,4.27 7.73,9H3v6h4l5,5v-6.73l4.25,4.25A7,7 0 0,1 14,18.7v2.06a9,9 0 0,0 3.69,-1.81L19.73,21 21,19.73zM12,4L9.91,6.09 12,8.18z',
};
