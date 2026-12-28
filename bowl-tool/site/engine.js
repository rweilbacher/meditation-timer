// Singing bowl synthesiser. The page, its worker and render.mjs all use this one file,
// so a recipe sounds the same in the tool and in the file made for the timer.
(function (root) {
const SR = 24000;                       // same rate as the timer's bell files
const RATIO = [1, 2.72, 5.05, 7.9, 11.2];     // pitches of the bowl's tones, as multiples of the lowest
const FADE = [19, 12, 6.5, 3.2, 1.6].map(d => d / 19); // how long each rings, relative to the lowest

// The bowl that is in the meditation timer (bells2.py, 'bowl').
const TIMER = { pitch: 222, ring: 19, bright: 0, highs: 1, spread: 1, shimmer: .49, depth: .2,
  attack: 7, tap: .0175, mallet: 1800, room: .16, size: 1.8, levels: [1, .62, .24, .09, .035] };

function noise(seed) {                  // repeatable normally distributed noise
  let a = seed >>> 0, spare = null;
  const u = () => { a = a + 0x6D2B79F5 | 0; let t = Math.imul(a ^ a >>> 15, 1 | a); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; };
  return () => { if (spare !== null) { const s = spare; spare = null; return s; }
    const r = Math.sqrt(-2 * Math.log(1 - u())), p = 2 * Math.PI * u(); spare = r * Math.sin(p); return r * Math.cos(p); };
}
function filter(x, type, f) {           // second-order Butterworth, in place
  const w = 2 * Math.PI * Math.min(f, SR * .46) / SR, c = Math.cos(w), al = Math.sin(w) / Math.SQRT2, a0 = 1 + al;
  const k = type === 'low' ? 1 - c : 1 + c, b0 = k / 2 / a0, b1 = (type === 'low' ? k : -k) / a0, a1 = -2 * c / a0, a2 = (1 - al) / a0;
  let x1 = 0, x2 = 0, y1 = 0, y2 = 0;
  for (let i = 0; i < x.length; i++) { const v = x[i], y = b0 * v + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = v; y2 = y1; y1 = y; x[i] = y; }
  return x;
}
function fft(re, im) {                  // in-place radix-2
  const n = re.length;
  for (let i = 1, j = 0; i < n; i++) { let b = n >> 1; for (; j & b; b >>= 1) j ^= b; j ^= b;
    if (i < j) { let t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
  const cs = new Float64Array(n / 2), sn = new Float64Array(n / 2);
  for (let i = 0; i < n / 2; i++) { cs[i] = Math.cos(2 * Math.PI * i / n); sn[i] = -Math.sin(2 * Math.PI * i / n); }
  for (let len = 2; len <= n; len <<= 1) { const h = len >> 1, st = n / len;
    for (let i = 0; i < n; i += len) for (let j = i, k = 0; j < i + h; j++, k += st) {
      const l = j + h, r = re[l] * cs[k] - im[l] * sn[k], m = re[l] * sn[k] + im[l] * cs[k];
      re[l] = re[j] - r; im[l] = im[j] - m; re[j] += r; im[j] += m; } }
}
function convolve(x, h) {               // x (long) with h (the room), overlap-add
  let n = 1024; while (n < h.length * 2) n *= 2;
  const step = n - h.length + 1, hr = new Float64Array(n), hi = new Float64Array(n), out = new Float64Array(x.length);
  hr.set(h); fft(hr, hi);
  for (let at = 0; at < x.length; at += 2 * step) {   // two real blocks per transform
    const a = new Float64Array(n), b = new Float64Array(n);
    a.set(x.subarray(at, at + step)); b.set(x.subarray(at + step, at + 2 * step)); fft(a, b);
    for (let i = 0; i < n; i++) { const r = a[i] * hr[i] - b[i] * hi[i], m = a[i] * hi[i] + b[i] * hr[i]; a[i] = r; b[i] = -m; }
    fft(a, b);
    for (let i = 0; i < n; i++) { if (at + i < out.length) out[at + i] += a[i] / n; if (at + step + i < out.length) out[at + step + i] -= b[i] / n; }
  }
  return out;
}
const seconds = p => Math.round(Math.max(6, Math.min(30, p.ring * 16 / 19)) * 10) / 10;
function render(p, seed = SEED) {
  const n = Math.round(seconds(p) * SR), y = new Float64Array(n), att = p.attack / 1000;
  RATIO.forEach((q, i) => {
    const f = p.pitch * Math.pow(q, p.spread); if (f > SR * .45) return;
    const amp = p.levels[i] * Math.pow(10, p.bright * i / 20), d = p.ring * (i ? FADE[i] * p.highs : 1), beat = p.shimmer * (i ? .63 / .49 : 1);
    for (const [g, fr, ph] of [[1 - p.depth, f - beat / 2, 0], [p.depth, f + beat / 2, .6]]) {
      if (fr <= 0) continue;
      const w = 2 * Math.PI * fr / SR, c = Math.cos(w), s = Math.sin(w), k = Math.exp(-6.9 / d / SR), ka = Math.exp(-1 / att / SR);
      let u = Math.cos(ph), v = Math.sin(ph), e = amp * g, a = 1;
      for (let t = 0; t < n; t++) { y[t] += e * (1 - a) * v; const z = u * c - v * s; v = v * c + u * s; u = z; e *= k; a *= ka; }
    }
  });
  const rnd = noise(seed), m = Math.round(.15 * SR), s = new Float64Array(m);
  for (let i = 0; i < m; i++) s[i] = rnd();
  filter(filter(s, 'high', p.mallet / 6), 'low', p.mallet);
  for (let i = 0; i < m; i++) { const t = i / SR; y[i] += p.tap * Math.SQRT1_2 * s[i] * Math.exp(-t / .02) * (1 - Math.exp(-t / .0015)); }
  if (p.room > 0) {
    const h = new Float64Array(Math.round(p.size * 1.3 * SR)), r2 = noise(seed + 1); let e = 0;
    for (let i = 0; i < h.length; i++) h[i] = r2() * Math.exp(-6.9 * i / SR / p.size);
    filter(filter(h, 'high', 180), 'low', 4500); h.fill(0, 0, Math.round(.012 * SR));
    for (const v of h) e += v * v; e = Math.SQRT2 / Math.sqrt(e);
    const w = convolve(y, h); for (let i = 0; i < n; i++) y[i] += p.room * e * w[i];
  }
  const tail = Math.round(2.5 * SR); for (let i = 0; i < tail; i++) y[n - tail + i] *= Math.cos(Math.PI / 2 * i / (tail - 1)) ** 2;
  // Every version is brought to the same loudness, so a louder one does not win just for being louder.
  let pk = 0, pw = 0; const two = 2 * SR; for (let i = 0; i < n; i++) { const v = Math.abs(y[i]); if (v > pk) pk = v; if (i < two) pw += v * v; }
  const g = Math.min(LOUD / Math.sqrt(pw / two || 1), .95 / (pk || 1), 1), out = new Float32Array(n);
  for (let i = 0; i < n; i++) out[i] = y[i] * g;
  return out;
}
const SEED = 24, LOUD = .17;
const api = { SR, RATIO, TIMER, render, seconds };
if (typeof module !== 'undefined' && module.exports) module.exports = api;
else if (typeof WorkerGlobalScope !== 'undefined' && root instanceof WorkerGlobalScope)
  root.onmessage = e => { const x = render(e.data.p); root.postMessage({ id: e.data.id, x }, [x.buffer]); };
else root.Bowl = api;
})(globalThis);
