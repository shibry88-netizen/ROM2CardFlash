package com.rom2card.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * 解析历史：记住解析过的线刷包，下次直接从分区表继续。
 *
 * <p>每条记录存的是 {@link Planner.Plan} 的完整快照 + 输入源位置（SAF uri、
 * 解压缓存目录）+ 当时的刷写选项。恢复时不需要重新扫包、重新解压，
 * 8GB 的包也能秒回分区页。
 *
 * <p>文件格式：头 + 逐条长度前缀的二进制块。单条损坏（写一半断电、版本升级）
 * 只丢那一条，其余照常可读；整体损坏则当成空历史，绝不因为历史读不出来
 * 把主流程卡死。
 */
public final class HistoryStore {

    /** 一条解析记录。 */
    public static final class Entry {
        public long id;
        public long time;
        /** 显示名：压缩包文件名，或文件夹名 */
        public String name = "";
        /** 输入源类型：tree（SAF 文件夹）/ zip（压缩包） */
        public String kind = "zip";
        /** tree uri 或 archive uri */
        public String source = "";
        /** 压缩包解压出来的缓存目录，可能已被清理 */
        public String extractedDir;

        public boolean optWipe;
        public boolean optRecovery;
        public boolean optVerify;
        public boolean optFastboot = true;
        public boolean optFirmware;
        public boolean useSelection;
        public final List<String> selected = new ArrayList<>();

        /** 分区条目总数 / 将写入数 / 预计输出字节 */
        public int itemCount;
        public int includeCount;
        public long totalBytes;

        public Planner.Plan plan;

        /** 运行时判断结果，不写盘：源文件 / 目录现在还能不能打开 */
        public boolean alive = true;

        public String key() {
            return kind + "\n" + source;
        }
    }

    public static final int MAX = 20;

    private static final int MAGIC = 0x52324348;   // 'R' '2' 'C' 'H'
    private static final int VERSION = 1;

    private final List<Entry> entries = new ArrayList<>();

    public List<Entry> list() {
        return entries;
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** 最近一条，没有则返回 null。 */
    public Entry latest() {
        return entries.isEmpty() ? null : entries.get(0);
    }

    public Entry find(String kind, String source) {
        if (kind == null || source == null) return null;
        String k = kind + "\n" + source;
        for (Entry e : entries) if (k.equals(e.key())) return e;
        return null;
    }

    /**
     * 写入一条记录：同一个来源直接覆盖（把旧的挪到最前），
     * 超出 {@link #MAX} 时丢最早的。
     */
    public void put(Entry e) {
        if (e == null || e.plan == null || e.source == null) return;
        if (e.id == 0) e.id = nextId();
        String k = e.key();
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (k.equals(entries.get(i).key())) entries.remove(i);
        }
        entries.add(0, e);
        while (entries.size() > MAX) entries.remove(entries.size() - 1);
    }

    /** 毫秒 + 序号：同一毫秒里连点两次也不会撞 id。 */
    private static long idSeq = 0;

    private static synchronized long nextId() {
        return (System.currentTimeMillis() << 8) | (idSeq++ & 0xFF);
    }

    public void remove(long id) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).id == id) entries.remove(i);
        }
    }

    public void clear() {
        entries.clear();
    }

    // ------------------------------------------------------------------ 读写

    public static HistoryStore load(File f) {
        HistoryStore s = new HistoryStore();
        if (f == null || !f.isFile() || f.length() == 0) return s;
        byte[] all;
        try {
            all = readAll(f);
        } catch (IOException e) {
            return s;
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(all));
        try {
            if (in.readInt() != MAGIC) return s;
            if (in.readInt() != VERSION) return s;
            int count = in.readInt();
            if (count < 0 || count > 200) return s;
            for (int i = 0; i < count; i++) {
                int len = in.readInt();
                if (len <= 0 || len > all.length) break;
                byte[] buf = new byte[len];
                in.readFully(buf);
                try {
                    Entry e = decodeEntry(buf);
                    if (e != null && e.plan != null) s.entries.add(e);
                } catch (IOException ignore) {
                    // 单条坏了就跳过，别把整个历史废掉
                }
            }
        } catch (IOException ignore) {
            // 头部不完整：当成空历史
        }
        return s;
    }

    /** 原子写：先写 .tmp 再 rename，写一半断电不会把旧历史弄没。 */
    public void save(File f) throws IOException {
        if (f == null) return;
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建目录 " + dir);
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream(8192);
        DataOutputStream out = new DataOutputStream(bo);
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeInt(entries.size());
        for (Entry e : entries) {
            byte[] b = encodeEntry(e);
            if (b == null) {
                b = new byte[0];
            }
            out.writeInt(b.length);
            out.write(b);
        }
        out.flush();

        File tmp = new File(f.getAbsolutePath() + ".tmp");
        FileOutputStream fo = new FileOutputStream(tmp);
        try {
            fo.write(bo.toByteArray());
            fo.flush();
            fo.getFD().sync();
        } finally {
            fo.close();
        }
        // 同目录 rename 覆盖旧文件，Linux 上是原子操作
        if (!tmp.renameTo(f)) {
            if (!f.delete() || !tmp.renameTo(f)) {
                throw new IOException("无法写入 " + f);
            }
        }
    }

    private static byte[] readAll(File f) throws IOException {
        RandomAccessFile r = new RandomAccessFile(f, "r");
        try {
            long n = r.length();
            if (n > 8L * 1024 * 1024) n = 8L * 1024 * 1024;   // 历史不该这么大，防止读坏文件卡住
            byte[] b = new byte[(int) n];
            r.readFully(b);
            return b;
        } finally {
            r.close();
        }
    }

    // ------------------------------------------------------------------ 单条编码

    private static byte[] encodeEntry(Entry e) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(2048);
        DataOutputStream o = new DataOutputStream(bo);
        try {
            o.writeLong(e.id);
            o.writeLong(e.time);
            str(o, e.name);
            str(o, e.kind);
            str(o, e.source);
            str(o, e.extractedDir);
            o.writeBoolean(e.optWipe);
            o.writeBoolean(e.optRecovery);
            o.writeBoolean(e.optVerify);
            o.writeBoolean(e.optFastboot);
            o.writeBoolean(e.optFirmware);
            o.writeBoolean(e.useSelection);
            o.writeInt(e.selected.size());
            for (String s : e.selected) str(o, s);
            o.writeInt(e.itemCount);
            o.writeInt(e.includeCount);
            o.writeLong(e.totalBytes);
            byte[] plan = PlanCodec.encode(e.plan);
            o.writeInt(plan == null ? 0 : plan.length);
            if (plan != null) o.write(plan);
            o.flush();
        } catch (IOException ex) {
            return null;
        }
        return bo.toByteArray();
    }

    private static Entry decodeEntry(byte[] data) throws IOException {
        DataInputStream i = new DataInputStream(new ByteArrayInputStream(data));
        Entry e = new Entry();
        e.id = i.readLong();
        e.time = i.readLong();
        e.name = nz(str(i));
        e.kind = nz(str(i));
        e.source = nz(str(i));
        e.extractedDir = str(i);
        e.optWipe = i.readBoolean();
        e.optRecovery = i.readBoolean();
        e.optVerify = i.readBoolean();
        e.optFastboot = i.readBoolean();
        e.optFirmware = i.readBoolean();
        e.useSelection = i.readBoolean();
        int n = i.readInt();
        if (n < 0 || n > 500) throw new IOException("选择项异常");
        for (int k = 0; k < n; k++) {
            String s = str(i);
            if (s != null) e.selected.add(s);
        }
        e.itemCount = i.readInt();
        e.includeCount = i.readInt();
        e.totalBytes = i.readLong();
        int plen = i.readInt();
        if (plen > 0) {
            if (plen > data.length) throw new IOException("快照长度异常");
            byte[] buf = new byte[plen];
            i.readFully(buf);
            try {
                e.plan = PlanCodec.decode(buf);
            } catch (Throwable t) {
                // 旧版本快照（字段变了）只让这一条退回"重新分析"，不影响其它记录
                e.plan = null;
            }
        }
        if (e.kind.isEmpty()) e.kind = "zip";
        return e;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static void str(DataOutputStream o, String s) throws IOException {
        if (s == null) {
            o.writeBoolean(false);
            return;
        }
        o.writeBoolean(true);
        o.writeUTF(s);
    }

    private static String str(DataInputStream i) throws IOException {
        return i.readBoolean() ? i.readUTF() : null;
    }
}
