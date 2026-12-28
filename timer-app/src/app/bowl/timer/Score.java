package app.bowl.timer;

/**
 * Works out what to play at every moment of a sit: quiet lead-in, bells on the interval, near-silence between. No Android here, so it can be tested alone.
 * All sound is stereo, left and right in turn. Every count of time is in frames, one frame being one sample for each side.
 */
final class Score {
    static final int RATE = 24000;
    final long per;                 // in frames
    private long lateBell = -1, lateAt;   // a bell that was missed while the app was stopped, and when it rings instead
    private long lead, end;         // end = -1 when the sit has no ending
    final int rounds;
    private final short[] bell, between;

    Score(double waitSec, int minutes, int rounds, short[] bell, short[] between) {
        this.lead = Math.round(waitSec * RATE);
        this.per = minutes * 60L * RATE;
        this.rounds = rounds;
        this.bell = bell;
        this.between = between;
        this.end = rounds > 0 ? lead + rounds * per + bell.length / 2 + RATE / 2 : -1;
    }

    /**
     * Makes a bell ring for about the given seconds, counted from its loudest moment if it swells in or strikes again later. 0 leaves it whole.
     * It fades at one steady pace, the way a smaller bowl would, and goes on at that pace until nothing is left.
     * Listening showed that a bell seems gone a couple of seconds before it is FAINT dB down, so that point lies a quarter of the time later.
     * A fade that speeds up, or one that has to reach silence at a set moment, is heard as a cut.
     */
    static short[] shorten(short[] b, int seconds) {
        if (seconds <= 0) return b;
        int slice = RATE / 10, peak = 0, all = b.length / 2;
        double most = 0;
        for (int i = 0; i + slice <= all; i += slice) {
            double e = power(b, i, i + slice);
            if (e > most) { most = e; peak = i; }
        }
        int from = peak > RATE / 2 ? peak : 0, mark = (int) ((seconds * 1.25 + .5) * RATE);
        if (from + mark >= all) return b;
        // How fast the bell fades by itself, up to that point but not into the fade at the end of its file. The rest is added.
        int look = Math.min(mark, all - from - 4 * RATE);
        double own = 10 * Math.log10(power(b, from + RATE / 10, from + RATE) / Math.max(1e-3, power(b, from + look - RATE / 2, from + look + RATE / 2))) / look;
        double pace = Math.max(0, FAINT / mark - Math.max(0, own));      // dB a frame
        int ease = mark / 5, end = Math.min(all, from + mark * 3 / 2), last = (end - from) / 5;
        short[] s = java.util.Arrays.copyOf(b, 2 * end);
        for (int i = from; i < end; i++) {
            int t = i - from, left = end - i;
            double down = pace * (t < ease ? (double) t * t / (2 * ease) : t - ease / 2.0);
            double gain = Math.pow(10, -down / 20) * (left > last ? 1 : .5 - .5 * Math.cos(Math.PI * left / last));
            s[2 * i] = (short) Math.round(s[2 * i] * gain);
            s[2 * i + 1] = (short) Math.round(s[2 * i + 1] * gain);
        }
        return s;
    }

    /** Below the strike, in dB. */
    private static final double FAINT = 45;

    private static double power(short[] b, int from, int to) {
        double e = 0;
        for (int k = 2 * from; k < 2 * to; k++) e += (double) b[k] * b[k];
        return e / (to - from);
    }

    long lead() { return lead; }
    long end() { return end; }

    /** Shortens the quiet lead-in. Only for sound that has not been handed out yet. */
    void hurry(long frames) { lead -= frames; if (end >= 0) end -= frames; }

    /** Rings bell number k at the given frame instead of on time. */
    void ringLate(long k, long at) {
        lateBell = k;
        lateAt = at;
        if (end >= 0 && k == rounds) end = Math.max(end, at + bell.length / 2 + RATE / 2);
    }

    /** Fills the first n frames of out with the sound that starts at frame number at. */
    void fill(long at, short[] out, int n) {
        for (int i = 0; i < n; i++) {
            long f = at + i;
            // 42 Hz at about -63 dB: not audible, but it keeps the speaker or Bluetooth link awake
            double tone = 31 * Math.sin(2 * Math.PI * (f % 576) / 576);
            double left = tone, right = tone;
            long s = f - lead;
            if (s >= 0) {
                long k = s / per, off = s - k * per;
                if (rounds == 0 || k <= rounds) {
                    short[] b = rounds > 1 && k > 0 && k < rounds ? between : bell;
                    if (k == lateBell) off = f - lateAt;
                    if (off >= 0 && off < b.length / 2) { left += b[2 * (int) off]; right += b[2 * (int) off + 1]; }
                }
            }
            out[2 * i] = clip(left);
            out[2 * i + 1] = clip(right);
        }
    }

    private static short clip(double v) { return (short) Math.max(-32768, Math.min(32767, Math.round(v))); }
}
