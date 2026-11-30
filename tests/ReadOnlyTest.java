import com.rom2card.core.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * 只读分区兜底测试（v3.1）。
 *
 * 真机现场（K90 / SHRP）：勾了 13 个固件分区，前 10 个成功，第 11 个 modem 报
 *   dd: /dev/block/by-name/modem_a: write error: Operation not permitted
 *  1+0 records in 0+0 records out 0 bytes copied
 * 整包中止，排在后面的 tz / qupfw 一个都没刷。
 *
 * EPERM 来自内核的 bdev_read_only 检查，不是空间不足也不是镜像损坏。
 * v3.1 的处理：先 blockdev --setrw 清掉软件只读标记重试一次；
 * 仍然失败且确认 0 字节写入时，非关键分区跳过并继续，关键分区照旧中止。
 */
public class ReadOnlyTest {

    static int fail = 0;

    /** 最小 InputSource：把本地目录当成线刷包树。 */
    static class FileSource implements InputSource {
        final File root;

        FileSource(File root) {
            this.root = root;
        }

        public List<String> listFiles() {
            List<String> out = new ArrayList<>();
            collect(root, "", out);
            return out;
        }

        private void collect(File dir, String rel, List<String> out) {
            File[] kids = dir.listFiles();
            if (kids == null) return;
            Arrays.sort(kids);
            for (File k : kids) {
                String r = rel.isEmpty() ? k.getName() : rel + "/" + k.getName();
                if (k.isDirectory()) collect(k, r, out);
                else out.add(r);
            }
        }

        public boolean exists(String path) {
            return new File(root, path).isFile();
        }

        public long size(String path) {
            return new File(root, path).length();
        }

        public InputStream open(String path) throws IOException {
            return new FileInputStream(new File(root, path));
        }

        public void close() {
        }
    }

    static void check(boolean c, String msg) {
        if (!c) {
            fail++;
            System.out.println("FAIL " + msg);
        } else {
            System.out.println("PASS " + msg);
        }
    }

    static void write(File f, byte[] b) throws Exception {
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
    }

    static void delete(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] cs = f.listFiles();
            if (cs != null) for (File c : cs) delete(c);
        }
        f.delete();
    }

    static String exec(String... cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        }
        p.waitFor();
        return bo.toString("UTF-8").trim();
    }

    static String runScript(File script, File zip, File partsDir) throws Exception {
        return runScript(script, zip, partsDir, null);
    }

    /**
     * extraPath 注入到 PATH 最前面，用来把 blockdev 换成必定失败的假命令，
     * 模拟"只读标记锁在 bootloader 以下、内核解不开"的真机情况。
     */
    static String runScript(File script, File zip, File partsDir, String extraPath) throws Exception {
        List<String> cmd = new ArrayList<>();
        if (extraPath == null) {
            // 正常路径：用 busybox ash，最接近 TWRP / SHRP 的 /sbin/sh
            File bb = new File("/usr/bin/busybox");
            if (bb.canExecute()) cmd.addAll(Arrays.asList("busybox", "sh"));
            else cmd.add("sh");
        } else {
            // 需要让 PATH 上的假 blockdev 生效：busybox ash 会优先用自己的 applet，
            // dash 不会，正好用来触发"只读标记解不开"的分支
            cmd.add("sh");
        }
        cmd.add(script.getAbsolutePath());
        cmd.add("3");
        cmd.add("1");
        cmd.add(zip.getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("ROM2CF_BLOCKDIR", partsDir.getAbsolutePath());
        if (extraPath != null) {
            pb.environment().put("PATH", extraPath + ":" + System.getenv("PATH"));
        }
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        }
        int rc = p.waitFor();
        String s = bo.toString("UTF-8");
        if (rc != 0) s += "\n[exit code " + rc + "]";
        return s;
    }

    public static void main(String[] args) throws Exception {
        // ---- 造一个只有两个分区的包：modem（要模拟只读）+ tz（对照组） ----
        File root = new File("/tmp/rotest");
        delete(root);
        File img = new File(root, "images");
        img.mkdirs();

        byte[] modem = new byte[2 * 1024 * 1024];
        new Random(7).nextBytes(modem);
        byte[] tz = new byte[1024 * 1024];
        new Random(9).nextBytes(tz);
        write(new File(img, "modem.img"), modem);
        write(new File(img, "tz.img"), tz);

        InputSource src = new FileSource(root);
        // modem / tz 属于默认强制跳过的固件分区，必须靠自选分区勾上，
        // 这也正是真机上那个包的形成方式
        Options opt = new Options();
        opt.verifyAfterFlash = true;
        opt.useSelection = true;
        opt.select("modem");
        opt.select("tz");

        Planner.Plan plan = Planner.analyze(src, opt);
        check(plan.items.size() == 2, "识别出 2 个分区，实际 " + plan.items.size());

        File zip = new File("/tmp/rotest_card.zip");
        delete(zip);
        try (OutputStream out = new FileOutputStream(zip)) {
            ConverterEngine.convert(src, out, opt, new ConverterEngine.Listener() {
                @Override
                public void log(String line) {
                }

                @Override
                public void progress(long done, long total) {
                }
            });
        }

        File script = new File("/tmp/rotest_update-binary");
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
            java.util.zip.ZipEntry ze = zf.getEntry("META-INF/com/google/android/update-binary");
            check(ze != null, "输出含 update-binary");
            try (InputStream in = zf.getInputStream(ze)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                Files.write(script.toPath(), bo.toString("UTF-8").getBytes(StandardCharsets.UTF_8));
            }
        }

        // ================= 场景 A：软件只读标记 -> setrw 后重试成功 =================
        System.out.println("\n---- 场景 A：modem 是只读 loop 设备 ----");
        File loopImg = new File("/tmp/rotest_loop.img");
        write(loopImg, new byte[4 * 1024 * 1024]);
        String loopDev = exec("losetup", "--find", "--show", loopImg.getAbsolutePath());
        if (loopDev.isEmpty()) {
            System.out.println("SKIP loop 不可用，跳过场景 A");
        } else {
            try {
                exec("blockdev", "--setro", loopDev);
                String ro = exec("blockdev", "--getro", loopDev);
                check("1".equals(ro), "loop 已设为只读: " + loopDev);

                File pA = new File("/tmp/rotest_parts_a");
                delete(pA);
                pA.mkdirs();
                Files.createSymbolicLink(new File(pA, "modem").toPath(), Paths.get(loopDev));
                write(new File(pA, "tz"), new byte[4 * 1024 * 1024]);

                String outA = runScript(script, zip, pA);
                System.out.println(outA);
                check(outA.contains("partition is write-protected"), "识别出只读分区");
                check(outA.contains("read-only flag cleared, retry OK"), "blockdev --setrw 后重试成功");
                check(outA.contains("Flash completed successfully"), "整包刷完");

                // 校验写入内容
                byte[] got = new byte[modem.length];
                try (InputStream in = new FileInputStream(loopDev)) {
                    int off = 0;
                    while (off < got.length) {
                        int n = in.read(got, off, got.length - off);
                        if (n < 0) break;
                        off += n;
                    }
                }
                check(Arrays.equals(got, modem), "modem 写入内容正确");
            } finally {
                exec("losetup", "-d", loopDev);
            }
        }

        // ================= 场景 B：只读标记解不开 -> 跳过并继续 =================
        System.out.println("\n---- 场景 B：modem 的只读标记解不开（相当于 bootloader 硬件锁） ----");
        File fakeBin = new File("/tmp/rotest_fakebin");
        delete(fakeBin);
        fakeBin.mkdirs();
        File fakeBlockdev = new File(fakeBin, "blockdev");
        write(fakeBlockdev, "#!/bin/sh\nexit 1\n".getBytes(StandardCharsets.UTF_8));
        fakeBlockdev.setExecutable(true);

        File loopImg2 = new File("/tmp/rotest_loop2.img");
        write(loopImg2, new byte[4 * 1024 * 1024]);
        String loopDev2 = exec("losetup", "--find", "--show", loopImg2.getAbsolutePath());
        if (loopDev2.isEmpty()) {
            System.out.println("SKIP loop 不可用，跳过场景 B");
        } else {
            try {
                exec("blockdev", "--setro", loopDev2);
                File pB = new File("/tmp/rotest_parts_b");
                delete(pB);
                pB.mkdirs();
                Files.createSymbolicLink(new File(pB, "modem").toPath(), Paths.get(loopDev2));
                write(new File(pB, "tz"), new byte[4 * 1024 * 1024]);

                String outB = runScript(script, zip, pB, fakeBin.getAbsolutePath());
                System.out.println(outB);
                check(outB.contains("read-only flag is locked below the kernel"), "判定为内核以下的硬锁");
                check(outB.contains("SKIPPED: protected partition, nothing written"), "modem 被跳过");
                check(outB.contains("Flash completed with WARNINGS"), "整包没有中止，带警告完成");
                check(outB.contains("NOT written: modem"), "结尾汇总列出 modem");
                check(!outB.contains("dd failed on tz"), "后面的 tz 没有被连带中止");

                byte[] tzGot = java.nio.file.Files.readAllBytes(new File(pB, "tz").toPath());
                check(Arrays.equals(Arrays.copyOf(tzGot, tz.length), tz), "tz 正常写入");
            } finally {
                exec("losetup", "-d", loopDev2);
            }
        }

        // ================= 场景 C：关键分区失败必须中止 =================
        System.out.println("\n---- 场景 C：关键分区（boot）失败必须中止 ----");
        File loopImg3 = new File("/tmp/rotest_loop3.img");
        write(loopImg3, new byte[4 * 1024 * 1024]);
        String loopDev3 = exec("losetup", "--find", "--show", loopImg3.getAbsolutePath());

        // 造一个只有 boot 的包
        File root2 = new File("/tmp/rotest2");
        delete(root2);
        File img2 = new File(root2, "images");
        img2.mkdirs();
        write(new File(img2, "boot.img"), modem);
        InputSource src2 = new FileSource(root2);
        Options opt2 = new Options();
        opt2.verifyAfterFlash = true;
        opt2.useSelection = true;
        opt2.select("boot");
        Planner.Plan plan2 = Planner.analyze(src2, opt2);
        File zip2 = new File("/tmp/rotest2_card.zip");
        delete(zip2);
        try (OutputStream out = new FileOutputStream(zip2)) {
            ConverterEngine.convert(src2, out, opt2, new ConverterEngine.Listener() {
                @Override
                public void log(String line) {
                }

                @Override
                public void progress(long done, long total) {
                }
            });
        }
        File script2 = new File("/tmp/rotest2_update-binary");
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip2)) {
            try (InputStream in = zf.getInputStream(
                    zf.getEntry("META-INF/com/google/android/update-binary"))) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                Files.write(script2.toPath(), bo.toString("UTF-8").getBytes(StandardCharsets.UTF_8));
            }
        }

        if (loopDev3.isEmpty()) {
            System.out.println("SKIP loop 不可用，跳过场景 C");
        } else {
            try {
                exec("blockdev", "--setro", loopDev3);
                File pC2 = new File("/tmp/rotest_parts_c2");
                delete(pC2);
                pC2.mkdirs();
                Files.createSymbolicLink(new File(pC2, "boot").toPath(), Paths.get(loopDev3));
                String outC = runScript(script2, zip2, pC2, fakeBin.getAbsolutePath());
                System.out.println(outC);
                check(outC.contains("boot is a boot/system partition"), "boot 被识别为关键分区");
                check(outC.contains("dd failed on boot"), "关键分区失败仍然中止");
                check(!outC.contains("SKIPPED: protected partition"), "关键分区不会被跳过");
            } finally {
                exec("losetup", "-d", loopDev3);
            }
        }

        System.out.println();
        if (fail == 0) {
            System.out.println("ALL READONLY TESTS PASSED");
        } else {
            System.out.println(fail + " TEST(S) FAILED");
            System.exit(1);
        }
    }
}
