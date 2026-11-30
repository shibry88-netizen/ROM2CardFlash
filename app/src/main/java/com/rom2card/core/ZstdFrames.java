package com.rom2card.core;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 只读 zstd 帧结构的快速扫描器：不解压数据，直接算出解压后的总字节数。
 *
 * 真实故障：8.3GB 线刷包的 super.img.zst 有 4GB+，旧版 probe 要完整解压一遍才知道大小，
 * 手机上纯 Java 解码跑几分钟，界面还停在"解压中…"不动，用户只能强杀。
 *
 * zstd 的每个帧头里都有 Frame_Content_Size（单帧压缩的标准输出必然有），
 * 读完帧头再用 skip 跳过该帧的 block 数据即可，4GB 文件通常 1 秒内扫完。
 * 帧头没写 content size（流式压缩）时返回 -1，调用方回退到完整解压。
 */
public final class ZstdFrames {

    private static final int MAGIC = 0xfd2fb528;
    private static final int SKIP_MAGIC_MIN = 0x184d2a50;
    private static final int SKIP_MAGIC_MAX = 0x184d2a5f;

    private ZstdFrames() {
    }

    /** 扫描输入源里的 zstd 流，返回解压后总字节数；无法确定时返回 -1。 */
    public static long uncompressedSize(InputSource src, String path) {
        InputStream in = null;
        try {
            in = new BufferedInputStream(src.open(path), 1 << 20);
            return scan(in);
        } catch (Exception e) {
            return -1;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignore) {
                    // ignore
                }
            }
        }
    }

    /** 从流当前位置开始扫描一个或多个 zstd 帧。 */
    static long scan(InputStream in) throws IOException {
        long total = 0;
        byte[] b4 = new byte[4];
        int frames = 0;
        while (true) {
            int n = readFully(in, b4, 4);
            if (n == 0) return frames == 0 ? -1 : total;
            if (n < 4) return -1;
            int magic = le32(b4, 0);
            if (magic == MAGIC) {
                long sz = scanFrame(in);
                if (sz < 0) return -1;
                total += sz;
                frames++;
            } else if (magic >= SKIP_MAGIC_MIN && magic <= SKIP_MAGIC_MAX) {
                if (readFully(in, b4, 4) < 4) return -1;
                long len = le32(b4, 0) & 0xffffffffL;
                skipExact(in, len);
            } else {
                return -1;
            }
        }
    }

    /** 解析一个帧的头部并跳过其全部数据，返回该帧解压后大小。 */
    private static long scanFrame(InputStream in) throws IOException {
        int d = in.read();
        if (d < 0) return -1;
        int fcsFlag = (d >> 6) & 3;
        boolean single = ((d >> 5) & 1) != 0;
        boolean checksum = ((d >> 2) & 1) != 0;
        int dictFlag = d & 3;

        // Window_Descriptor 只在非单段帧出现
        if (!single && in.read() < 0) return -1;

        int dictSize = dictFlag == 0 ? 0 : (dictFlag == 1 ? 1 : (dictFlag == 2 ? 2 : 4));
        if (dictSize > 0 && !skipExact(in, dictSize)) return -1;

        long fcs;
        if (fcsFlag == 0) {
            if (!single) return -1;           // 未写 content size，无法静态得知
            int v = in.read();
            if (v < 0) return -1;
            fcs = v;
        } else if (fcsFlag == 1) {
            byte[] t = new byte[2];
            if (readFully(in, t, 2) < 2) return -1;
            fcs = (le16(t, 0) & 0xffffL) + 256;
        } else if (fcsFlag == 2) {
            byte[] t = new byte[4];
            if (readFully(in, t, 4) < 4) return -1;
            fcs = le32(t, 0) & 0xffffffffL;
        } else {
            byte[] t = new byte[8];
            if (readFully(in, t, 8) < 8) return -1;
            fcs = le64(t, 0);
        }
        if (fcs < 0) return -1;

        byte[] bh = new byte[3];
        while (true) {
            if (readFully(in, bh, 3) < 3) return -1;
            int h = (bh[0] & 0xff) | ((bh[1] & 0xff) << 8) | ((bh[2] & 0xff) << 16);
            boolean last = (h & 1) != 0;
            int type = (h >> 1) & 3;
            long size = (h >>> 3) & 0x1fffffL;
            if (type == 3) return -1;                       // reserved
            long skip = type == 1 ? 1 : size;               // RLE 块只占 1 字节
            if (!skipExact(in, skip)) return -1;
            if (last) break;
        }
        if (checksum && !skipExact(in, 4)) return -1;
        return fcs;
    }

    /** 跳过 n 字节；返回 false 表示流提前结束。 */
    private static boolean skipExact(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s > 0) {
                n -= s;
                continue;
            }
            if (in.read() < 0) return false;
            n--;
        }
        return true;
    }

    private static int readFully(InputStream in, byte[] b, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static int le16(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16) | ((b[off + 3] & 0xff) << 24);
    }

    private static long le64(byte[] b, int off) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[off + i] & 0xffL);
        return v;
    }
}
