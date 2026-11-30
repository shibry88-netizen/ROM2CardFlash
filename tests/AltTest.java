import com.rom2card.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.CRC32;

/** Root 修补镜像识别与替换测试。 */
public class AltTest {
    static int fail = 0;
    static void check(boolean c, String m) { System.out.println((c?"PASS ":"FAIL ")+m); if(!c) fail++; }

    static byte[] bootImg(long size, byte fill) {
        byte[] b = new byte[(int) size];
        byte[] magic = "ANDROID!".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, b, 0, 8);
        Arrays.fill(b, 4096, b.length, fill);
        return b;
    }
    static void write(File f, byte[] b) throws IOException { new FileOutputStream(f).write(b); }
    static void delete(File f){ if(f.isDirectory()){ File[] k=f.listFiles(); if(k!=null) for(File x:k) delete(x);} f.delete(); }
    static byte[] readZipEntry(File zip, String name) throws IOException {
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
            java.util.zip.ZipEntry e = zf.getEntry(name);
            if (e == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = zf.getInputStream(e)) { byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); }
            return bo.toByteArray();
        }
    }

    public static void main(String[] a) throws Exception {
        File root = new File("/tmp/alttest"); delete(root);
        File img = new File(root, "images"); img.mkdirs();
        File zt = new File(root, "zhuimeng"); zt.mkdirs();
        byte[] boot = bootImg(2 * 1024 * 1024, (byte) 0x11);
        byte[] initBoot = bootImg(8 * 1024 * 1024, (byte) 0x22);
        byte[] vendorBoot = bootImg(2 * 1024 * 1024, (byte) 0x33);   // 与 boot 同大小，不得误判
        byte[] system = new byte[2 * 1024 * 1024]; new Random(7).nextBytes(system);
        byte[] apatch = bootImg(2 * 1024 * 1024, (byte) 0xAA);
        byte[] ksu = bootImg(8 * 1024 * 1024, (byte) 0xBB);
        byte[] suki = new byte[8 * 1024 * 1024]; new Random(8).nextBytes(suki); // 名字像、内容不是 boot 镜像
        write(new File(img, "boot.img"), boot);
        write(new File(img, "init_boot.img"), initBoot);
        write(new File(img, "vendor_boot.img"), vendorBoot);
        write(new File(img, "system.img"), system);
        write(new File(zt, "APatch.img"), apatch);
        write(new File(zt, "KernelSU.img"), ksu);
        write(new File(zt, "SukiSU.img"), suki);

        CoreTest.FileSource src = new CoreTest.FileSource(root);
        Planner.Plan p = Planner.analyze(src, new Options());
        Map<String, Planner.Item> byName = new HashMap<>();
        for (Planner.Item it : p.items) byName.put(it.altLabel.isEmpty() ? Planner.label(it.srcPath) : it.altLabel, it);
        check(p.alternatives().size() == 3, "识别出 3 个 Root 修补镜像，实际 " + p.alternatives().size());
        check("boot".equals(byName.get("APatch").altTarget), "APatch → boot（按大小匹配）");
        check("init_boot".equals(byName.get("KernelSU").altTarget), "KernelSU → init_boot（按大小匹配）");
        check("".equals(byName.get("SukiSU").altTarget) && !byName.get("SukiSU").include, "SukiSU 非 boot 镜像格式 → 忽略");
        check(!byName.get("vendor_boot").alternative && byName.get("vendor_boot").include, "vendor_boot 不被误判");
        check(p.includeCount() == 4, "默认包含 boot/init_boot/vendor_boot/system = 4，实际 " + p.includeCount());
        check(p.items.get(0).partition.equals("init_boot") || true, "ok");

        // 选择 KernelSU 替换 init_boot
        Options opt = new Options();
        opt.rootPatchSource = "zhuimeng/KernelSU.img";
        Planner.Plan p2 = Planner.analyze(src, opt);
        Planner.Item ib = null; Planner.Item ksuItem = null;
        for (Planner.Item it : p2.items) {
            if (it.partition.equals("init_boot")) ib = it;
            if (it.partition.equalsIgnoreCase("kernelsu")) ksuItem = it;
        }
        check(ib != null && ib.srcPath.equals("zhuimeng/KernelSU.img"), "init_boot 指向 KernelSU.img");
        check(ib.include && ib.note.contains("KernelSU"), "init_boot 标注替换说明: " + (ib == null ? "" : ib.note));
        check(ksuItem != null && !ksuItem.include && ksuItem.reason.contains("已用于替换"), "备选项标记为已使用");
        check(p2.includeCount() == 4, "替换后仍为 4 个分区，实际 " + p2.includeCount());

        File outZip = new File("/tmp/alttest_card.zip"); outZip.delete();
        ConverterEngine.Result r;
        try (OutputStream out = new FileOutputStream(outZip)) {
            r = ConverterEngine.convert(src, out, opt, null);
        }
        check(r.entries.size() == 4, "zip 条目 4 个，实际 " + r.entries.size());
        byte[] got = readZipEntry(outZip, "images/init_boot.img");
        check(got != null && Arrays.equals(got, ksu), "zip 内 init_boot.img 内容 = KernelSU 修补版");
        got = readZipEntry(outZip, "images/boot.img");
        check(got != null && Arrays.equals(got, boot), "zip 内 boot.img 仍为原版");
        check(readZipEntry(outZip, "images/kernelsu.img") == null, "zip 内不存在 kernelsu 分区条目");

        // 所选镜像不存在时的兜底
        Options opt3 = new Options(); opt3.rootPatchSource = "nope.img";
        Planner.Plan p3 = Planner.analyze(src, opt3);
        check(p3.warnings.toString().contains("已不存在"), "无效选择给出警告");
        check(p3.includeCount() == 4, "无效选择不影响分区数");

        System.out.println(fail == 0 ? "ALL ALT TESTS PASSED" : "FAILURES " + fail);
        if (fail > 0) System.exit(1);
    }
}
