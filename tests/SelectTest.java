import com.rom2card.core.ConverterEngine;
import com.rom2card.core.InputSource;
import com.rom2card.core.Options;
import com.rom2card.core.Planner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 自定义分区选择：勾哪几个就只打哪几个，刷写脚本跟着变。 */
public class SelectTest {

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
        File base = new File("/tmp/selecttest");
        delete(base);
        File p = new File(base, "images");
        p.mkdirs();
        write(new File(p, "boot.img"), boot(64 * 1024));
        write(new File(p, "vendor_boot.img"), boot(96 * 1024));
        write(new File(p, "dtbo.img"), boot(32 * 1024));
        write(new File(p, "init_boot.img"), boot(8 * 1024));
        write(new File(p, "xbl.img"), new byte[4096]);
        write(new File(p, "abl.img"), new byte[4096]);
        write(new File(p, "super.img"), sparse(600));
        write(new File(p, "system.img"), sparse(300));
        Shim src = new Shim(base);

        // 1. 默认规则：boot 系 + super 写入，固件跳过，逻辑分区随 super
        Planner.Plan def = Planner.analyze(src, new Options());
        check(def.includeCount() == 5, "默认写入 5 个（boot/vendor_boot/dtbo/init_boot/super），实际 "
                + def.includeCount());
        check(!def.customSelection, "未勾选时 customSelection=false");

        // 2. 只勾 boot + vendor_boot
        Options o2 = new Options();
        o2.useSelection = true;
        o2.select("boot");
        o2.select("vendor_boot");
        Planner.Plan s2 = Planner.analyze(src, o2);
        check(s2.includeCount() == 2, "只勾 boot+vendor_boot 就只写 2 个");
        check(item(s2, "super") != null && !item(s2, "super").include, "super 未勾选就不写");
        check(item(s2, "boot").include && item(s2, "vendor_boot").include, "勾上的两个都在");
        check(s2.criticalProblems.isEmpty(), "主动只选小分区不算关键分区缺失");
        check(s2.customNote.contains("2 个分区"), "摘要写明只写 2 个分区：" + s2.customNote);
        check(s2.customNote.contains("系统版本不变"), "摘要提示系统版本不变");
        check(s2.unusedBigBytes == 0, "用户主动排除的大文件不算\"未使用\"");
        check(s2.report().contains("选择:"), "分享清单里带自定义选择说明");

        // 3. 勾了固件分区：允许，但必须警告
        Options o3 = new Options();
        o3.useSelection = true;
        o3.select("boot");
        o3.select("xbl");
        Planner.Plan s3 = Planner.analyze(src, o3);
        check(item(s3, "xbl").include, "手动勾选的固件分区会写入");
        boolean warned = false;
        for (String w : s3.warnings) if (w.contains("固件分区")) warned = true;
        check(warned, "写固件分区时给出风险警告");

        // 4. super 与逻辑分区同时勾选：super 优先，逻辑分区让位
        Options o4 = new Options();
        o4.useSelection = true;
        o4.select("super");
        o4.select("system");
        Planner.Plan s4 = Planner.analyze(src, o4);
        check(item(s4, "super").include, "勾了 super 就写 super");
        check(!item(s4, "system").include, "super 已包含时逻辑分区不再单独写");
        check(item(s4, "system").reason.contains("super"), "逻辑分区写明跳过原因");

        // 5. 一个都不勾：不写任何分区，也不崩
        Options o5 = new Options();
        o5.useSelection = true;
        Planner.Plan s5 = Planner.analyze(src, o5);
        check(s5.includeCount() == 0, "全取消时写入 0 个");

        // 6. 界面反复勾选：replan 能在同一份 Plan 上切换，不需要重新读包
        Planner.Plan p6 = Planner.analyze(src, new Options());
        Options o6 = new Options();
        o6.useSelection = true;
        o6.select("boot");
        Planner.replan(p6, o6);
        check(p6.includeCount() == 1, "replan 后只剩 1 个分区");
        Planner.replan(p6, new Options());
        check(p6.includeCount() == 5, "去掉选择后回到默认 5 个分区");
        check(!p6.customSelection, "退回默认后 customSelection 复位");

        // 7. 端到端：生成的 update-binary 必须按勾选的数量和名字改写
        Options o7 = new Options();
        o7.useSelection = true;
        o7.select("boot");
        o7.select("vendor_boot");
        o7.generateFastbootScript = true;
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ConverterEngine.Result r = ConverterEngine.convert(src, bos, o7, null);
        check(r.entries.size() == 2, "转换结果只有 2 个条目");
        String ub = readEntry(bos.toByteArray(), "META-INF/com/google/android/update-binary");
        check(ub.contains("COUNT=2"), "update-binary 里写死 COUNT=2");
        check(ub.contains("Partitions to flash: $COUNT"), "脚本按 COUNT 循环");
        check(ub.contains("boot vendor_boot") || ub.contains("boot\n") || ub.contains("vendor_boot"),
                "脚本文本里列出了分区名");
        check(!ub.contains("\nsuper|"), "没勾的 super 不出现在刷写列表里");
        String bat = readEntry(bos.toByteArray(), "pc_fastboot/flash_all.bat");
        check(bat.contains("CUSTOM selection") && bat.contains("flash boot "),
                "电脑线刷脚本同样只刷 2 个分区");
        check(!bat.contains("flash super "), "电脑脚本里没有 super");

        System.out.println(fails == 0 ? "ALL SELECT TESTS PASSED" : ("FAILURES: " + fails));
        if (fails > 0) System.exit(1);
    }

    static Planner.Item item(Planner.Plan p, String name) {
        for (Planner.Item it : p.items) {
            if (it.partition.equalsIgnoreCase(name)) return it;
        }
        return null;
    }

    static String readEntry(byte[] zip, String name) throws IOException {
        ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(zip));
        ZipEntry e;
        while ((e = in.getNextEntry()) != null) {
            if (e.getName().equals(name)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    // 去掉 4KB 对齐补的 0，否则字符串里全是 NUL
                    for (int i = 0; i < n; i++) if (b[i] != 0) o.write(b[i]);
                }
                return new String(o.toByteArray(), "UTF-8");
            }
        }
        return "";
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
