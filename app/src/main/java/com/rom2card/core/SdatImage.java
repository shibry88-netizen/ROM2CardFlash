package com.rom2card.core;

import org.brotli.dec.BrotliInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * MIUI / 官改卡刷包里的 {@code system.new.dat.br} + {@code system.transfer.list}
 * 还原成 {@code system.img} 的只读流。
 *
 * <p>transfer.list 记录「哪些块从 new.dat 按顺序取、哪些块留空」，这里把它转成
 * 一个虚拟的 raw 镜像：探测时只读 transfer.list 就能算出镜像大小，不用解压；
 * 真正转换时边解 brotli 边按块顺序吐数据，手机上也只需要输出包本身的空间。
 *
 * <p>全量卡刷包的块区间是升序的（sdat2img 也是按这个顺序生成的）。遇到乱序的
 * 增量包会明确拒绝，而不是输出错位的镜像——错位的 system.img 刷进去必砖。
 */
public final class SdatImage {

    public static final int BLOCK = 4096;

    public static final class Spec {
        public String datPath;        // system.new.dat / system.new.dat.br
        public String listPath;       // system.transfer.list
        public String virtualPath;    // 对上层暴露的 system.img
        public int version;
        public long totalBlocks;
        public long rawSize;
        public long[] startBlock = new long[0];
        public long[] blockCount = new long[0];
        public long[] dataOffset = new long[0];
        /** 块区间是否升序；false 表示这份 transfer.list 不能顺序还原。 */
        public boolean sequential = true;
        /** 无法顺序还原时的原因（给用户看）。 */
        public String problem = "";
    }

    private SdatImage() {
    }

    // ------------------------------------------------------------------ 解析

    public static Spec readSpec(InputSource src, String datPath, String listPath, String virtual)
            throws IOException {
        Spec s = new Spec();
        s.datPath = datPath;
        s.listPath = listPath;
        s.virtualPath = virtual;

        List<long[]> ranges = new ArrayList<>();   // start, count, dataOffset 依次
        long dataBytes = 0;
        long maxBlock = 0;

        InputStream in = src.open(listPath);
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "US-ASCII"), 1 << 16);
            String l0 = br.readLine();
            String l1 = br.readLine();
            if (l0 == null || l1 == null) {
                s.problem = "transfer.list 内容为空";
                s.sequential = false;
                return s;
            }
            s.version = parseInt(l0.trim(), -1);
            s.totalBlocks = parseLong(l1.trim(), 0);

            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                // 命令 + 逗号分隔的 rangeset：new 28,0,32768,32768,32770,...
                int sp = line.indexOf(' ');
                if (sp < 0) continue;
                String op = line.substring(0, sp).toLowerCase(Locale.ROOT);
                String[] toks = line.substring(sp + 1).trim().split("[,\\s]+");
                if (toks.length < 3) continue;
                int n;
                try {
                    n = Integer.parseInt(toks[0]);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (n < 2 || n % 2 != 0 || toks.length < n + 1) continue;
                int pairs = n / 2;
                for (int i = 0; i < pairs; i++) {
                    long start;
                    long count;
                    try {
                        start = Long.parseLong(toks[1 + i * 2]);
                        count = Long.parseLong(toks[2 + i * 2]);
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    if (start < 0 || count <= 0) continue;
                    if (start + count > maxBlock) maxBlock = start + count;
                    // 只有 new 才消耗 new.dat 的字节；erase / zero 是留空
                    if ("new".equals(op)) {
                        ranges.add(new long[]{start, count, dataBytes});
                        dataBytes += count * BLOCK;
                    }
                }
            }
        } finally {
            try {
                in.close();
            } catch (IOException ignore) {
                // ignore
            }
        }

        if (s.totalBlocks < maxBlock) s.totalBlocks = maxBlock;
        if (s.totalBlocks <= 0) {
            s.problem = "transfer.list 没有有效的块范围";
            s.sequential = false;
            s.rawSize = 0;
            return s;
        }
        s.rawSize = s.totalBlocks * BLOCK;

        // 按输出块顺序排：同一 start 的重复区间意味着增量覆盖，标记为不可顺序还原
        java.util.Collections.sort(ranges, new java.util.Comparator<long[]>() {
            @Override
            public int compare(long[] a, long[] b) {
                return Long.compare(a[0], b[0]);
            }
        });
        List<long[]> merged = new ArrayList<>(ranges.size());
        boolean overlap = false;
        for (long[] r : ranges) {
            if (!merged.isEmpty()) {
                long[] prev = merged.get(merged.size() - 1);
                if (r[0] < prev[0] + prev[1]) overlap = true;
            }
            merged.add(r);
        }

        boolean ordered = !overlap;
        long expect = 0;
        for (long[] r : merged) {
            if (r[2] != expect) {
                ordered = false;
                break;
            }
            expect += r[1] * BLOCK;
        }
        // 覆盖写会让 dat 偏移与块顺序错开：这类包先在电脑上转成 img 更稳妥
        s.sequential = ordered;
        if (!ordered) {
            s.problem = overlap
                    ? "transfer.list 存在重叠/乱序块（增量包），无法在手机上顺序还原"
                    : "transfer.list 的块区间不是按顺序排列，无法在手机上顺序还原";
        }

        s.startBlock = new long[merged.size()];
        s.blockCount = new long[merged.size()];
        s.dataOffset = new long[merged.size()];
        for (int i = 0; i < merged.size(); i++) {
            long[] r = merged.get(i);
            s.startBlock[i] = r[0];
            s.blockCount[i] = r[1];
            s.dataOffset[i] = r[2];
        }
        return s;
    }

    // -------------------------------------------------------------------- 流

    public static InputStream open(InputSource src, Spec spec) throws IOException {
        if (!spec.sequential) {
            throw new IOException("无法还原 " + spec.virtualPath + "：" + spec.problem);
        }
        InputStream raw = new BufferedInputStream(src.open(spec.datPath), 1 << 20);
        InputStream dat;
        String lower = spec.datPath.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".br")) {
            dat = new BrotliInputStream(raw);
            dat = new BufferedInputStream(dat, 1 << 20);
        } else {
            dat = raw;
        }
        return new SdatInputStream(spec, dat);
    }

    /** 按块顺序输出：区间之间补零，区间之内从 new.dat 顺序读。 */
    private static final class SdatInputStream extends InputStream {
        private final Spec spec;
        private final InputStream dat;
        private final byte[] zeros = new byte[64 * 1024];
        private int idx;              // 下一个尚未完成的区间
        private long pos;             // 已输出字节
        private final long total;

        SdatInputStream(Spec spec, InputStream dat) {
            this.spec = spec;
            this.dat = dat;
            this.total = spec.rawSize;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (pos >= total) return -1;
            int want = (int) Math.min(len, total - pos);
            int done = 0;
            while (done < want) {
                // 跳过已经写过的区间
                while (idx < spec.startBlock.length) {
                    long end = (spec.startBlock[idx] + spec.blockCount[idx]) * BLOCK;
                    if (pos < end) break;
                    idx++;
                }
                if (idx < spec.startBlock.length) {
                    long start = spec.startBlock[idx] * BLOCK;
                    long end = (spec.startBlock[idx] + spec.blockCount[idx]) * BLOCK;
                    if (pos < start) {
                        int n = (int) Math.min(want - done, start - pos);
                        System.arraycopy(zeros, 0, b, off + done, n);
                        pos += n;
                        done += n;
                        continue;
                    }
                    int n = (int) Math.min(want - done, end - pos);
                    int r = dat.read(b, off + done, n);
                    if (r < 0) {
                        throw new EOFException("new.dat 数据提前结束（transfer.list 与 dat 不匹配）");
                    }
                    pos += r;
                    done += r;
                    continue;
                }
                // 尾部全零
                int n = want - done;
                int chunk = Math.min(n, zeros.length);
                System.arraycopy(zeros, 0, b, off + done, chunk);
                pos += chunk;
                done += chunk;
            }
            return done;
        }

        @Override
        public long skip(long n) throws IOException {
            long done = 0;
            byte[] buf = new byte[8192];
            while (done < n) {
                int r = read(buf, 0, (int) Math.min(buf.length, n - done));
                if (r < 0) break;
                done += r;
            }
            return done;
        }

        @Override
        public int available() {
            long left = total - pos;
            return left <= 0 ? 0 : (int) Math.min(left, Integer.MAX_VALUE);
        }

        @Override
        public void close() throws IOException {
            dat.close();
        }
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return def;
        }
    }

    private static long parseLong(String s, long def) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return def;
        }
    }
}
