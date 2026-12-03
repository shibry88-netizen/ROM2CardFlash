package com.rom2card.core;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * 流式 ZIP 写入器，为 Recovery 刷写做了专门优化：
 * - 仅 STORE（不压缩），数据在 zip 中连续存放；
 * - 每个条目的数据起点按 64KB 对齐，刷写脚本可直接用 dd 按偏移读取，无需解压器；
 * - 支持 ZIP64（单文件/整包超过 4GB）；
 * - 每个条目数据补齐到 64KB 整数倍，便于 dd 精确计数；
 * - 使用 data descriptor（写入时才知道 CRC/大小），顺序写即可，适配 Android SAF。
 */
public final class Zip64Writer implements Closeable {

    private static final long ALIGN = 65536L;
    private static final int DOS_TIME = 0; // 00:00:00
    private static final int DOS_DATE = (46 << 9) | (1 << 5) | 1; // 2026-01-01

    public static final class Entry {
        public final String name;
        public final long headerStart;
        public final long dataOffset;
        public long size;
        public long crc;
        public final boolean executable;

        Entry(String name, long headerStart, long dataOffset, boolean executable) {
            this.name = name;
            this.headerStart = headerStart;
            this.dataOffset = dataOffset;
            this.executable = executable;
        }
    }

    private final OutputStream out;
    private long pos = 0;
    private final List<Entry> entries = new ArrayList<>();
    private final List<Entry> finished = new ArrayList<>();
    private Entry cur;
    private CRC32 crc;
    private long entryBytes;
    private final byte[] zeroBuf = new byte[65536];
    private final boolean aligned;
    private boolean closed;
    private boolean finishDone;

    /** 卡刷包模式：条目数据按 64KB 对齐、大小按 4KB 补齐（update-binary 要用）。 */
    public Zip64Writer(OutputStream out) {
        this(out, true);
    }

    /** aligned=false 用于线刷包：普通 zip，不需要对齐和 4KB 补齐。 */
    public Zip64Writer(OutputStream out, boolean aligned) {
        this.out = out;
        this.aligned = aligned;
    }

    /**
     * 开始一个条目。名称 UTF-8，数据起点按 64KB 对齐。
     * 必须预先知道最终写入的字节数（含 64KB 对齐补齐）与 CRC32。
     */
    public void beginEntry(String name, boolean executable, long size, long crc32) throws IOException {
        if (cur != null) throw new IllegalStateException("上一个条目尚未关闭");
        byte[] nb = name.getBytes(StandardCharsets.UTF_8);
        if (nb.length > 0xffff) throw new IllegalArgumentException("文件名过长");
        boolean z64 = size > 0xffffffffL;

        final int baseHeaderLen = 30 + nb.length + (z64 ? 20 : 0);
        long padTotal = aligned ? (ALIGN - ((pos + baseHeaderLen) % ALIGN)) % ALIGN : 0;

        // extra 长度上限 65535，极少数情况下需要前置少量填充
        if (padTotal > 65515) {
            long g = padTotal - 65515;
            writeRawZeros(g);
            padTotal = (ALIGN - ((pos + baseHeaderLen) % ALIGN)) % ALIGN;
        }
        if (padTotal > 0 && padTotal < 4) {
            long g = 65532 + padTotal;
            writeRawZeros(g);
            padTotal = (ALIGN - ((pos + baseHeaderLen) % ALIGN)) % ALIGN;
        }

        int extraLen = (z64 ? 20 : 0) + (padTotal >= 4 ? (int) padTotal : 0);
        long headerStart = pos;

        ByteArrayOutputStream bs = new ByteArrayOutputStream();
        writeInt(bs, 0x04034b50);          // local file header signature
        writeShort(bs, z64 ? 45 : 20);     // version needed to extract
        writeShort(bs, 0x0800);            // UTF-8
        writeShort(bs, 0);                 // method: STORE
        writeShort(bs, DOS_TIME);
        writeShort(bs, DOS_DATE);
        writeInt(bs, (int) crc32);
        if (z64) {
            writeInt(bs, 0xffffffff);      // compressed size -> zip64
            writeInt(bs, 0xffffffff);      // uncompressed size -> zip64
        } else {
            writeInt(bs, (int) size);
            writeInt(bs, (int) size);
        }
        writeShort(bs, nb.length);
        writeShort(bs, extraLen);
        bs.write(nb);
        if (z64) {
            writeShort(bs, 0x0001);
            writeShort(bs, 16);
            writeLong(bs, size);
            writeLong(bs, size);
        }
        if (padTotal >= 4) {
            writeShort(bs, 0xffff);          // 自定义填充头
            writeShort(bs, (int) padTotal - 4);
            for (int i = 0; i < padTotal - 4; i++) bs.write(0);
        }
        byte[] header = bs.toByteArray();
        out.write(header);
        pos += header.length;

        long dataOffset = pos;
        if (aligned && dataOffset % ALIGN != 0) {
            throw new IOException("内部错误：zip 数据未对齐 " + dataOffset);
        }
        cur = new Entry(name, headerStart, dataOffset, executable);
        cur.size = size;
        cur.crc = crc32;
        entryBytes = 0;
    }

    public void write(byte[] b, int off, int len) throws IOException {
        if (cur == null) throw new IllegalStateException("没有打开的条目");
        if (len <= 0) return;
        out.write(b, off, len);
        entryBytes += len;
        pos += len;
    }

    public void write(byte[] b) throws IOException {
        write(b, 0, b.length);
    }

    /** 写入若干零字节（不要求有打开的条目，用于条目之间的对齐填充）。 */
    private void writeRawZeros(long n) throws IOException {
        long r = n;
        while (r > 0) {
            int len = (int) Math.min(r, zeroBuf.length);
            out.write(zeroBuf, 0, len);
            pos += len;
            r -= len;
        }
    }

    /** 写入若干零字节（用于 64KB 对齐补齐，属于条目数据）。 */
    public void writeZeros(long n) throws IOException {
        if (cur == null) throw new IllegalStateException("没有打开的条目");
        long r = n;
        while (r > 0) {
            int len = (int) Math.min(r, zeroBuf.length);
            write(zeroBuf, 0, len);
            r -= len;
        }
    }

    /** 结束当前条目，校验实际写入字节数是否与声明一致。 */
    public Entry closeEntry() throws IOException {
        if (cur == null) throw new IllegalStateException("没有打开的条目");
        if (entryBytes != cur.size) {
            throw new IOException("条目 " + cur.name + " 写入字节数不符: 实际 "
                    + entryBytes + " 声明 " + cur.size);
        }
        if (aligned && cur.size % 4096 != 0) {
            throw new IOException("条目大小不是 4KB 整数倍: " + cur.name);
        }
        finished.add(cur);
        Entry e = cur;
        cur = null;
        return e;
    }

    public List<Entry> getEntries() {
        return finished;
    }

    /** 按名称查找已完成的条目。 */
    public Entry findEntry(String name) {
        for (Entry e : finished) {
            if (e.name.equals(name)) return e;
        }
        return null;
    }

    /** 写 central directory 与 end of central directory。不关闭底层流。 */
    public void finish() throws IOException {
        if (finishDone) return;
        finishDone = true;
        if (cur != null) throw new IllegalStateException("仍有条目未关闭");
        long cdStart = pos;
        for (Entry e : finished) {
            byte[] nb = e.name.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream bs = new ByteArrayOutputStream();
            boolean z64 = e.size > 0xffffffffL || e.headerStart > 0xffffffffL;
            writeInt(bs, 0x02014b50);        // central file header
            writeShort(bs, (z64 ? 45 : 20) | 0x0300); // version made by: unix
            writeShort(bs, z64 ? 45 : 20);   // version needed
            writeShort(bs, 0x0800);          // flags
            writeShort(bs, 0);               // method STORE
            writeShort(bs, DOS_TIME);
            writeShort(bs, DOS_DATE);
            writeInt(bs, (int) e.crc);
            if (z64) {
                writeInt(bs, 0xffffffff);
                writeInt(bs, 0xffffffff);
            } else {
                writeInt(bs, (int) e.size);
                writeInt(bs, (int) e.size);
            }
            writeShort(bs, nb.length);
            writeShort(bs, z64 ? 28 : 0);
            writeShort(bs, 0);               // comment len
            writeShort(bs, 0);               // disk number start
            writeShort(bs, 0);               // internal attrs
            writeInt(bs, (e.executable ? 0100755 : 0100644) << 16);
            writeInt(bs, z64 ? 0xffffffff : (int) e.headerStart);
            bs.write(nb);
            if (z64) {
                writeShort(bs, 0x0001);
                writeShort(bs, 24);
                writeLong(bs, e.size);
                writeLong(bs, e.size);
                writeLong(bs, e.headerStart);
            }
            byte[] b = bs.toByteArray();
            out.write(b);
            pos += b.length;
        }
        long cdSize = pos - cdStart;
        long cdOffset = cdStart;

        // zip64 end of central directory record
        long z64Pos = pos;
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        writeInt(z, 0x06064b50);
        writeLong(z, 44);                    // size of remainder of this record
        writeShort(z, 45);                   // version made by
        writeShort(z, 45);                   // version needed
        writeInt(z, 0);                      // number of this disk
        writeInt(z, 0);                      // disk with start of central dir
        writeLong(z, finished.size());       // entries on this disk
        writeLong(z, finished.size());       // total entries
        writeLong(z, cdSize);
        writeLong(z, cdOffset);
        byte[] zb = z.toByteArray();
        out.write(zb);
        pos += zb.length;

        // zip64 end of central directory locator
        ByteArrayOutputStream l = new ByteArrayOutputStream();
        writeInt(l, 0x07064b50);
        writeInt(l, 0);                      // disk with zip64 EOCD
        writeLong(l, z64Pos);
        writeInt(l, 1);                      // total disks
        byte[] lb = l.toByteArray();
        out.write(lb);
        pos += lb.length;

        // end of central directory record (指向 zip64)
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        writeInt(e, 0x06054b50);
        writeShort(e, 0);
        writeShort(e, 0);
        writeShort(e, 0xffff);
        writeShort(e, 0xffff);
        writeInt(e, 0xffffffff);
        writeInt(e, 0xffffffff);
        writeShort(e, 0);
        byte[] eb = e.toByteArray();
        out.write(eb);
        pos += eb.length;

        out.flush();
    }

    public long getPos() {
        return pos;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            if (cur != null) closeEntry();
            finish();
        } finally {
            out.close();
        }
    }

    private static void writeShort(ByteArrayOutputStream bs, int v) {
        bs.write(v & 0xff);
        bs.write((v >>> 8) & 0xff);
    }

    private static void writeInt(ByteArrayOutputStream bs, int v) {
        bs.write(v & 0xff);
        bs.write((v >>> 8) & 0xff);
        bs.write((v >>> 16) & 0xff);
        bs.write((v >>> 24) & 0xff);
    }

    private static void writeLong(ByteArrayOutputStream bs, long v) {
        writeInt(bs, (int) (v & 0xffffffffL));
        writeInt(bs, (int) (v >>> 32));
    }
}
