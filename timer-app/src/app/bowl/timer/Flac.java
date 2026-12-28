package app.bowl.timer;

import java.io.IOException;

/**
 * Unpacks a FLAC file to exactly the samples that went in. Written out here rather than left to the phone's own decoder, which runs as a
 * separate service that can be busy or gone just when a sit has to be brought back. Reads 16-bit files with one or two channels, and checks every block.
 */
final class Flac {
    private final byte[] d;
    private int at;            // next byte
    private long bits;         // read ahead, the last `have` bits count
    private int have;

    private Flac(byte[] d) { this.d = d; }

    /** Returns left and right in turn. A file with one channel goes to both sides. */
    static short[] stereo(byte[] file) throws IOException {
        try { return new Flac(file).all(); }
        catch (ArrayIndexOutOfBoundsException e) { throw new IOException("cut short", e); }
    }

    private int get(int n) {          // up to 32 bits
        if (n == 0) return 0;
        while (have < n) { bits = bits << 8 | d[at++] & 255; have += 8; }
        have -= n;
        return (int) (bits >>> have & (1L << n) - 1);
    }

    private int signed(int n) { return n == 0 ? 0 : get(n) << 32 - n >> 32 - n; }

    private int zeros() {
        int n = 0;
        while (true) {
            if (have == 0) { bits = d[at++] & 255; have = 8; }
            long left = bits & (1L << have) - 1;
            if (left == 0) { n += have; have = 0; continue; }
            int z = Long.numberOfLeadingZeros(left) - (64 - have);
            have -= z + 1;
            return n + z;
        }
    }

    private static void need(boolean ok, String what) throws IOException { if (!ok) throw new IOException("bad flac: " + what); }

    private short[] all() throws IOException {
        need(get(32) == 0x664C6143, "start");
        int channels = 0, total = 0;
        boolean last;
        do {
            last = get(1) == 1;
            int type = get(7), size = get(24), next = at - have / 8 + size;
            if (type == 0) {
                get(32); get(24); get(24);                 // block and frame sizes
                need(get(20) == Score.RATE, "rate");
                channels = get(3) + 1;
                need(get(5) + 1 == 16 && channels <= 2, "format");
                need(get(4) == 0, "length");
                total = get(32);
            }
            at = next; have = 0;
        } while (!last);
        need(total > 0 && total < Score.RATE * 600, "length");
        short[] out = new short[total * 2];
        int[][] c = new int[2][65536];
        for (int done = 0; done < total; ) {
            int from = at;
            need(get(15) == 0x7FFC, "block");
            get(1);
            int size = get(4), rate = get(4), mode = get(4);
            get(4);
            int lead = Integer.numberOfLeadingZeros(~(get(8) << 24));      // the block's number, in as many bytes as it takes
            for (int i = 1; i < lead; i++) get(8);
            size = size == 1 ? 192 : size < 6 ? 576 << size - 2 : size == 6 ? get(8) + 1 : size == 7 ? get(16) + 1 : 256 << size - 8;
            if (rate == 12) get(8); else if (rate > 12) get(16);
            get(8);
            need(mode < 2 && mode == channels - 1 || channels == 2 && mode >= 8 && mode <= 10, "channels");
            need(size <= total - done, "length");
            for (int k = 0; k < channels; k++) part(c[k], size, mode == 8 && k == 1 || mode == 9 && k == 0 || mode == 10 && k == 1 ? 17 : 16);
            have = 0;                                       // blocks end on a whole byte
            int end = at, sum = get(16), crc = 0;
            for (int i = from; i < end; i++) crc = crc << 8 & 0xFFFF ^ CRC[crc >> 8 ^ d[i] & 255];
            need(crc == sum, "checksum");
            for (int i = 0; i < size; i++) {
                int a = c[0][i], b = channels == 2 ? c[1][i] : a;
                if (mode == 8) b = a - b;
                else if (mode == 9) a += b;
                else if (mode == 10) { int m = a * 2 | b & 1; a = m + b >> 1; b = m - b >> 1; }
                out[2 * (done + i)] = (short) a;
                out[2 * (done + i) + 1] = (short) b;
            }
            done += size;
        }
        return out;
    }

    /** One channel of one block: a forecast from the samples before, plus what the forecast missed. */
    private void part(int[] x, int n, int depth) throws IOException {
        get(1);
        int type = get(6), spare = 0;
        if (get(1) == 1) { spare = zeros() + 1; depth -= spare; }
        if (type == 0) { int v = signed(depth); for (int i = 0; i < n; i++) x[i] = v; }
        else if (type == 1) for (int i = 0; i < n; i++) x[i] = signed(depth);
        else {
            int order = type >= 32 ? type - 31 : type - 8, shift = 0;
            need(type >= 32 || order >= 0 && order <= 4, "kind");
            for (int i = 0; i < order; i++) x[i] = signed(depth);
            int[] w;
            if (type >= 32) {
                int fine = get(4) + 1;
                shift = signed(5);
                need(shift >= 0, "shift");
                w = new int[order];
                for (int i = 0; i < order; i++) w[i] = signed(fine);
            } else w = FIXED[order];
            rest(x, n, order);
            for (int i = order; i < n; i++) {
                long p = 0;
                for (int k = 0; k < order; k++) p += (long) w[k] * x[i - 1 - k];
                x[i] += (int) (p >> shift);
            }
        }
        if (spare > 0) for (int i = 0; i < n; i++) x[i] <<= spare;
    }

    private void rest(int[] x, int n, int order) throws IOException {
        int kind = get(2), parts = get(4), i = order;
        need(kind < 2, "rest");
        int wide = 4 + kind;
        for (int k = 1; k <= 1 << parts; k++) {
            int r = get(wide), to = (n >> parts) * k;
            if (r == (1 << wide) - 1) { int raw = get(5); for (; i < to; i++) x[i] = signed(raw); }
            else for (; i < to; i++) { int v = zeros() << r | get(r); x[i] = v >>> 1 ^ -(v & 1); }
        }
    }

    private static final int[][] FIXED = {{}, {1}, {2, -1}, {3, -3, 1}, {4, -6, 4, -1}};
    private static final int[] CRC = new int[256];
    static {
        for (int i = 0; i < 256; i++) { int c = i << 8; for (int k = 0; k < 8; k++) c = (c << 1 ^ ((c & 0x8000) != 0 ? 0x8005 : 0)) & 0xFFFF; CRC[i] = c; }
    }
}
