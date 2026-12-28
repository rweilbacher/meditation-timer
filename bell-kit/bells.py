"""Generates every bell in Timer. No recordings are used. Needs Python 3, numpy and scipy (ffmpeg only for --mp3).

  python3 bells.py                    all 26 bells into ./bells-out as 24 kHz stereo WAV
  python3 bells.py dusk cedar         only these
  python3 bells.py --pcm --out DIR    raw PCM and bells.json, the format Timer takes
  python3 bells.py --check            render all and compare with the ones in Timer (../timer-app/bells)
  python3 bells.py --list             ids, names and pitches

To make a new bell, add an entry to BELLS at the bottom.
The random numbers come from each bell's seed, so a bell is the same every time. Changing the seed gives a
sibling: same character, other left/right placement, faint tones and room."""
import argparse, json, os, shutil, subprocess, wave
from concurrent.futures import ProcessPoolExecutor
import numpy as np
from scipy.signal import butter, sosfilt, fftconvolve, resample_poly

SR = 44100          # working rate
OUT_SR = 24000      # what Timer plays
SECONDS = 30        # long enough to die away without a cut
LOUDNESS = 0.1185859  # RMS above 150 Hz, both ears together, loudest two seconds. Every bell is set to this.
HERE = os.path.dirname(os.path.abspath(__file__))

# ---------- the bowls ----------
# One row per tone: pitch relative to the lowest tone, level in dB, level of its partner relative to it in dB,
# distance to the partner in Hz (= wavers per second), ring in seconds to -60 dB, ring of the partner.
# Thin-walled bowl: second tone near 2.86 times the lowest. Thick-walled: near 2.45.
THIN = [(1, 0, -13, 1.3, 28, 26), (2.862, -4, -14, 3.1, 36, 28), (5.41, -14, -8, 2.4, 28, 24), (8.55, -21, -9, 5.2, 19, 15),
        (12.2, -27, -7, 8, 13, 10), (16.2, -33, -7, 10, 8, 6), (20.5, -38, -7, 14, 4, 3)]
THICK = [(1, 0, -12, 1.7, 23, 22), (2.447, -6, -6, .9, 30, 28), (4.29, -13, -9, 1.6, 24, 20), (6.53, -22, -8, 1.1, 15, 13),
         (9.14, -28, -10, 1.9, 11, 8), (12.2, -34, -8, 3, 6, 5), (15.6, -39, -9, 4, 4, 3)]
# Four bowls with the traits of some well-liked bells. Own pitches, own numbers.
DUSK = [(1, 0, -13, 2.1, 35, 33), (2.87, -8, -16, 4.6, 26, 24), (5.42, -26, -12, 6.5, 12, 11), (8.6, -37, -5, 9, 3.5, 3), (12.1, -41, -6, 12, 2, 1.6)]
CEDAR = [(1, 0, -18, 1.6, 24, 26), (2.856, -3, -13, 4.4, 48, 24), (5.43, -6, -6, 4.1, 42, 36), (8.56, -9, -11, 6, 26, 21),
         (12.2, -15, -7, 13, 17, 15), (16.2, -22, -4, 17, 11, 10), (20.4, -26, -8, 21, 4, 3)]
COPPER = [(1, 0, -5, 1.45, 25, 22), (2.44, -3, -3, 2.2, 20, 18), (4.27, -6, -14, 3, 9, 10), (6.5, -13, -5, 1.7, 8, 7),
          (9.13, -14, -9, 2, 6.5, 5), (12.13, -21, -3, 3.6, 5, 4), (15.5, -25, -8, 5, 4, 3)]
LANTERN = [(1, 0, -13, 2.9, 18, 18), (2.465, -5, -2, .5, 39, 36), (4.32, -13, -7, .8, 27, 25), (6.55, -24, -9, .7, 20, 14),
           (9.18, -32, -12, 1, 15, 11), (12.2, -41, -8, 2, 9, 7), (15.5, -43, -6, 1.3, 6, 5), (19.2, -38, -5, 1.6, 4, 3)]


def mod(table, split=1., ring=1., upper=0., pair=0., second=0.):
    """The same bowl with other habits: waver speed (x), ring length (x), level of the upper tones (dB),
    depth of the waver (dB), level of the second tone (dB)."""
    return [(r, a + upper * min(k, 4) / 4 + (second if k == 1 else 0), b + pair, s * split, T * ring, T2 * ring)
            for k, (r, a, b, s, T, T2) in enumerate(table)]


def blend(w):
    """Between a thin bowl (0) and a thick one (1)."""
    return [tuple(x * (1 - w) + y * w for x, y in zip(p, q)) for p, q in zip(THIN, THICK)]


# ---------- the strike ----------
# Level of the mallet's own sound in dB relative to the ring, per band and time window. It comes from recordings of soft
# mallets on low bowls and was then set by hand. It is noise plus a dull thud, and nearly gone after 30 ms.
BAND = ((40, 130), (130, 350), (350, 1200), (1200, 3000), (3000, 9000))   # Hz
EDGE = np.array([0, .004, .01, .02, .035, .06, .1, .17, .3])              # seconds
STRIKE = np.array([[-18, -22, -28, -36, -43, -48, -53, -56],
                   [-7, -14, -27, -29, -31, -33, -36, -40],
                   [-9, -13, -24, -27, -31, -35, -40, -44],
                   [-17, -24, -31, -33, -35, -38, -43, -47],
                   [-30, -33, -36, -40, -46, -50, -56, -60]], float)


def bowl(f0, main, seed, sec=34, small=12, wide=1., bright=0., hit=0., soft=0., up_s=.008, apart=None):
    """One struck bowl, as an array of samples x (left, right).
    f0      lowest tone in Hz
    main    table of tones, see above
    small   number of faint tones in between, which keep it from sounding clean and electronic
    wide    difference between the ears. 0 is mono, 1 normal, 1.5 a lot
    bright  dB added to the upper tones (a third of it on the second tone, all of it from the fourth)
    hit     dB added to the strike
    soft    dB taken off the strike per band upwards, for a softer mallet. Negative is harder
    up_s    seconds in which the tones start. .008 is a normal mallet, .03 a padded one
    apart   phase difference of the lowest tone between the ears in radians, for a very wide low tone"""
    g = np.random.default_rng(seed)
    n = int(sec * SR); t = np.arange(n) / SR; y = np.zeros((n, 2))
    up = .5 - .5 * np.cos(np.pi * np.clip(t / up_s, 0, 1))

    def add(f, db, T, low=False):   # one tone, a little louder and earlier at one ear than at the other
        ph = g.uniform(-.7, .7)
        dl = wide * np.clip(g.normal(0, 2 if low else 5), -9, 9)
        dp = wide * (g.uniform(-1, 1) if low else g.uniform(-1.9, 1.9))
        if low and apart is not None: dp = apart * g.choice([-1, 1]) * g.uniform(.9, 1.1)
        e = 10 ** (db / 20) * np.exp(-6.9 * t / T) * up
        for c, s in ((0, .5), (1, -.5)): y[:, c] += e * 10 ** (s * dl / 20) * np.sin(2 * np.pi * f * t + ph + s * dp)

    for k, (r, a, b, s, T, T2) in enumerate(main):
        add(f0 * r, a + bright * min(k, 3) / 3, T, k == 0)
        add(f0 * r + s, a + bright * min(k, 3) / 3 + b, T2, k == 0)
    add(2 * f0, -46, 12)
    for _ in range(small):
        r = g.uniform(1.9, 14)
        add(f0 * r, g.uniform(-44, -32) - max(0, r - 8), float(np.clip(g.lognormal(.2, 1.1), .3, 14)))

    # the mallet, partly different at each ear
    L = np.sqrt((y[int(.08 * SR):int(.5 * SR)] ** 2).mean())
    m = int(.32 * SR); u = np.arange(m) / SR; mid = (EDGE[1:] + EDGE[:-1]) / 2
    for k, (lo, hi) in enumerate(BAND):
        e = 10 ** (np.interp(u, mid, STRIKE[k] + hit - soft * k) / 20) * np.clip(u / .0015, 0, 1) * np.clip((.32 - u) / .1, 0, 1) * L
        common = g.normal(size=m + 4000)
        for c in (0, 1):
            z = sosfilt(butter(4, [lo, hi], 'band', fs=SR, output='sos'), .75 * common + wide * .65 * g.normal(size=m + 4000))[4000:]
            z /= np.sqrt((z ** 2).mean())
            if k == 0: z = np.sin(2 * np.pi * g.uniform(74, 90) * u + .3) * 1.3   # the dull thud
            y[:m, c] += e * z

    # a small room, different at each ear
    for c in (0, 1):
        q = np.random.default_rng(seed * 7 + (c if wide else 0))
        k = int(.9 * SR)
        h = q.normal(size=k) * np.exp(-6.9 * np.arange(k) / SR / .75)
        h = sosfilt(butter(1, [180, 3000], 'band', fs=SR, output='sos'), h)
        h[:int(.02 * SR)] = 0; h *= .08 / np.sqrt((h ** 2).sum()); h[0] = 1
        for _ in range(5): h[int(q.uniform(.004, .028) * SR)] += q.choice([-1, 1]) * q.uniform(.04, .12)
        y[:, c] = fftconvolve(y[:, c], h)[:n]
    return y


# ---------- bells that are not a single struck bowl ----------
def two_bowls():
    a = bowl(136.1, THIN, 61, bright=3); b = bowl(204.15, blend(.3), 62, bright=1)
    k = int(.9 * SR); return a + .8 * np.vstack([np.zeros((k, 2)), b[:len(b) - k]])


def temple():
    M = [(1, -3, -5, .55, 40, 38), (1.98, -2, -9, .8, 30, 28), (2.52, 0, -6, 1.2, 22, 20), (3.71, -7, -8, .9, 15, 13),
         (5.1, -11, -8, 2.1, 9, 8), (6.9, -17, -7, 2.6, 6, 5), (9.1, -23, -7, 3, 4, 3)]
    return bowl(98, M, 63, small=20, hit=3, soft=1)


def gong():
    """Seventy tones. The higher ones open up after the hit."""
    g = np.random.default_rng(64); n = int(34 * SR); t = np.arange(n) / SR; y = np.zeros((n, 2))
    for i in range(70):
        r = 1 if i == 0 else 1.4 + 11 * g.uniform() ** 1.5
        f = 92 * r; T = np.clip(30 / r ** .75 * g.uniform(.6, 1.3), 2, 30); a = -4 - 2.6 * (r - 1) + g.normal(0, 3) if i else 0
        b = .01 + .09 * (r - 1) * g.uniform(.4, 1); e = 10 ** (a / 20) * np.exp(-6.9 * t / T) * (1 - np.exp(-t / b))
        for c in (0, 1): y[:, c] += e * g.uniform(.5, 1.2) * np.sin(2 * np.pi * f * t + g.uniform(0, 6.28))
    s = bowl(92, THIN, 65, small=0); L = lambda z: np.sqrt((z[:SR] ** 2).mean())
    return y / L(y) + .35 * s / L(s)


def tingsha():
    """Two small thick cymbals, a hair apart in pitch."""
    return bowl(1108.7, [(1, 0, -1, 4.2, 16, 15), (2.51, -15, -3, 7, 7, 6), (4.47, -24, -4, 11, 3, 3)], 66, small=0, hit=-10)


def rubbed():
    """No strike: a mallet circles the rim and lets go after six seconds."""
    n = int(34 * SR); t = np.arange(n) / SR; y = np.zeros((n, 2)); g = np.random.default_rng(67)
    env = np.where(t < 6, .5 - .5 * np.cos(np.pi * np.clip(t / 5, 0, 1)), np.exp(-6.9 * (t - 6) / 22))
    for r, a, s in ((1, 0, 1.6), (2, -26, 3.2), (2.862, -13, 2.1), (5.41, -27, 1.4)):
        for c in (0, 1):   # the waver walks round with the mallet
            p = g.uniform(0, 6.28); turn = .32 * np.cos(2 * np.pi * s * t + c * 1.9 + p) * (np.where(t < 6, 1, .6))
            y[:, c] += 10 ** (a / 20) * env ** (1 + .25 * r) * (1 + turn) * np.sin(2 * np.pi * 196 * r * t + p + c * g.uniform(-.8, .8))
    z = np.random.default_rng(68).normal(size=(n, 2)); z = sosfilt(butter(2, [500, 2500], 'band', fs=SR, output='sos'), z, axis=0)
    y += .006 * z * (np.clip(t / 3, 0, 1) * np.clip((6.2 - t) / .6, 0, 1))[:, None]
    return y


# ---------- the set: id, name, Hz, group, how it is made ----------
C, O, V, F, X = 'Chakras', 'Om', 'Variations', 'Close to favorites', 'Curveballs'
BELLS = [
    ('dusk', 'Dusk', 176, F, lambda: bowl(176, DUSK, 71, hit=9, soft=4, apart=1.75, small=8)),
    ('cedar', 'Cedar', 190, F, lambda: bowl(190, CEDAR, 72, hit=1)),
    ('copper', 'Copper', 293.7, F, lambda: bowl(293.7, COPPER, 73, hit=5, soft=-2)),
    ('lantern', 'Lantern', 311, F, lambda: bowl(311, LANTERN, 74, small=5)),
    ('root', 'Root', 130.8, C, lambda: bowl(130.8, mod(THIN, .8, 1.1), 41, bright=5, soft=.5)),
    ('sacral', 'Sacral', 146.8, C, lambda: bowl(146.8, mod(THIN, 1.15, 1, pair=3), 42, bright=4)),
    ('solar-plexus', 'Solar plexus', 164.8, C, lambda: bowl(164.8, blend(.2), 43, bright=5, hit=1)),
    ('heart', 'Heart', 174.6, C, lambda: bowl(174.6, THIN, 32, bright=3.5)),
    ('throat', 'Throat', 196, C, lambda: bowl(196, blend(.45), 44, bright=3)),
    ('third-eye', 'Third eye', 220, C, lambda: bowl(220, THICK, 33, bright=4)),
    ('crown', 'Crown', 246.9, C, lambda: bowl(246.9, mod(THICK, .8, 1.15, pair=2), 45, bright=2)),
    ('om', 'Om', 136.1, O, lambda: bowl(136.1, THIN, 31, bright=5)),
    ('high-om', 'High Om', 272.2, O, lambda: bowl(272.2, THICK, 34, bright=1)),
    ('om-slow', 'Om, slow', 136.1, V, lambda: bowl(136.1, mod(THIN, .3, 1.5, upper=-5, pair=5), 51, bright=3, soft=1.5)),
    ('om-bright', 'Om, bright', 136.1, V, lambda: bowl(136.1, mod(THIN, 1.7, 1, upper=7, second=3), 52, bright=6, hit=2)),
    ('heart-soft', 'Heart, soft', 174.6, V, lambda: bowl(174.6, mod(THIN, .7, 1.1, upper=-13, second=-5), 53, hit=-3, soft=3, up_s=.03)),
    ('heart-shimmer', 'Heart, shimmer', 174.6, V, lambda: bowl(174.6, mod(THIN, 2.6, 1, upper=4, pair=9), 54, bright=4)),
    ('third-eye-calm', 'Third eye, calm', 220, V, lambda: bowl(220, mod(THICK, .35, 1.4, upper=-7, pair=-6), 55, hit=-2, soft=1)),
    ('third-eye-wide', 'Third eye, wide', 220, V, lambda: bowl(220, mod(THICK, 1.8, 1.1, upper=3, pair=8), 56, wide=1.5, bright=4)),
    ('high-om-soft', 'High Om, soft', 272.2, V, lambda: bowl(272.2, mod(THICK, .6, 1.2, upper=-12, second=-4), 57, hit=-4, soft=3, up_s=.025)),
    ('high-om-glass', 'High Om, glass', 272.2, V, lambda: bowl(272.2, mod(THIN, .5, 1.2, upper=5, pair=3), 58, bright=3, small=4, hit=-2)),
    ('two-bowls', 'Two bowls', 136.1, X, two_bowls),
    ('temple', 'Temple', 98, X, temple),
    ('gong', 'Soft gong', 92, X, gong),
    ('rubbed', 'Rubbed bowl', 196, X, rubbed),
    ('tingsha', 'Tingsha', 1108.7, X, tingsha),
]
QUIETER = {'tingsha': .6}   # so high that it would feel piercing at the same measured loudness


def loudness(x):
    """Loudest two seconds, so bells that start slowly count fairly. Below 150 Hz is left out: small speakers lose it."""
    e = (sosfilt(butter(2, 150, 'high', fs=OUT_SR, output='sos'), x, axis=0) ** 2).mean(1)
    return np.sqrt(max(e[a:a + 2 * OUT_SR].mean() for a in range(0, len(e) - 2 * OUT_SR, OUT_SR // 2)))


def let_go(y):
    """The end of the ring. A bell must die away at a steady pace: a fade that speeds up is heard as a cut (as in
    Timer 1.13). From second 14 on, bells that ring very long fall a little faster, to be 62 dB down after 30 s."""
    db = lambda z: 10 * np.log10((z ** 2).mean() + 1e-12); tenth = OUT_SR // 10
    p = max(range(0, 8 * OUT_SR, tenth), key=lambda a: (y[a:a + tenth] ** 2).sum())      # the loudest moment
    fall = db(y[p + tenth:p + OUT_SR]) - db(y[29 * OUT_SR:31 * OUT_SR])
    t = np.arange(len(y)) / OUT_SR - 14; extra = max(0, 62 - fall) / (16 - 2.5)          # dB per second, eased in over 5 s
    y = y * 10 ** (-extra * np.where(t < 0, 0, np.where(t < 5, t * t / 10, t - 2.5)) / 20)[:, None]
    y = y[:SECONDS * OUT_SR]; k = 3 * OUT_SR
    y[-k:] *= (.5 + .5 * np.cos(np.linspace(0, np.pi, k)))[:, None]
    return y


def render(id):
    """A finished bell: 24 kHz, even loudness, natural end, 16 bit."""
    make = next(b[4] for b in BELLS if b[0] == id)
    y = resample_poly(make()[:(SECONDS + 2) * SR], 80, 147, axis=0)
    y = y * min(LOUDNESS * QUIETER.get(id, 1) / loudness(y[:20 * OUT_SR]), .92 / abs(y).max())
    return np.round(let_go(y) * 32767).astype('<i2')


def describe(p):
    y = p / 32768; m = y.mean(1); r = lambda a: np.sqrt((y[int(a * OUT_SR):int((a + .5) * OUT_SR)] ** 2).mean())
    fall = ' '.join('%4.0f' % (20 * np.log10(r(a) / r(.05))) for a in (2, 6, 12, 18, 24))
    return 'peak %.2f  dB after 2/6/12/18/24 s: %s  ears alike %.2f  lost in mono %.1f dB' % (
        abs(y).max(), fall, np.corrcoef(y[:3 * OUT_SR].T)[0, 1], 10 * np.log10((y ** 2).mean() / (m ** 2).mean()))


if __name__ == '__main__':
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('ids', nargs='*'); ap.add_argument('--out', default='bells-out')
    for o in ('pcm', 'mp3', 'check', 'list'): ap.add_argument('--' + o, action='store_true')
    a = ap.parse_args(); known = [b[0] for b in BELLS]
    if a.list:
        for id, name, hz, group, _ in BELLS: print(id.ljust(16), name.ljust(17), str(hz).rjust(6), 'Hz ', group)
        raise SystemExit
    if bad := [i for i in a.ids if i not in known]: raise SystemExit('unknown bell: %s. See --list' % ', '.join(bad))
    if a.mp3 and not shutil.which('ffmpeg'): raise SystemExit('--mp3 needs ffmpeg')
    ids = a.ids or known; wrong = 0
    if not a.check: os.makedirs(a.out, exist_ok=True)
    with ProcessPoolExecutor(min(4, os.cpu_count() or 1)) as ex:
        for id, p in zip(ids, ex.map(render, ids)):
            if a.check:
                f = os.path.join(HERE, '..', 'timer-app', 'bells', id + '.pcm')
                if not os.path.exists(f): print(id.ljust(16), 'not in Timer'); continue
                s = np.fromfile(f, '<i2').reshape(-1, 2)
                d = int(abs(s.astype(int) - p).max()) if s.shape == p.shape else 99999; wrong += d > 2
                print(id.ljust(16), 'identical' if d == 0 else 'largest difference %d of 32768' % d); continue
            f = os.path.join(a.out, id)
            if a.pcm: p.tofile(f + '.pcm')
            else:
                with wave.open(f + '.wav', 'wb') as w: w.setnchannels(2); w.setsampwidth(2); w.setframerate(OUT_SR); w.writeframes(p.tobytes())
            if a.mp3: subprocess.run(['ffmpeg', '-v', 'error', '-y', '-f', 's16le', '-ar', str(OUT_SR), '-ac', '2', '-i', '-', '-ar', '44100', '-b:a', '160k', f + '.mp3'], input=p.tobytes(), check=True)
            print(id.ljust(16), describe(p))
    if a.check: raise SystemExit('%d bells differ' % wrong if wrong else 0)
    if a.pcm: json.dump([dict(file=i, name=n, hz=h, set=g) for i, n, h, g, _ in BELLS if i in ids], open(os.path.join(a.out, 'bells.json'), 'w'), indent=1)
