import com.rom2card.core.*;

import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;

import io.airlift.compress.zstd.ZstdOutputStream;

/**
 * 压缩镜像测试：官改线刷包里 super 常以 super.img.zst 给出（解压后 4GB+）。
 * 必须解压后再打包，并把分区名还原成 super，否则会：
 *   1) 把压缩数据直接写进 super 分区 -> 变砖；
 *   2) 分区名被当成 "super.zst"，recovery 找不到设备分区而跳过。
 */
public class ZstdTest {
    static int fail = 0;

    static void check(boolean c, String m) {
        System.out.println((c ? "PASS " : "FAIL ") + m);
        if (!c) fail++;
    }

    static void write(File f, byte[] b) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }

    static void delete(File f) {
        if (f.isDirectory()) {
            File[] k = f.listFiles();
            if (k != null) for (File x : k) delete(x);
        }
        f.delete();
    }

    static byte[] zstd(byte[] data) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZstdOutputStream z = new ZstdOutputStream(bo)) {
            z.write(data);
        }
        return bo.toByteArray();
    }

    public static void main(String[] a) throws Exception {
        File root = new File("/tmp/zstdtest");
        delete(root);
        File img = new File(root, "images");
        img.mkdirs();

        Random r = new Random(7);
        byte[] superRaw = new byte[3 * 1024 * 1024 + 777];   // 非 4KB 对齐
        r.nextBytes(superRaw);
        byte[] boot = new byte[512 * 1024];
        r.nextBytes(boot);

        write(new File(img, "boot.img"), boot);
        write(new File(img, "super.img.zst"), zstd(superRaw));

        InputSource src = new CoreTest.FileSource(root);
        Planner.Plan plan = Planner.analyze(src, new Options());
        Planner.Item sup = null;
        for (Planner.Item it : plan.items) {
            if (it.partition.equals("super")) sup = it;
        }
        check(sup != null, "super.img.zst 分区名还原为 super");
        if (sup != null) {
            check(sup.compressed, "识别为压缩镜像");
            check(sup.rawSize == superRaw.length, "解压后大小 " + sup.rawSize + " == " + superRaw.length);
            check(sup.include, "super 参与刷写");
        }
        check(plan.includeCount() == 2, "包含 2 个分区，实际 " + plan.includeCount());

        File outZip = new File("/tmp/zstdtest_card.zip");
        delete(outZip);
        ConverterEngine.Result res;
        try (OutputStream out = new FileOutputStream(outZip)) {
            res = ConverterEngine.convert(src, out, new Options(), null);
        }
        ConverterEngine.EntryInfo se = null;
        for (ConverterEngine.EntryInfo e : res.entries) {
            if (e.partition.equals("super")) se = e;
        }
        check(se != null, "输出包含 super");
        if (se != null) {
            check(se.rawSize == superRaw.length, "输出 rawSize = " + superRaw.length);
            check(se.paddedSize == (superRaw.length + 4095) / 4096 * 4096, "4KB 对齐后的长度");
            try (ZipFile zf = new ZipFile(outZip)) {
                byte[] got = readAll(zf.getInputStream(zf.getEntry(se.zipName)));
                check(got.length == se.paddedSize, "zip 条目长度 = paddedSize");
                check(Arrays.equals(Arrays.copyOf(got, superRaw.length), superRaw), "zip 条目内容 = 解压后的镜像");
            }
            String script;
            try (ZipFile zf = new ZipFile(outZip)) {
                script = new String(readAll(zf.getInputStream(
                        zf.getEntry("META-INF/com/google/android/update-binary"))), "UTF-8");
            }
            String[] f = CoreTest.findPartsLine(script, "super");
            check(f != null, "分区表含 super 行");
            if (f != null) {
                long bs = Long.parseLong(f[3]);
                check(bs * Long.parseLong(f[1]) == se.zipOffset, "super skip 常量正确");
                check(bs * Long.parseLong(f[2]) == se.paddedSize, "super count 常量正确");
                check(f[7].equals("3 MB") || f[7].startsWith("3"), "大小显示: " + f[7]);
            }
            check(!script.contains("$((POFF +") && !script.contains("$((POFF /"), "脚本无偏移算术（32 位 shell 溢出防护）");
        }

        // 命名 super.zst.img（部分打包工具这么写）也要还原成 super
        File root2 = new File("/tmp/zstdtest2");
        delete(root2);
        new File(root2, "images").mkdirs();
        write(new File(new File(root2, "images"), "super.zst.img"), zstd(superRaw));
        Planner.Plan p2 = Planner.analyze(new CoreTest.FileSource(root2), new Options());
        boolean named = false;
        for (Planner.Item it : p2.items) if (it.partition.equals("super")) named = true;
        check(named, "super.zst.img 也还原为 super");

        // 损坏的 zstd：必须跳过而不是把垃圾写进分区
        File root3 = new File("/tmp/zstdtest3");
        delete(root3);
        new File(root3, "images").mkdirs();
        byte[] bad = zstd(superRaw);
        byte[] broken = Arrays.copyOf(bad, bad.length / 2);
        write(new File(new File(root3, "images"), "super.img.zst"), broken);
        Planner.Plan p3 = Planner.analyze(new CoreTest.FileSource(root3), new Options());
        Planner.Item badItem = null;
        for (Planner.Item it : p3.items) if (it.partition.equals("super")) badItem = it;
        check(badItem != null && !badItem.include, "损坏的 zst 被跳过");
        check(p3.includeCount() == 0, "损坏时没有可刷分区");

        System.out.println(fail == 0 ? "ALL ZSTD TESTS PASSED" : ("FAILURES: " + fail));
        if (fail > 0) System.exit(1);
    }
}
