import com.rom2card.core.ConverterEngine;
import com.rom2card.core.HistoryStore;
import com.rom2card.core.InputSource;
import com.rom2card.core.Options;
import com.rom2card.core.PlanCodec;
import com.rom2card.core.Planner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 解析历史：Plan 快照编解码 + 历史文件的存取、去重、上限与容错。 */
public class HistoryTest {

    static int fails = 0;
    static int total = 0;

    static void check(boolean c, String what) {
        total++;
        if (c) {
            System.out.println("PASS " + what);
        } else {
            System.out.println("FAIL " + what);
            fails++;
        }
    }

    public static void main(String[] a) throws Exception {
        File base = new File("/tmp/historytest");
        delete(base);
        File img = new File(base, "images");
        img.mkdirs();
        write(new File(img, "boot.img"), new byte[64 * 1024]);
        write(new File(img, "vendor_boot.img"), new byte[32 * 1024]);
        write(new File(img, "dtbo.img"), new byte[16 * 1024]);
        write(new File(img, "xbl.img"), new byte[4096]);
        write(new File(img, "super.img"), sparse(300));
        Shim src = new Shim(base);
        Planner.Plan plan = Planner.analyze(src, new Options());
        System.out.println("---- 真实 plan：条目 " + plan.items.size()
                + "，写入 " + plan.includeCount() + " ----");

        // ============ 1. 快照往返：逐字段比对 ============
        byte[] snap = PlanCodec.encode(plan);
        check(snap != null && snap.length > 0, "编码出 " + (snap == null ? 0 : snap.length) + " 字节");
        Planner.Plan back = PlanCodec.decode(snap);
        check(back.items.size() == plan.items.size(),
                "条目数一致 " + back.items.size());
        boolean same = true;
        for (int i = 0; i < plan.items.size() && same; i++) {
            Planner.Item x = plan.items.get(i);
            Planner.Item y = back.items.get(i);
            same = eq(x.partition, y.partition) && eq(x.srcPath, y.srcPath)
                    && x.srcSize == y.srcSize && x.rawSize == y.rawSize
                    && x.sparse == y.sparse && x.compressed == y.compressed
                    && x.unparsed == y.unparsed && x.blocked == y.blocked
                    && x.include == y.include && eq(x.reason, y.reason)
                    && x.referencedByScript == y.referencedByScript
                    && eq(x.dupOf, y.dupOf) && x.alternative == y.alternative
                    && eq(x.altTarget, y.altTarget) && eq(x.note, y.note)
                    && x.defaultInclude == y.defaultInclude
                    && eq(x.defaultReason, y.defaultReason);
            if (!same) System.out.println("  差异出现在 " + x.partition);
        }
        check(same, "每个分区的字段逐一对得上");
        check(eq(plan.scriptPath, back.scriptPath), "scriptPath 保留");
        check(back.warnings.equals(plan.warnings), "warnings 保留");
        check(back.criticalProblems.equals(plan.criticalProblems), "criticalProblems 保留");
        check(back.totalPaddedBytes() == plan.totalPaddedBytes(),
                "预计输出大小一致：" + back.totalPaddedBytes());

        // ============ 2. 特殊字符 / null / 极端数值 ============
        Planner.Plan odd = new Planner.Plan();
        odd.scriptPath = "刷机 脚本/flash_all.bat";
        odd.customNote = "只写 boot，\n不含 system";
        odd.officialTool = "刷机工具.exe";
        odd.unusedBigBytes = 9_876_543_210L;
        Planner.Item it = new Planner.Item();
        it.partition = "boot";
        it.srcPath = "镜像/boot.img";
        it.srcSize = -1;
        it.rawSize = 1234567890123L;
        it.reason = "换行\n制表\t引号\"'";
        it.note = "中文说明";
        odd.items.add(it);
        Planner.Item it2 = new Planner.Item();
        it2.partition = "xbl";
        it2.srcPath = null;
        it2.dupOf = null;
        odd.items.add(it2);
        odd.warnings.add("警告：固件分区");
        odd.criticalProblems.add("缺少 super");

        Planner.Plan odd2 = PlanCodec.decode(PlanCodec.encode(odd));
        check(eq(odd2.scriptPath, odd.scriptPath), "脚本路径里的中文和空格");
        check(eq(odd2.customNote, odd.customNote), "说明里的换行");
        check(eq(odd2.officialTool, odd.officialTool), "官方工具名");
        check(odd2.unusedBigBytes == odd.unusedBigBytes, "超过 int 的字节数");
        check(eq(odd2.items.get(0).reason, it.reason), "reason 里的换行/制表/引号");
        check(odd2.items.get(0).srcSize == -1, "负数大小（未知）");
        check(odd2.items.get(1).srcPath == null, "srcPath 为 null 不变成空串");
        check(odd2.warnings.size() == 1 && odd2.criticalProblems.size() == 1, "两个列表都在");

        // ============ 3. 版本不匹配必须拒绝，不能读出脏数据 ============
        byte[] badVer = PlanCodec.encode(plan);
        badVer[7] = 9;
        boolean threw = false;
        try {
            PlanCodec.decode(badVer);
        } catch (IOException ex) {
            threw = true;
        }
        check(threw, "版本号不认识时抛异常而不是硬读");
        threw = false;
        try {
            PlanCodec.decode(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        } catch (IOException ex) {
            threw = true;
        }
        check(threw, "magic 不对时抛异常");

        // ============ 4. 历史存取往返 ============
        HistoryStore s = new HistoryStore();
        for (int i = 1; i <= 3; i++) {
            HistoryStore.Entry e = entry("包 " + i, "zip", "content://rom/" + i, plan);
            e.time = 1_700_000_000_000L + i;
            e.extractedDir = "/data/cache/rom" + i;
            e.optVerify = i == 2;
            e.useSelection = i == 3;
            e.selected.add("boot");
            e.selected.add("vendor_boot");
            s.put(e);
        }
        // 历史文件放在扫描目录之外：否则它会被当成一个 12 字节的镜像算进分区表，
        // 让后面"快照 vs 重新分析"的对比多出一个条目
        File f = new File("/tmp/historystore", "history.bin");
        delete(new File("/tmp/historystore"));
        s.save(f);
        check(f.isFile() && f.length() > 0, "历史文件写出 " + f.length() + " 字节");

        HistoryStore s2 = HistoryStore.load(f);
        check(s2.size() == 3, "读回 3 条");
        check(eq(s2.list().get(0).name, "包 3"), "最新的排最前");
        check(eq(s2.list().get(2).name, "包 1"), "最早的在最后");
        check(eq(s2.list().get(1).extractedDir, "/data/cache/rom2"), "解压缓存目录保留");
        check(s2.list().get(1).optVerify, "校验开关保留");
        check(s2.list().get(0).useSelection
                && s2.list().get(0).selected.size() == 2, "勾选清单保留");
        check(s2.list().get(0).plan.items.size() == plan.items.size(), "每条都带着完整快照");
        check(s2.list().get(0).plan.includeCount() == plan.includeCount(), "快照里的写入数一致");

        // ============ 5. 同一来源覆盖，不重复堆 ============
        HistoryStore.Entry dup = entry("同一个包（重解析）", "zip", "content://rom/2", plan);
        dup.extractedDir = "/data/cache/rom2b";
        s2.put(dup);
        check(s2.size() == 3, "同源重解析不新增记录");
        check(eq(s2.list().get(0).name, "同一个包（重解析）"), "覆盖后挪到最前");
        check(eq(s2.list().get(0).extractedDir, "/data/cache/rom2b"), "缓存目录跟着更新");

        // ============ 6. 上限 ============
        HistoryStore many = new HistoryStore();
        for (int i = 0; i < 25; i++) {
            many.put(entry("p" + i, "zip", "content://many/" + i, plan));
        }
        check(many.size() == HistoryStore.MAX,
                "超过 " + HistoryStore.MAX + " 条后截断，实际 " + many.size());
        check(eq(many.list().get(0).name, "p24"), "最新的在最前");
        check(eq(many.list().get(HistoryStore.MAX - 1).name, "p5"), "丢了最早的 5 条");

        // ============ 7. 整个文件坏掉：当空历史，不抛异常 ============
        write(f, "this is not a history file".getBytes("UTF-8"));
        check(HistoryStore.load(f).size() == 0, "垃圾文件读成空历史");
        File missing = new File(base, "nope.bin");
        check(HistoryStore.load(missing).size() == 0, "文件不存在也不炸");
        check(HistoryStore.load(null).size() == 0, "传 null 也不炸");

        // ============ 8. 单条损坏：只丢那一条 ============
        HistoryStore three = new HistoryStore();
        for (int i = 0; i < 3; i++) {
            three.put(entry("e" + i, "zip", "content://broken/" + i, plan));
        }
        three.save(f);
        byte[] raw = readAll(f);
        // 布局：头 12 字节 + [len + payload] × 3，把第 2 条 payload 整段涂成 0xFF，
        // 让它读 name 时抛 EOFException，验证"坏一条不牵连其余的"
        int len0 = ((raw[12] & 0xFF) << 24) | ((raw[13] & 0xFF) << 16)
                | ((raw[14] & 0xFF) << 8) | (raw[15] & 0xFF);
        int len1Pos = 12 + 4 + len0;
        int len1 = ((raw[len1Pos] & 0xFF) << 24) | ((raw[len1Pos + 1] & 0xFF) << 16)
                | ((raw[len1Pos + 2] & 0xFF) << 8) | (raw[len1Pos + 3] & 0xFF);
        int p1 = len1Pos + 4;
        byte[] hacked = raw.clone();
        for (int i = 0; i < len1 && p1 + i < hacked.length; i++) hacked[p1 + i] = (byte) 0xFF;
        write(f, hacked);
        HistoryStore part = HistoryStore.load(f);
        check(part.size() == 2, "坏了一条，剩下两条还能读，实际 " + part.size());
        check(eq(part.list().get(0).name, "e2"), "最新那条还在");
        check(eq(part.list().get(1).name, "e0"), "最早那条还在");

        // ============ 9. 删除与清空 ============
        HistoryStore del = HistoryStore.load(f);
        long id = del.list().get(0).id;
        del.remove(id);
        check(del.size() == 1, "按 id 删掉一条");
        del.clear();
        check(del.isEmpty(), "清空后为空");
        del.save(f);
        check(HistoryStore.load(f).size() == 0, "空历史也能正常写盘再读回");

        // ============ 10. 用快照直接生成：跳过分析，产物必须和重新分析一致 ============
        Options opt = new Options();
        Quiet quiet = new Quiet();
        byte[] snapOut;
        try (ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            ConverterEngine.convert(src, o, opt, plan, quiet);
            snapOut = o.toByteArray();
        }
        byte[] normal;
        try (ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            ConverterEngine.convert(src, o, opt, null, quiet);
            normal = o.toByteArray();
        }
        check(snapOut.length == normal.length, "快照生成 " + snapOut.length
                + " 字节，重新分析 " + normal.length + " 字节");
        check(Arrays.equals(snapOut, normal), "跳过分析生成的 zip 与重新分析逐字节一致");

        // 快照 + 自定义勾选：只写勾上的那个
        Options sel = new Options();
        sel.useSelection = true;
        sel.select("boot");
        Planner.Plan copy = PlanCodec.decode(PlanCodec.encode(plan));
        byte[] one;
        try (ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            ConverterEngine.convert(src, o, sel, copy, quiet);
            one = o.toByteArray();
        }
        check(one.length < normal.length, "只勾 boot 的包更小（" + one.length + " < " + normal.length + "）");
        int imgs = 0;
        String lastName = null;
        java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(
                new ByteArrayInputStream(one));
        java.util.zip.ZipEntry ze;
        while ((ze = zin.getNextEntry()) != null) {
            if (ze.getName().startsWith("images/")) {
                imgs++;
                lastName = ze.getName();
            }
        }
        zin.close();
        check(imgs == 1 && "images/boot.img".equals(lastName),
                "只生成了一个 boot 镜像：" + imgs + " 个，最后一个 " + lastName);

        System.out.println();
        if (fails == 0) {
            System.out.println("ALL " + total + " CHECKS PASSED");
        } else {
            System.out.println(fails + " CHECK(S) FAILED");
            System.exit(1);
        }
    }

    static HistoryStore.Entry entry(String name, String kind, String src, Planner.Plan plan) {
        HistoryStore.Entry e = new HistoryStore.Entry();
        e.name = name;
        e.kind = kind;
        e.source = src;
        e.plan = plan;
        e.itemCount = plan.items.size();
        e.includeCount = plan.includeCount();
        e.totalBytes = plan.totalPaddedBytes();
        e.time = System.currentTimeMillis();
        return e;
    }

    static final class Quiet implements ConverterEngine.Listener {
        @Override
        public void log(String line) {
        }

        @Override
        public void progress(long done, long total) {
        }
    }

    static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    static byte[] readAll(File f) throws IOException {
        RandomAccessFile r = new RandomAccessFile(f, "r");
        try {
            byte[] b = new byte[(int) r.length()];
            r.readFully(b);
            return b;
        } finally {
            r.close();
        }
    }

    static byte[] sparse(int blocks) {
        int size = 28 + 12 + blocks * 4096;
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(size)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0xED26FF3A).putShort((short) 1).putShort((short) 0)
                .putShort((short) 28).putShort((short) 12).putInt(4096)
                .putInt(blocks).putInt(1).putInt(0);
        bb.putShort((short) 0xCAC3).putShort((short) 0).putInt(blocks).putInt(blocks * 4096);
        for (int i = 0; i < blocks * 4096; i++) bb.put((byte) 0x5A);
        return bb.array();
    }

    static void write(File f, byte[] data) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(data);
        }
    }

    static void delete(File f) {
        if (f.isDirectory()) {
            File[] k = f.listFiles();
            if (k != null) for (File x : k) delete(x);
        }
        f.delete();
    }

    static final class Shim implements InputSource {
        final File root;

        Shim(File r) {
            root = r;
        }

        public List<String> listFiles() {
            List<String> out = new ArrayList<>();
            walk(root, "", out);
            return out;
        }

        void walk(File d, String rel, List<String> out) {
            File[] k = d.listFiles();
            if (k == null) return;
            Arrays.sort(k);
            for (File f : k) {
                String r = rel.isEmpty() ? f.getName() : rel + "/" + f.getName();
                if (f.isDirectory()) walk(f, r, out);
                else out.add(r);
            }
        }

        public boolean exists(String p) {
            return new File(root, p).isFile();
        }

        public long size(String p) {
            return new File(root, p).length();
        }

        public InputStream open(String p) throws IOException {
            return new FileInputStream(new File(root, p));
        }

        public void close() {
        }
    }
}
