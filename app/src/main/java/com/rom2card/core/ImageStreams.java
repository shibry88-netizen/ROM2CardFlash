package com.rom2card.core;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

import io.airlift.compress.zstd.ZstdInputStream;

/**
 * 统一的镜像打开入口：按魔数自动解压 zstd / gzip，再把 Android sparse 镜像展开为 raw。
 *
 * 官改线刷包里 super 分区常以 super.img.zst 形式给出（解压后 4GB+），
 * 直接按字节写进分区会得到一堆压缩数据，必须解压后才能刷。
 */
public final class ImageStreams {

    /** 镜像探测结果。 */
    public static final class Probe {
        public boolean compressed;
        public boolean sparse;
        /** 解压并展开 sparse 后的字节数；-1 表示未知（需实际读取才能确定）。 */
        public long rawSize = -1;
    }

    private static final int ZSTD_MAGIC = 0xfd2fb528;
    private static final int GZIP_MAGIC = 0x00008b1f;
    private static final int SPARSE_MAGIC = 0xed26ff3a;

    private ImageStreams() {
    }

    /** 文件名看起来是压缩镜像（.zst / .gz / .xz / .lz4）。 */
    public static boolean compressedName(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        return p.endsWith(".zst") || p.endsWith(".gz") || p.endsWith(".xz") || p.endsWith(".lz4");
    }

    /** 不支持的压缩格式（xz / lz4），转换时应明确跳过而不是把压缩数据写进分区。 */
    public static boolean unsupportedCompression(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        return p.endsWith(".xz") || p.endsWith(".lz4");
    }

    /** 打开镜像：解压 + sparse 展开。调用方负责 close。 */
    public static InputStream open(InputSource src, String path) throws IOException {
        InputStream raw = new BufferedInputStream(src.open(path), 256 * 1024);
        try {
            InputStream dec = decompress(raw, path);
            return SparseToRawInputStream.wrap(dec);
        } catch (IOException e) {
            closeQuietly(raw);
            throw e;
        } catch (RuntimeException | LinkageError e) {
            closeQuietly(raw);
            throw new IOException("解压镜像失败: " + path + " (" + e + ")", e);
        }
    }

    /** 探测镜像类型与展开后的大小。 */
    public static Probe probe(InputSource src, String path) throws IOException {
        Probe pr = new Probe();
        try {
            // 第一趟只看魔数：raw / sparse 直接就能定，压缩的才需要继续
            byte[] head = new byte[32];
            int n;
            try (InputStream in = new BufferedInputStream(src.open(path), 64 * 1024)) {
                n = readFully(in, head);
            }
            if (n >= 28 && le32(head, 0) == SPARSE_MAGIC && le16(head, 4) == 1) {
                pr.sparse = true;
                pr.rawSize = (le32(head, 16) & 0xffffffffL) * (le32(head, 12) & 0xffffffffL);
                return pr;
            }
            boolean zstd = n >= 4 && le32(head, 0) == ZSTD_MAGIC;
            boolean gz = n >= 2 && (le16(head, 0) & 0xffff) == GZIP_MAGIC;
            pr.compressed = zstd || gz;
            if (!pr.compressed) {
                // 普通 raw 镜像：大小就是文件大小，由调用方用 src.size() 处理
                pr.rawSize = -1;
                return pr;
            }

            // 第二趟：解压后前 28 字节是不是 sparse 头（只解码第一个 block，很快）
            long sparseRaw = -1;
            boolean sparse = false;
            try (InputStream in = new BufferedInputStream(src.open(path), 256 * 1024)) {
                InputStream dec = decompress(in, path);
                byte[] h = new byte[28];
                int m = readFully(dec, h);
                if (m == 28 && le32(h, 0) == SPARSE_MAGIC && le16(h, 4) == 1) {
                    sparse = true;
                    sparseRaw = (le32(h, 16) & 0xffffffffL) * (le32(h, 12) & 0xffffffffL);
                }
            } catch (IOException ignore) {
                // 交给下面的回退路径处理
            }
            if (sparse) {
                pr.sparse = true;
                pr.rawSize = sparseRaw;
                return pr;
            }

            // 第三趟：zstd 只看帧头就能拿到解压后大小，不用把 4GB 数据解一遍
            if (zstd) {
                long s = ZstdFrames.uncompressedSize(src, path);
                if (s >= 0) {
                    pr.rawSize = s;
                    return pr;
                }
            }

            // 最后回退：完整解压一遍统计（gzip 或流式 zstd）
            try (InputStream in = new BufferedInputStream(src.open(path), 256 * 1024)) {
                InputStream dec = decompress(in, path);
                long cnt = 0;
                byte[] buf = new byte[256 * 1024];
                int r;
                while ((r = dec.read(buf)) > 0) cnt += r;
                pr.rawSize = cnt;
            }
            return pr;
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            throw new IOException("解压镜像失败: " + path + " (" + e + ")", e);
        }
    }

    /** 判断流是否为 zstd 压缩（读 4 字节魔数后复位）。 */
    private static InputStream decompress(InputStream in, String path) throws IOException {
        BufferedInputStream bis = in instanceof BufferedInputStream
                ? (BufferedInputStream) in : new BufferedInputStream(in, 256 * 1024);
        bis.mark(8);
        byte[] h = new byte[6];
        int n = readFully(bis, h);
        bis.reset();
        if (n >= 4 && le32(h, 0) == ZSTD_MAGIC) {
            return new ZstdInputStream(bis);
        }
        if (n >= 2 && (le16(h, 0) & 0xffff) == GZIP_MAGIC) {
            return new java.util.zip.GZIPInputStream(bis, 256 * 1024);
        }
        return bis;
    }

    private static int readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignore) {
                // ignore
            }
        }
    }

    private static int le16(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16) | ((b[off + 3] & 0xff) << 24);
    }

    /** 读取稀疏镜像头（供外部判断），未使用 EOF 时返回 false。 */
    static boolean isSparseHeader(byte[] h) {
        return h.length >= 28 && le32(h, 0) == SPARSE_MAGIC && le16(h, 4) == 1;
    }

    static void requireEof(InputStream in) throws IOException {
        if (in.read() >= 0) throw new EOFException("多余数据");
    }
}
