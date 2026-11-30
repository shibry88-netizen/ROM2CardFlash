import com.rom2card.core.InputSource;
import com.rom2card.core.Options;
import com.rom2card.core.Planner;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 关键分区缺失检测：8GB 包只出 382MB 却提示"成功"的回归测试。 */
public class CriticalTest {

    static int fails = 0;

    static void check(boolean c, String what) {
        if (c) {
            System.out.println("PASS " + what);
        } else {
            System.out.println("FAIL " + what);
            fails++;
        }
    }

    public static void main(String[] a) throws Exception {
        File base = new File("/tmp/criticaltest");
        delete(base);

        // 场景 1：包里根本没有 super（只有小镜像）—— 必须告警
        File p1 = new File(base, "no_super/images");
        p1.mkdirs();
        write(new File(p1, "boot.img"), boot(64 * 1024));
        write(new File(p1, "vendor_boot.img"), boot(64 * 1024));
        Planner.Plan s1 = Planner.analyze(new Shim(p1), new Options());
        check(!s1.criticalProblems.isEmpty(), "没有 super 时报关键分区缺失");
        System.out.println("   -> " + s1.criticalProblems);

        // 场景 2：super 是 xz（手机端不支持）—— 必须告警且点名 super
        File p2 = new File(base, "xz_super/images");
        p2.mkdirs();
        write(new File(p2, "boot.img"), boot(64 * 1024));
        write(new File(p2, "super.img.xz"), new byte[4096]);
        Planner.Plan s2 = Planner.analyze(new Shim(p2), new Options());
        boolean named = false;
        for (String s : s2.criticalProblems) if (s.contains("super")) named = true;
        check(named, "super 解压失败时告警点名 super");
        System.out.println("   -> " + s2.criticalProblems);

        // 场景 3：super 正常（sparse）—— 不应告警
        File p3 = new File(base, "ok/images");
        p3.mkdirs();
        write(new File(p3, "boot.img"), boot(64 * 1024));
        write(new File(p3, "super.img"), sparse(600));
        Planner.Plan s3 = Planner.analyze(new Shim(p3), new Options());
        check(s3.criticalProblems.isEmpty(), "super 正常时不误报");
        check(s3.includeCount() == 2, "super + boot 都要写入");
        System.out.println("   -> include=" + s3.includeCount() + " critical=" + s3.criticalProblems);

        // 场景 4：super 与逻辑分区同时存在 —— 逻辑分区被跳过，但不应告警
        File p4 = new File(base, "with_logical/images");
        p4.mkdirs();
        write(new File(p4, "boot.img"), boot(64 * 1024));
        write(new File(p4, "super.img"), sparse(600));
        write(new File(p4, "system.img"), sparse(300));
        Planner.Plan s4 = Planner.analyze(new Shim(p4), new Options());
        check(s4.criticalProblems.isEmpty(), "super 存在时跳过逻辑分区不误报");

        // 场景 5：super 被拆成分卷（super.img.1）—— 必须列出来而不是静默忽略
        File p5 = new File(base, "split/images");
        p5.mkdirs();
        write(new File(p5, "boot.img"), boot(64 * 1024));
        java.io.RandomAccessFile raf = new java.io.RandomAccessFile(new File(p5, "super.img.1"), "rw");
        raf.setLength(70L * 1024 * 1024);
        raf.close();
        Planner.Plan s5 = Planner.analyze(new Shim(p5), new Options());
        boolean listed = false;
        for (Planner.Item it : s5.items) {
            if (it.partition.equals("super.img.1") && it.unparsed && !it.include) listed = true;
        }
        check(listed, "无法识别的超大文件（分卷）出现在列表里且被标记跳过");
        check(!s5.criticalProblems.isEmpty(), "只有分卷没有 super 时告警");

        // 场景 6：super.img.zst 解码失败（模拟真实 382MB 故障）—— 必须说出"多少 GB 没进包"
        File p6 = new File(base, "bad_zst/images");
        p6.mkdirs();
        write(new File(p6, "boot.img"), boot(64 * 1024));
        java.io.RandomAccessFile bad = new java.io.RandomAccessFile(new File(p6, "super.img.zst"), "rw");
        bad.setLength(130L * 1024 * 1024);
        bad.seek(0);
        byte[] zhead = new byte[64];
        zhead[0] = 0x28; zhead[1] = (byte) 0xb5; zhead[2] = 0x2f; zhead[3] = (byte) 0xfd;
        bad.write(zhead);
        bad.close();
        Planner.Plan s6 = Planner.analyze(new Shim(p6), new Options());
        System.out.println("   -> " + s6.criticalProblems);
        boolean namedBad = false;
        for (String c : s6.criticalProblems) {
            if (c.contains("没有进入卡刷包") && c.contains("super")) namedBad = true;
        }
        check(namedBad, "super 解码失败时告警给出未进包的体积与文件名");
        check(s6.unusedBigBytes >= 128L * 1024 * 1024, "统计出包内未使用的大文件体积");
        String rep = s6.report();
        check(rep.contains("super.img.zst") && rep.contains("跳过"), "报告里能看到 super.img.zst 的跳过原因");

        System.out.println(fails == 0 ? "ALL CRITICAL TESTS PASSED" : ("FAILURES: " + fails));
        if (fails > 0) System.exit(1);
    }

    static byte[] boot(int n) {
        byte[] b = new byte[n];
        Arrays.fill(b, (byte) 0x33);
        System.arraycopy("ANDROID!".getBytes(), 0, b, 0, 8);
        return b;
    }

    static byte[] sparse(int blocks) {
        int size = 28 + 12 + blocks * 4096;
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(size).order(java.nio.ByteOrder.LITTLE_ENDIAN);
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
