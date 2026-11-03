package com.claybird.driveshelf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads duration and chapters out of an MP4/M4A/M4B using only a few ranged reads, so it works
 * over HTTP without downloading the file. Plain Java with no Android types so it can be tested
 * on a desktop JVM.
 *
 * Chapters come from the Nero "chpl" atom if present, otherwise from a QuickTime chapter track
 * (a text track referenced by the audio track's tref/chap).
 */
public final class Mp4Meta {
    public interface Reader {
        /** Returns up to {@code length} bytes starting at {@code offset} (fewer only at end of file). */
        byte[] read(long offset, int length) throws IOException;

        long size();
    }

    public static final class Chapter {
        public final long startMs;
        public final String title;

        public Chapter(long startMs, String title) {
            this.startMs = startMs;
            this.title = title;
        }
    }

    public static final class Result {
        public long durationMs = -1;
        public List<Chapter> chapters = new ArrayList<>();
    }

    private static final int MAX_MOOV = 48 * 1024 * 1024;

    private Mp4Meta() {}

    public static Result parse(Reader r) throws IOException {
        return parse(r, true);
    }

    /** {@code allowChpl=false} forces the QuickTime-track path (used by tests). */
    public static Result parse(Reader r, boolean allowChpl) throws IOException {
        Result res = new Result();
        long size = r.size();
        long pos = 0;
        for (int i = 0; i < 256 && pos + 8 <= size; i++) {
            byte[] h = r.read(pos, 16);
            if (h.length < 8) break;
            long boxSize = u32(h, 0);
            String type = new String(h, 4, 4, StandardCharsets.ISO_8859_1);
            long header = 8;
            if (boxSize == 1) {
                if (h.length < 16) break;
                boxSize = u64(h, 8);
                header = 16;
            } else if (boxSize == 0) {
                boxSize = size - pos;
            }
            if (boxSize < header) break;
            if (type.equals("moov")) {
                long payload = boxSize - header;
                if (payload > MAX_MOOV) throw new IOException("moov too large");
                byte[] moov = r.read(pos + header, (int) payload);
                parseMoov(r, moov, res, allowChpl);
                return res;
            }
            pos += boxSize;
        }
        return res;
    }

    private static void parseMoov(Reader r, byte[] b, Result res, boolean allowChpl) throws IOException {
        List<int[]> traks = new ArrayList<>();
        int[] udta = null;
        long movieTimescale = 0;
        for (int[] bx : children(b, 0, b.length)) {
            String t = type(b, bx[0]);
            int p = bx[0] + bx[2];
            int e = bx[0] + bx[1];
            switch (t) {
                case "mvhd": {
                    int ver = b[p] & 0xff;
                    long ts, dur;
                    if (ver == 1) {
                        ts = u32(b, p + 20);
                        dur = u64(b, p + 24);
                    } else {
                        ts = u32(b, p + 12);
                        dur = u32(b, p + 16);
                    }
                    movieTimescale = ts;
                    if (ts > 0) res.durationMs = dur * 1000L / ts;
                    break;
                }
                case "trak":
                    traks.add(new int[]{p, e});
                    break;
                case "udta":
                    udta = new int[]{p, e};
                    break;
                default:
                    break;
            }
        }

        if (allowChpl && udta != null) {
            for (int[] bx : children(b, udta[0], udta[1])) {
                if (type(b, bx[0]).equals("chpl")) {
                    parseChpl(b, bx[0] + bx[2], bx[0] + bx[1], res);
                }
            }
            if (!res.chapters.isEmpty()) return;
        }
        parseQuickTimeChapters(r, b, traks, res);
    }

    /** Nero chapters: version/flags, (4 reserved if version 1), count, then {u64 start in 100ns, u8 len, utf8}. */
    private static void parseChpl(byte[] b, int p, int end, Result res) {
        try {
            int ver = b[p] & 0xff;
            p += 4;
            if (ver == 1) p += 4;
            int count = b[p++] & 0xff;
            for (int i = 0; i < count && p + 9 <= end; i++) {
                long start100ns = u64(b, p);
                p += 8;
                int len = b[p++] & 0xff;
                if (p + len > end) break;
                String title = new String(b, p, len, StandardCharsets.UTF_8);
                p += len;
                res.chapters.add(new Chapter(start100ns / 10_000L, title));
            }
        } catch (RuntimeException ignored) {
            res.chapters.clear();
        }
    }

    private static void parseQuickTimeChapters(Reader r, byte[] b, List<int[]> traks, Result res) throws IOException {
        // Which track id do the audio tracks point at with tref/chap?
        long chapterTrackId = -1;
        for (int[] tk : traks) {
            for (int[] bx : children(b, tk[0], tk[1])) {
                if (!type(b, bx[0]).equals("tref")) continue;
                for (int[] c : children(b, bx[0] + bx[2], bx[0] + bx[1])) {
                    if (type(b, c[0]).equals("chap") && c[1] - c[2] >= 4) {
                        chapterTrackId = u32(b, c[0] + c[2]);
                    }
                }
            }
        }
        if (chapterTrackId < 0) return;

        for (int[] tk : traks) {
            long id = -1;
            int[] mdia = null;
            for (int[] bx : children(b, tk[0], tk[1])) {
                String t = type(b, bx[0]);
                int p = bx[0] + bx[2];
                if (t.equals("tkhd")) {
                    id = (b[p] & 0xff) == 1 ? u32(b, p + 20) : u32(b, p + 12);
                } else if (t.equals("mdia")) {
                    mdia = new int[]{p, bx[0] + bx[1]};
                }
            }
            if (id != chapterTrackId || mdia == null) continue;
            readTextTrack(r, b, mdia, res);
            return;
        }
    }

    private static void readTextTrack(Reader r, byte[] b, int[] mdia, Result res) throws IOException {
        long timescale = 0;
        int[] stbl = null;
        for (int[] bx : children(b, mdia[0], mdia[1])) {
            String t = type(b, bx[0]);
            int p = bx[0] + bx[2];
            if (t.equals("mdhd")) {
                timescale = (b[p] & 0xff) == 1 ? u32(b, p + 20) : u32(b, p + 12);
            } else if (t.equals("minf")) {
                for (int[] m : children(b, p, bx[0] + bx[1])) {
                    if (type(b, m[0]).equals("stbl")) stbl = new int[]{m[0] + m[2], m[0] + m[1]};
                }
            }
        }
        if (timescale <= 0 || stbl == null) return;

        int[] stts = null, stsz = null, stsc = null, stco = null;
        boolean co64 = false;
        for (int[] bx : children(b, stbl[0], stbl[1])) {
            int[] span = new int[]{bx[0] + bx[2], bx[0] + bx[1]};
            switch (type(b, bx[0])) {
                case "stts": stts = span; break;
                case "stsz": stsz = span; break;
                case "stsc": stsc = span; break;
                case "stco": stco = span; break;
                case "co64": stco = span; co64 = true; break;
                default: break;
            }
        }
        if (stts == null || stsz == null || stsc == null || stco == null) return;

        // Sample start times from stts.
        int sttsCount = (int) u32(b, stts[0] + 4);
        List<Long> starts = new ArrayList<>();
        long t = 0;
        for (int i = 0; i < sttsCount; i++) {
            long cnt = u32(b, stts[0] + 8 + i * 8);
            long delta = u32(b, stts[0] + 12 + i * 8);
            for (long k = 0; k < cnt && starts.size() < 5000; k++) {
                starts.add(t * 1000L / timescale);
                t += delta;
            }
        }
        int n = starts.size();

        // Sample sizes.
        long fixed = u32(b, stsz[0] + 4);
        long[] sizes = new long[n];
        for (int i = 0; i < n; i++) sizes[i] = fixed != 0 ? fixed : u32(b, stsz[0] + 12 + i * 4);

        // Chunk offsets.
        int chunkCount = (int) u32(b, stco[0] + 4);
        long[] chunkOff = new long[chunkCount];
        for (int i = 0; i < chunkCount; i++) {
            chunkOff[i] = co64 ? u64(b, stco[0] + 8 + i * 8) : u32(b, stco[0] + 8 + i * 4);
        }

        // Sample-to-chunk: expand to a file offset per sample.
        int stscCount = (int) u32(b, stsc[0] + 4);
        long[] offsets = new long[n];
        int sample = 0;
        for (int e = 0; e < stscCount && sample < n; e++) {
            long firstChunk = u32(b, stsc[0] + 8 + e * 12);
            long perChunk = u32(b, stsc[0] + 12 + e * 12);
            long nextFirst = e + 1 < stscCount ? u32(b, stsc[0] + 8 + (e + 1) * 12) : chunkCount + 1;
            for (long c = firstChunk; c < nextFirst && sample < n; c++) {
                long off = chunkOff[(int) c - 1];
                for (long k = 0; k < perChunk && sample < n; k++) {
                    offsets[sample] = off;
                    off += sizes[sample];
                    sample++;
                }
            }
        }
        if (sample < n) n = sample;
        if (n == 0) return;

        // Text samples are tiny and normally contiguous; read the whole span in one request.
        long lo = Long.MAX_VALUE, hi = 0;
        for (int i = 0; i < n; i++) {
            lo = Math.min(lo, offsets[i]);
            hi = Math.max(hi, offsets[i] + sizes[i]);
        }
        byte[] blob = null;
        if (hi - lo <= 4 * 1024 * 1024) blob = r.read(lo, (int) (hi - lo));

        for (int i = 0; i < n; i++) {
            byte[] s;
            if (blob != null) {
                int from = (int) (offsets[i] - lo);
                int len = (int) sizes[i];
                if (from < 0 || from + len > blob.length) continue;
                s = new byte[len];
                System.arraycopy(blob, from, s, 0, len);
            } else {
                s = r.read(offsets[i], (int) sizes[i]);
            }
            if (s.length < 2) continue;
            int len = ((s[0] & 0xff) << 8) | (s[1] & 0xff);
            if (len > s.length - 2) len = s.length - 2;
            String title = new String(s, 2, len, StandardCharsets.UTF_8);
            res.chapters.add(new Chapter(starts.get(i), title));
        }
    }

    // ---- box helpers ----

    /** Returns {offset, size, headerSize} for each child box within [from, to). */
    private static List<int[]> children(byte[] b, int from, int to) {
        List<int[]> out = new ArrayList<>();
        int p = from;
        while (p + 8 <= to) {
            long size = u32(b, p);
            int header = 8;
            if (size == 1) {
                if (p + 16 > to) break;
                size = u64(b, p + 8);
                header = 16;
            } else if (size == 0) {
                size = to - p;
            }
            if (size < header || p + size > to) break;
            out.add(new int[]{p, (int) size, header});
            p += (int) size;
        }
        return out;
    }

    private static String type(byte[] b, int boxOffset) {
        return new String(b, boxOffset + 4, 4, StandardCharsets.ISO_8859_1);
    }

    private static long u32(byte[] b, int o) {
        return ((b[o] & 0xffL) << 24) | ((b[o + 1] & 0xffL) << 16) | ((b[o + 2] & 0xffL) << 8) | (b[o + 3] & 0xffL);
    }

    private static long u64(byte[] b, int o) {
        return (u32(b, o) << 32) | u32(b, o + 4);
    }
}
