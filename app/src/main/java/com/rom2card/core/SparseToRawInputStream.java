package com.rom2card.core;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * Android sparse image -> raw image 流式转换。
 * 非 sparse 输入会原样透传，因此可以无条件调用 {@link #wrap(InputStream)}。
 */
public final class SparseToRawInputStream extends InputStream {

    private static final int SPARSE_MAGIC = 0xed26ff3a;
    private static final int CHUNK_RAW = 0xcac1;
    private static final int CHUNK_FILL = 0xcac2;
    private static final int CHUNK_DONT_CARE = 0xcac3;
    private static final int CHUNK_CRC32 = 0xcac4;

    private static final byte[] ZERO4 = new byte[4];

    private final InputStream in;
    private final byte[] oneByte = new byte[1];
    private final byte[] tmp = new byte[64];

    private byte[] prefix;
    private int prefixPos;

    private final boolean sparse;
    private int blockSize;
    private long totalBlocks;
    private long totalChunks;
    private long chunkHdrSz = 12;
    private long chunkIdx;

    private boolean rawChunk;
    private long rawRemaining;
    private byte[] fill = ZERO4;
    private long fillRemaining;

    private boolean done;

    private SparseToRawInputStream(InputStream in, boolean sparse) {
        this.in = in;
        this.sparse = sparse;
    }

    /** 探测输入流是否为 sparse 镜像，返回原始(解压后)大小；非 sparse 返回 -1。不消耗数据。 */
    public static long probeRawSize(InputStream in) throws IOException {
        BufferedInputStream bis = buffered(in);
        bis.mark(28);
        try {
            byte[] h = new byte[28];
            int n = readFully(bis, h);
            if (n == 28 && le32(h, 0) == SPARSE_MAGIC && le16(h, 4) == 1) {
                long totalBlocks = le32(h, 16) & 0xffffffffL;
                long blockSize = le32(h, 12) & 0xffffffffL;
                return totalBlocks * blockSize;
            }
            return -1;
        } finally {
            bis.reset();
        }
    }

    /** 包装输入流：sparse 镜像自动转为 raw，其余原样透传。 */
    public static InputStream wrap(InputStream in) throws IOException {
        BufferedInputStream bis = buffered(in);
        bis.mark(28);
        byte[] h = new byte[28];
        int n = readFully(bis, h);
        if (n == 28 && le32(h, 0) == SPARSE_MAGIC && le16(h, 4) == 1) {
            SparseToRawInputStream s = new SparseToRawInputStream(bis, true);
            s.parseHeader(h);
            return s;
        }
        bis.reset();
        return bis;
    }

    private static BufferedInputStream buffered(InputStream in) {
        if (in instanceof BufferedInputStream) return (BufferedInputStream) in;
        return new BufferedInputStream(in, 256 * 1024);
    }

    private void parseHeader(byte[] h) throws IOException {
        int fileHdrSz = le16(h, 8) & 0xffff;
        int chunkHdr = le16(h, 10) & 0xffff;
        blockSize = le32(h, 12);
        totalBlocks = le32(h, 16) & 0xffffffffL;
        totalChunks = le32(h, 20) & 0xffffffffL;
        chunkHdrSz = Math.max(12, chunkHdr);
        if (fileHdrSz > 28) {
            skipFully(in, fileHdrSz - 28);
        }
        prefix = null;
    }

    public boolean isSparse() {
        return sparse;
    }

    /** sparse 镜像的 raw 大小；非 sparse 返回 -1。 */
    public long getRawSize() {
        return sparse ? totalBlocks * (long) blockSize : -1;
    }

    private void nextChunk() throws IOException {
        if (chunkIdx >= totalChunks) {
            done = true;
            return;
        }
        byte[] ch = new byte[(int) chunkHdrSz];
        if (readFully(in, ch) < ch.length) {
            throw new EOFException("sparse 镜像数据不完整");
        }
        int type = le16(ch, 0) & 0xffff;
        long chunkBlocks = le32(ch, 4) & 0xffffffffL;
        long totalSz = le32(ch, 8) & 0xffffffffL;
        long dataLen = totalSz - chunkHdrSz;
        if (dataLen < 0) dataLen = 0;
        chunkIdx++;

        switch (type) {
            case CHUNK_RAW:
                rawChunk = true;
                rawRemaining = dataLen;
                break;
            case CHUNK_FILL:
                byte[] f = new byte[4];
                if (readFully(in, f) < 4) throw new EOFException("sparse fill chunk 不完整");
                fill = f;
                rawChunk = false;
                fillRemaining = chunkBlocks * (long) blockSize;
                if (dataLen > 4) skipFully(in, dataLen - 4);
                break;
            case CHUNK_DONT_CARE:
                fill = ZERO4;
                rawChunk = false;
                fillRemaining = chunkBlocks * (long) blockSize;
                if (dataLen > 0) skipFully(in, dataLen);
                break;
            case CHUNK_CRC32:
                rawChunk = false;
                fillRemaining = 0;
                if (dataLen > 0) skipFully(in, dataLen);
                break;
            default:
                rawChunk = false;
                fillRemaining = 0;
                if (dataLen > 0) skipFully(in, dataLen);
                break;
        }
    }

    @Override
    public int read() throws IOException {
        int n = read(oneByte, 0, 1);
        return n < 0 ? -1 : (oneByte[0] & 0xff);
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (b == null) throw new NullPointerException();
        if (off < 0 || len < 0 || off + len > b.length) {
            throw new IndexOutOfBoundsException();
        }
        if (len == 0) return 0;
        if (done) return -1;

        if (prefix != null && prefixPos < prefix.length) {
            int n = Math.min(len, prefix.length - prefixPos);
            System.arraycopy(prefix, prefixPos, b, off, n);
            prefixPos += n;
            return n;
        }

        while (true) {
            if (rawChunk && rawRemaining > 0) {
                int max = (int) Math.min(Math.min((long) len, rawRemaining), 1L << 20);
                int n = in.read(b, off, max);
                if (n < 0) throw new EOFException("sparse raw chunk 数据不完整");
                rawRemaining -= n;
                return n;
            }
            if (!rawChunk && fillRemaining > 0) {
                int n = (int) Math.min(Math.min((long) len, fillRemaining), 1L << 20);
                fillWithPattern(b, off, n);
                fillRemaining -= n;
                return n;
            }
            nextChunk();
            if (done) return -1;
        }
    }

    private void fillWithPattern(byte[] b, int off, int n) {
        boolean zero = fill[0] == 0 && fill[1] == 0 && fill[2] == 0 && fill[3] == 0;
        if (zero) {
            java.util.Arrays.fill(b, off, off + n, (byte) 0);
            return;
        }
        for (int i = 0; i < n; i += 4) {
            int m = Math.min(4, n - i);
            System.arraycopy(fill, 0, b, off + i, m);
        }
    }

    @Override
    public int available() throws IOException {
        return 0;
    }

    @Override
    public void close() throws IOException {
        in.close();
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

    private static void skipFully(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s > 0) {
                n -= s;
            } else {
                int r = in.read();
                if (r < 0) throw new EOFException("sparse 镜像数据不完整");
                n--;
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
}
