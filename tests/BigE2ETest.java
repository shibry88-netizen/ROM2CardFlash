import com.rom2card.core.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * 8GB 级真实包端到端测试（慢，默认单独跑）。
 *
 * 复现 v1.5 真机故障：包里有 3.2GB 的 super，转换后 zip 的 uefi 分区偏移超过 2GB，
 * 旧脚本 $((POFF / BS)) 在 32 位 shell 溢出成负数 → dd: bad -87168。
 * 这里真的生成 3.2GB super、真的转换、真的用 dd 写进 loop 设备。
 */
public class BigE2ETest {
    static int fail = 0;

    static void check(boolean c, String m) {
        System.out.println((c ? "PASS " : "FAIL ") + m);
        if (!c) fail++;
    }

    static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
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

    public static void main(String[] a) throws Exception {
        File root = new File("/tmp/bige2e");
        delete(root);
        File img = new File(root, "images");
        img.mkdirs();

        Random r = new Random(99);
        byte[] boot = new byte[96 * 1024 * 1024];
        r.nextBytes(boot);
        try (FileOutputStream o = new FileOutputStream(new File(img, "boot.img"))) {
            o.write(boot);
        }

        // 3.2GB super：稀疏文件，前 8MB 有内容，其余为 0
        long superSize = 3_200_000_000L;
        File superFile = new File(img, "super.img");
        byte[] head = new byte[8 * 1024 * 1024];
        r.nextBytes(head);
        byte[] tail = new byte[1024 * 1024];
        r.nextBytes(tail);
        try (RandomAccessFile raf = new RandomAccessFile(superFile, "rw")) {
            raf.setLength(superSize);
            raf.seek(0);
            raf.write(head);
            raf.seek(superSize - tail.length);
            raf.write(tail);
        }

        byte[] uefi = new byte[2_842_624];
        r.nextBytes(uefi);
        try (FileOutputStream o = new FileOutputStream(new File(img, "uefi.img"))) {
            o.write(uefi);
        }

        System.out.println("输入准备完成，super=" + superSize);

        File outZip = new File("/tmp/bige2e_card.zip");
        delete(outZip);
        Options opt = new Options();
        opt.verifyAfterFlash = false;
        long t0 = System.currentTimeMillis();
        ConverterEngine.Result res;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(outZip), 1 << 20)) {
            res = ConverterEngine.convert(new CoreTest.FileSource(root), out, opt, new ConverterEngine.Listener() {
                long last = 0;

                @Override
                public void log(String line) {
                    System.out.println("  [engine] " + line);
                }

                @Override
                public void progress(long done, long total) {
                    long now = System.currentTimeMillis();
                    if (now - last > 5000) {
                        last = now;
                        System.out.println("    progress " + (done / 1048576) + " MB");
                    }
                }
            });
        }
        long t1 = System.currentTimeMillis();
        System.out.println("转换耗时 " + ((t1 - t0) / 1000) + "s，zip " + (outZip.length() / 1048576) + " MB");
        check(res.entries.size() == 3, "3 个分区，实际 " + res.entries.size());

        ConverterEngine.EntryInfo se = null, ue = null;
        for (ConverterEngine.EntryInfo e : res.entries) {
            if (e.partition.equals("super")) se = e;
            if (e.partition.equals("uefi")) ue = e;
        }
        check(se != null && ue != null, "super / uefi 都在输出里");
        if (se == null || ue == null) return;
        check(ue.zipOffset > 2L * 1024 * 1024 * 1024, "uefi 偏移超过 2GB: " + ue.zipOffset);

        String script;
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(outZip)) {
            script = new String(readAll(zf.getInputStream(
                    zf.getEntry("META-INF/com/google/android/update-binary"))), StandardCharsets.UTF_8);
        }
        String[] uef = CoreTest.findPartsLine(script, "uefi");
        check(uef != null, "uefi 分区表行存在");
        if (uef != null) {
            long bs = Long.parseLong(uef[3]);
            long skip = Long.parseLong(uef[1]);
            check(bs * skip == ue.zipOffset, "skip*bs 精确等于 zip 偏移 (" + (bs * skip) + ")");
            check(bs * skip > Integer.MAX_VALUE, "字节偏移 " + (bs * skip) + " 已超过 2^31（旧版必溢出区间）");
        }
        check(!script.contains("$((POFF +") && !script.contains("$((POFF /"), "脚本无字节级偏移算术");

        // loop 设备模拟 super(3.2GB) / uefi(2.7MB) / boot(96MB)
        File superLoop = new File("/tmp/bige2e_super.img");
        File uefiLoop = new File("/tmp/bige2e_uefi.img");
        File bootLoop = new File("/tmp/bige2e_boot.img");
        for (File f : new File[]{superLoop, uefiLoop, bootLoop}) delete(f);
        try (RandomAccessFile raf = new RandomAccessFile(superLoop, "rw")) {
            raf.setLength(superSize + 16 * 1024 * 1024);
        }
        try (RandomAccessFile raf = new RandomAccessFile(uefiLoop, "rw")) {
            raf.setLength(uefi.length);
        }
        try (RandomAccessFile raf = new RandomAccessFile(bootLoop, "rw")) {
            raf.setLength(boot.length);
        }
        String ds = sh("losetup", "-f", "--show", superLoop.getAbsolutePath());
        String du = sh("losetup", "-f", "--show", uefiLoop.getAbsolutePath());
        String db = sh("losetup", "-f", "--show", bootLoop.getAbsolutePath());
        System.out.println("loop: " + ds + " " + du + " " + db);
        if (ds.isEmpty() || du.isEmpty() || db.isEmpty()) {
            System.out.println("SKIP: 无法创建 loop 设备");
            return;
        }
        try {
            File parts = new File("/tmp/bige2e_parts");
            delete(parts);
            parts.mkdirs();
            Files.createSymbolicLink(new File(parts, "super").toPath(), Paths.get(ds));
            Files.createSymbolicLink(new File(parts, "uefi").toPath(), Paths.get(du));
            Files.createSymbolicLink(new File(parts, "boot").toPath(), Paths.get(db));

            File sf = new File("/tmp/bige2e_update-binary");
            Files.write(sf.toPath(), script.getBytes(StandardCharsets.UTF_8));

            long t2 = System.currentTimeMillis();
            String out = CoreTest.runScriptWith(new String[]{"busybox", "sh"}, sf, outZip, parts, null);
            long t3 = System.currentTimeMillis();
            String outTail = out.length() > 3000 ? out.substring(out.length() - 3000) : out;
            System.out.println(outTail);
            check(out.contains("Flash completed successfully"), "8GB 包完整刷入（无 dd: bad）");
            check(!out.contains("dd: bad"), "日志中无 dd: bad 负数错误");
            check(!out.contains("SKIP: partition not found"), "super / uefi 分区均找到");
            System.out.println("刷写耗时 " + ((t3 - t2) / 1000) + "s");

            // 校验 super 首尾 1MB
            byte[] got = new byte[1024 * 1024];
            try (RandomAccessFile raf = new RandomAccessFile(ds, "r")) {
                raf.readFully(got);
                check(Arrays.equals(got, Arrays.copyOf(head, got.length)), "super 头部内容正确");
                raf.seek(superSize - got.length);
                raf.readFully(got);
                check(Arrays.equals(got, tail), "super 尾部 1MB 内容正确（说明 3.2GB 全程写入正确）");
            }
            byte[] gotU = new byte[uefi.length];
            try (RandomAccessFile raf = new RandomAccessFile(du, "r")) {
                raf.readFully(gotU);
            }
            check(Arrays.equals(gotU, uefi), "uefi 内容正确（跨越 2GB 偏移后仍精确）");

            byte[] gotB = new byte[boot.length];
            try (RandomAccessFile raf = new RandomAccessFile(db, "r")) {
                raf.readFully(gotB);
            }
            check(Arrays.equals(gotB, boot), "boot 内容正确");
        } finally {
            sh("losetup", "-d", ds);
            sh("losetup", "-d", du);
            sh("losetup", "-d", db);
        }

        // 清理大文件，避免占满磁盘
        delete(outZip);
        delete(superLoop);
        delete(uefiLoop);
        delete(bootLoop);
        delete(root);

        System.out.println(fail == 0 ? "ALL BIG E2E TESTS PASSED" : ("FAILURES: " + fail));
        if (fail > 0) System.exit(1);
    }

    static String sh(String... cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String s = new String(readAll(p.getInputStream()), StandardCharsets.UTF_8).trim();
        p.waitFor();
        return s;
    }
}
