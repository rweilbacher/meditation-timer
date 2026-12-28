"""Takes a bell apart, so a new one can be modelled on what it does. For WAV, FLAC or OGG at 44.1 kHz or more, one single strike.
Needs numpy, scipy and soundfile.   python3 study.py bell.wav [more.wav]

Prints the tones as rows for bells.py (ratio, dB, partner dB, waver Hz, ring s, partner ring s), how the two ears differ,
the strike in the layout of STRIKE in bells.py, and how the level falls. Levels are relative to the ring at 80-500 ms.
Rings longer than the recording are estimates. Tones below about -45 dB are unreliable."""
import sys
import numpy as np, soundfile as sf
from scipy.signal import fftconvolve, find_peaks, firwin, butter, sosfiltfilt, resample_poly
SR = 44100
BAND = ((40, 130), (130, 350), (350, 1200), (1200, 3000), (3000, 9000)); EDGE = (0, .004, .01, .02, .035, .06, .1, .17, .3)
db = lambda v: 20 * np.log10(abs(v) + 1e-9)


def load(fn):
    x, sr = sf.read(fn, always_2d=True); x = x[:, :2]
    if sr != SR: x = resample_poly(x, SR, sr, axis=0)
    c = int(np.argmax((x ** 2).sum(0))); x = x / abs(x[:, c]).max()
    on = int(np.argmax(abs(x[:, c]) > .1)); return x[on:], c      # starts at the strike; c is the louder side


def modes(z, fmax=9000, T=5.):
    """Frequency and decay rate of every tone: find peaks, then resolve each one in its own narrow band (matrix pencil),
    which separates partners only a fraction of a hertz apart."""
    y = z[int(.03 * SR):int(T * SR)]; M = 2 ** 19; f = np.fft.rfftfreq(M, 1 / SR); pk = set()
    for s, dist, w, pr in ((y, 6, 60, 14), (y[:int(.35 * SR)], 25, 55, 14)):   # the early part catches tones that fade fast
        Z = db(np.fft.rfft(s * np.hanning(len(s)), M)); Z[(f < 70) | (f > fmax)] = -300
        pk |= set(f[find_peaks(Z, distance=int(dist / f[1]), height=Z.max() - w, prominence=pr)[0]])
    groups = []
    for p in sorted(pk):
        if groups and p - groups[-1][-1] < 18: groups[-1].append(p)
        else: groups.append([p])
    out = []; n = np.arange(len(y))
    for g in groups:
        c = np.mean(g); bw = max(22, (g[-1] - g[0]) / 2 + 14); D = int(SR / (4 * bw))
        q = fftconvolve(y * np.exp(-2j * np.pi * c * n / SR), firwin(8 * D + 1, bw / (SR / 2)), 'same')[4 * D::D][:int(4 * SR / D)]
        if len(q) < 24: continue
        _, s, V = np.linalg.svd(np.lib.stride_tricks.sliding_window_view(q, min(len(q) // 3, 70)), full_matrices=False)
        V = V[:int(min(2 * len(g) + 2, (s > s[0] * .012).sum()))].T
        for e in np.linalg.eigvals(np.linalg.pinv(V[:-1]) @ V[1:]):
            fr = c + np.angle(e) * SR / D / 2 / np.pi; d = -np.log(abs(e)) * SR / D
            if .08 < d < 60 and abs(fr - c) < bw: out.append((fr, d))
    out.sort(); keep = []
    for m in out:
        if not keep or m[0] - keep[-1][0] >= .12: keep.append(m)
    return np.array(keep).T


def study(fn):
    x, c = load(fn); f, d = modes(x[:, c]); s = int(.03 * SR); K = min(int(1.6 * SR), len(x) - s); t = np.arange(s, s + K) / SR
    A = np.empty((K, 2 * len(f)))
    for i in range(len(f)): e = np.exp(-d[i] * t); A[:, 2 * i] = e * np.cos(2 * np.pi * f[i] * t); A[:, 2 * i + 1] = e * np.sin(2 * np.pi * f[i] * t)
    G = A.T @ A; G += np.eye(len(G)) * 1e-4 * np.trace(G) / len(G)
    co = np.linalg.solve(G, A.T @ x[s:s + K]); C = co[::2] - 1j * co[1::2]; a = np.sqrt((abs(C) ** 2).sum(1)); left = x[s:s + K] - A @ co
    print('\n%s   %.1f s, not explained by tones: %.0f dB' % (fn.split('/')[-1], len(x) / SR, db(np.sqrt((left ** 2).mean() / (x[s:s + K] ** 2).mean()))))
    o = [i for i in range(len(f)) if 6.9 / d[i] > 1.5 and a[i] > a.max() * 10 ** (-50 / 20)]
    f0 = min(f[i] for i in o if a[i] > a.max() * .1); used = set()
    print('lowest tone %.1f Hz\n(ratio, dB, partner dB, waver Hz, ring, partner ring)   louder left, left ahead' % f0)
    base = a[min(o, key=lambda i: abs(f[i] - f0))]
    for i in sorted(o, key=lambda i: -a[i]):          # strongest first; its partner is the strongest tone close by
        if i in used: continue
        used.add(i); near = [j for j in o if j not in used and abs(f[j] - f[i]) < min(25, .04 * f[i])]; row = [f[i] / f0, db(a[i] / base)]
        if near: j = max(near, key=lambda j: a[j]); used.update(near); row += [db(a[j] / a[i]), abs(f[j] - f[i]), 6.9 / d[i], 6.9 / d[j]]
        else: row += [-60, 1, 6.9 / d[i], 6.9 / d[i]]
        ears = '   %+3.0f dB, %+4.0f deg' % (db(C[i, 0]) - db(C[i, 1]), np.degrees(np.angle(C[i, 0] / C[i, 1]))) if x.shape[1] > 1 else ''
        print('(%.3f, %.0f, %.0f, %.2f, %.0f, %.0f)%s' % (*row, ears))
    if x.shape[1] > 1: print('ears alike (1 = mono): %.2f' % np.corrcoef(x[:3 * SR].T)[0, 1])
    y = x[:3 * SR, c]; tt = np.arange(len(y)) / SR; w = np.zeros(len(y))
    for i in range(len(f)):
        if 6.9 / d[i] > .5: w += np.real(C[i, c] * np.exp((2j * np.pi * f[i] - d[i]) * tt))
    w *= .5 - .5 * np.cos(np.pi * np.clip(tt / .008, 0, 1)); L = np.sqrt((y[int(.08 * SR):int(.5 * SR)] ** 2).mean())
    R = lambda v, p, q: db(np.sqrt((v[int(p * SR):int(q * SR)] ** 2).mean()) / L)
    print('strike, dB per time window ending at ms', [int(1000 * e) for e in EDGE[1:]])
    for lo, hi in BAND:
        q = butter(4, [lo, hi], 'band', fs=SR, output='sos'); E = sosfiltfilt(q, y - w); X = sosfiltfilt(q, y)   # never more than was recorded
        print(('%d-%d Hz' % (lo, hi)).rjust(13), [round(min(R(E, p, r), R(X, p, r) - 3)) for p, r in zip(EDGE, EDGE[1:])])
    h = sosfiltfilt(butter(2, 350, 'high', fs=SR, output='sos'), x[:, c]); r = lambda v, p: db(np.sqrt((v[int(p * SR):int((p + .5) * SR)] ** 2).mean()))
    for name, v in (('all of it', x[:, c]), ('above 350 Hz, roughly a phone', h)):
        print('level from 1 s to 4 s, %s: %.0f dB' % (name, r(v, 4) - r(v, 1)) if len(v) > 4.5 * SR else 'too short for the fade')


for fn in sys.argv[1:]: study(fn)
