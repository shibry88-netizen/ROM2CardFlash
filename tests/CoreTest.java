import com.rom2card.core.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

/** 端到端测试：构造线刷包 -> 转换 -> 校验 zip -> 用 sh 模拟 Recovery 执行 update-binary 刷入假分区。 */
public class CoreTest {

    static int fail = 0;
    static Random rnd = new Random(1234);

    static void check(boolean c, String msg) {
        if (!c) {
            fail++;
            System.out.println("FAIL " + msg);
        } else {
            System.out.println("PASS " + msg);
        }
    }

    static String hex(byte[] b) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    static String md5File(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return hex(md.digest());
    }

    static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        rnd.nextBytes(b);
        return b;
    }

    static void le32(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff);
        o.write((v >>> 8) & 0xff);
        o.write((v >>> 16) & 0xff);
        o.write((v >>> 24) & 0xff);
    }

    static void le16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff);
        o.write((v >>> 8) & 0xff);
    }

    /** 构造 sparse 镜像：RAW(1MB) + FILL(512KB) + DONT_CARE(512KB) + RAW(512KB)，block 4096 */
    static byte[] buildSparse() {
        int bs = 4096;
        byte[] raw1 = randomBytes(256 * bs);
        byte[] fillPat = {(byte) 0xAA, 0x55, (byte) 0xC3, 0x11};
        byte[] raw2 = randomBytes(128 * bs);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long totalBlocks = 256 + 128 + 128 + 128;
        le32(out, 0xed26ff3a);
        le16(out, 1);
        le16(out, 0);
        le16(out, 28);
        le16(out, 12);
        le32(out, bs);
        le32(out, (int) totalBlocks);
        le32(out, 4);
        le32(out, 0);

        // RAW 256 blocks
        le16(out, 0xcac1);
        le16(out, 0);
        le32(out, 256);
        le32(out, 12 + raw1.length);
        out.write(raw1, 0, raw1.length);
        // FILL 128 blocks
        le16(out, 0xcac2);
        le16(out, 0);
        le32(out, 128);
        le32(out, 16);
        out.write(fillPat, 0, 4);
        // DONT_CARE 128 blocks
        le16(out, 0xcac3);
        le16(out, 0);
        le32(out, 128);
        le32(out, 12);
        // RAW 128 blocks
        le16(out, 0xcac1);
        le16(out, 0);
        le32(out, 128);
        le32(out, 12 + raw2.length);
        out.write(raw2, 0, raw2.length);

        // 期望 raw
        ByteArrayOutputStream exp = new ByteArrayOutputStream();
        exp.write(raw1, 0, raw1.length);
        for (int i = 0; i < 128 * bs; i += 4) exp.write(fillPat, 0, 4);
        exp.write(new byte[128 * bs], 0, 128 * bs);
        exp.write(raw2, 0, raw2.length);
        expectedSparseRaw = exp.toByteArray();
        return out.toByteArray();
    }

    static byte[] expectedSparseRaw;

    public static void main(String[] args) throws Exception {
        File root = new File("/tmp/romtest");
        delete(root);
        File imgDir = new File(root, "images");
        imgDir.mkdirs();

        byte[] boot = randomBytes(2 * 1024 * 1024 + 123);
        byte[] systemSparse = buildSparse();
        byte[] vendor = randomBytes(4 * 1024 * 1024);
        byte[] userdata = randomBytes(1024 * 1024);
        byte[] recovery = randomBytes(1024 * 1024);
        byte[] vbmeta = randomBytes(64 * 1024);
        byte[] dtbo = randomBytes(300 * 1024);

        write(new File(imgDir, "boot.img"), boot);
        write(new File(imgDir, "system.img"), systemSparse);
        write(new File(imgDir, "vendor.img"), vendor);
        write(new File(imgDir, "userdata.img"), userdata);
        write(new File(imgDir, "recovery.img"), recovery);
        write(new File(imgDir, "vbmeta.img"), vbmeta);
        write(new File(imgDir, "dtbo.img"), dtbo);

        String bat = ""
                + "@echo off\r\n"
                + "set CURRENT_ANTI_VER=4\r\n"
                + "fastboot %* flash boot images\\boot.img\r\n"
                + "fastboot flash system images\\system.img\r\n"
                + "fastboot flash vendor images\\vendor.img\r\n"
                + "fastboot flash dtbo images\\dtbo.img\r\n"
                + "fastboot flash vbmeta images\\vbmeta.img\r\n"
                + "fastboot flash recovery images\\recovery.img\r\n"
                + "fastboot erase userdata\r\n"
                + "fastboot flash userdata images\\userdata.img\r\n"
                + "fastboot flash xbl images\\nonexistent.img\r\n"
                + "fastboot reboot\r\n";
        write(new File(root, "flash_all.bat"), bat.getBytes(StandardCharsets.ISO_8859_1));

        InputSource src = new FileSource(root);
        Options opt = new Options();
        opt.wipeData = true;
        opt.includeRecovery = false;
        opt.verifyAfterFlash = true;

        Planner.Plan plan = Planner.analyze(src, opt);
        System.out.println("script=" + plan.scriptPath + " items=" + plan.items.size()
                + " include=" + plan.includeCount());
        check(plan.scriptPath.equals("flash_all.bat"), "脚本定位");
        check(plan.includeCount() == 6, "包含分区数=6 (boot,system,vendor,dtbo,vbmeta,userdata)，实际 " + plan.includeCount());

        Planner.Item system = null;
        for (Planner.Item it : plan.items) {
            if (it.partition.equals("system")) system = it;
            if (it.partition.equals("recovery")) check(!it.include, "recovery 默认跳过");
            if (it.partition.equals("userdata")) check(it.include, "wipeData=true 时 userdata 包含");
        }
        check(system != null && system.sparse, "system sparse 探测");
        check(system != null && system.rawSize == expectedSparseRaw.length,
                "sparse raw 大小 " + (system == null ? -1 : system.rawSize) + " vs " + expectedSparseRaw.length);

        File outZip = new File("/tmp/romtest_card.zip");
        delete(outZip);
        ConverterEngine.Result res;
        try (OutputStream out = new FileOutputStream(outZip)) {
            res = ConverterEngine.convert(src, out, opt, new ConverterEngine.Listener() {
                @Override
                public void log(String line) {
                    System.out.println("  [engine] " + line);
                }

                @Override
                public void progress(long done, long total) {
                }
            });
        }
        check(res.entries.size() == 6, "输出条目数=6，实际 " + res.entries.size());

        // 校验 zip 内容
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(outZip)) {
            for (ConverterEngine.EntryInfo e : res.entries) {
                java.util.zip.ZipEntry ze = zf.getEntry(e.zipName);
                check(ze != null, "zip 条目存在 " + e.zipName);
                byte[] got = readAll(zf.getInputStream(ze));
                byte[] want = expectFor(e.partition, boot, vendor, userdata, vbmeta, dtbo);
                check(got.length == e.paddedSize, e.partition + " zip 大小 " + got.length + " vs " + e.paddedSize);
                check(Arrays.equals(Arrays.copyOf(got, want.length), want), e.partition + " 内容一致");
                check(md5Hex(got).equals(e.md5), e.partition + " md5 记录正确");
            }
        }
        check(zfHasEntry(outZip, "META-INF/com/google/android/update-binary"), "update-binary 存在");
        check(zfHasEntry(outZip, "META-INF/com/google/android/updater-script"), "updater-script 存在");

        // ---- 电脑端 fastboot 线刷脚本 ----
        check(zfHasEntry(outZip, FastbootScriptGenerator.BAT_NAME), "flash_all.bat 存在");
        check(zfHasEntry(outZip, FastbootScriptGenerator.SH_NAME), "flash_all.sh 存在");
        check(zfHasEntry(outZip, FastbootScriptGenerator.README_NAME), "README.txt 存在");
        String fbBat = readEntry(outZip, FastbootScriptGenerator.BAT_NAME);
        String fbSh = readEntry(outZip, FastbootScriptGenerator.SH_NAME);
        String fbReadme = readEntry(outZip, FastbootScriptGenerator.README_NAME);
        for (String line : fbBat.split("\r?\n")) {
            String t = line.trim().toLowerCase(Locale.ROOT);
            if (t.startsWith("rem") || t.startsWith("::") || t.isEmpty()) continue;
            check(!(t.contains("oem lock") || t.contains("flashing lock")), "bat 无未注释的回锁指令: " + line);
        }
        for (String line : fbSh.split("\n")) {
            String t = line.trim().toLowerCase(Locale.ROOT);
            if (t.startsWith("#") || t.isEmpty()) continue;
            check(!(t.contains("oem lock") || t.contains("flashing lock")), "sh 无未注释的回锁指令: " + line);
        }
        check(!fbBat.replace("\r\n", "").contains("\n"), "bat 全部为 CRLF 行尾");
        check(!fbSh.contains("\r"), "sh 全部为 LF 行尾");
        check(fbBat.contains("fastboot flash boot \"..\\images\\boot.img\""), "bat 刷 boot");
        check(fbBat.contains("fastboot reboot fastboot"), "bat 进入 fastbootd 刷逻辑分区");
        check(fbBat.contains("fastboot flash system \"..\\images\\system.img\""), "bat 刷 system");
        check(fbBat.contains("fastboot flash userdata \"..\\images\\userdata.img\""), "bat wipeData=true 时刷 userdata");
        check(fbBat.contains("Data will NOT be wiped") == false, "bat wipeData=true 时不显示 Data 保留");
        check(fbReadme.contains("不回锁 BL") && fbReadme.contains("userdata"), "README 含回锁与 Data 说明");
        check(res.fastbootScript, "Result.fastbootScript=true");

        // 用假 fastboot 实际执行 .sh，校验刷写顺序
        File pcDir = new File("/tmp/romtest_pc/pc_fastboot");
        delete(pcDir.getParentFile());
        pcDir.mkdirs();
        new File(pcDir, "../images").mkdirs();
        for (ConverterEngine.EntryInfo e : res.entries) {
            File img = new File(pcDir, "../" + e.zipName);
            img.getParentFile().mkdirs();
            byte[] data = new byte[(int) e.paddedSize];
            new Random(e.paddedSize).nextBytes(data);
            write(img, data);
        }
        write(new File(pcDir, "flash_all.sh"), fbSh.getBytes(StandardCharsets.UTF_8));
        File bin = new File("/tmp/romtest_pc/bin");
        bin.mkdirs();
        String fake = "#!/bin/sh\n"
                + "if [ \"$1\" = devices ]; then echo \"FAKESERIAL fastboot\"; exit 0; fi\n"
                + "echo \"$@\" >> /tmp/romtest_pc/fastboot.log\n"
                + "exit 0\n";
        write(new File(bin, "fastboot"), fake.getBytes(StandardCharsets.UTF_8));
        write(new File(bin, "sleep"), "#!/bin/sh\nexit 0\n".getBytes(StandardCharsets.UTF_8));
        write(new File(bin, "truncate"), "#!/bin/sh\nexit 0\n".getBytes(StandardCharsets.UTF_8));
        new File(bin, "fastboot").setExecutable(true);
        new File(bin, "sleep").setExecutable(true);
        new File(bin, "truncate").setExecutable(true);
        new File(pcDir, "flash_all.sh").setExecutable(true);
        ProcessBuilder pb0 = new ProcessBuilder("sh", "-n", new File(pcDir, "flash_all.sh").getAbsolutePath());
        pb0.redirectErrorStream(true);
        Process pr0 = pb0.start();
        String synOut = new String(readAll(pr0.getInputStream()), StandardCharsets.UTF_8);
        check(pr0.waitFor() == 0, "sh 语法检查通过: " + synOut.trim());

        ProcessBuilder pb = new ProcessBuilder("sh", new File(pcDir, "flash_all.sh").getAbsolutePath());
        pb.environment().put("PATH", bin.getAbsolutePath() + ":" + System.getenv("PATH"));
        pb.redirectErrorStream(true);
        Process pr = pb.start();
        String out = new String(readAll(pr.getInputStream()), StandardCharsets.UTF_8);
        check(pr.waitFor() == 0, "假 fastboot 执行 .sh 成功: " + out);
        String log = new String(Files.readAllBytes(new File("/tmp/romtest_pc/fastboot.log").toPath()), StandardCharsets.UTF_8);
        String[] expectedOrder = {
            "flash boot ../images/boot.img",
            "flash dtbo ../images/dtbo.img",
            "flash vbmeta ../images/vbmeta.img",
            "flash userdata ../images/userdata.img",
            "reboot fastboot",
            "flash system ../images/system.img",
            "flash vendor ../images/vendor.img",
            "reboot"
        };
        int pos = 0;
        for (String exp : expectedOrder) {
            int idx = log.indexOf(exp, pos);
            check(idx >= 0, "fastboot 调用顺序包含: " + exp + "\nLOG:\n" + log);
            if (idx >= 0) pos = idx + exp.length();
        }
        check(!log.contains("lock"), "执行日志无回锁");
        check(!log.contains("recovery"), "执行日志无 recovery 刷写");

        // 校验 update-binary 内偏移与实际一致
        String script = readEntry(outZip, "META-INF/com/google/android/update-binary");
        check(script.contains("#!/sbin/sh"), "shebang");
        check(script.contains("system|"), "分区表含 system");
        // 脚本里不能再出现偏移级别的算术：32 位 shell 会把 3.6GB 算成负数
        check(!script.contains("$((POFF +") && !script.contains("$((POFF /"), "脚本不对 zip 偏移做算术");
        check(!script.contains("$((PSIZE %") && !script.contains("$((PSIZE /"), "脚本不对写入长度做算术");
        for (ConverterEngine.EntryInfo e : res.entries) {
            String[] f = findPartsLine(script, e.partition);
            check(f != null, "分区表行存在: " + e.partition);
            if (f == null) continue;
            long bs = Long.parseLong(f[3]);
            long skip = Long.parseLong(f[1]);
            long cnt = Long.parseLong(f[2]);
            check(bs * skip == e.zipOffset, e.partition + " skip*bs = zipOffset (" + (bs * skip) + ")");
            check(bs * cnt == e.paddedSize, e.partition + " cnt*bs = paddedSize (" + (bs * cnt) + ")");
            check(f[8].equals(e.md5), e.partition + " md5 记录正确");
        }
        // 偏移真的指向 zip 数据：读 zip 该偏移的字节应等于镜像首字节
        try (RandomAccessFile raf = new RandomAccessFile(outZip, "r")) {
            for (ConverterEngine.EntryInfo e : res.entries) {
                byte[] want = expectFor(e.partition, boot, vendor, userdata, vbmeta, dtbo);
                raf.seek(e.zipOffset);
                byte[] head = new byte[Math.min(4096, want.length)];
                raf.readFully(head);
                check(Arrays.equals(head, Arrays.copyOf(want, head.length)), "zip 偏移数据正确: " + e.partition);
            }
        }

        // 提取 update-binary
        File scriptFile = new File("/tmp/update-binary-test.sh");
        write(scriptFile, script.getBytes(StandardCharsets.UTF_8));

        // 模拟刷入：非 A/B，假分区目录
        File parts = new File("/tmp/fakeparts");
        delete(parts);
        parts.mkdirs();
        String[] names = {"boot", "system", "vendor", "dtbo", "vbmeta", "userdata", "recovery"};
        for (String n : names) {
            File f = new File(parts, n);
            write(f, new byte[12 * 1024 * 1024]);
        }
        String output = runScript(scriptFile, outZip, parts, null);
        System.out.println(output);
        check(output.contains("Flash completed successfully"), "模拟刷入成功");
        check(res.skipped.toString().contains("xbl"), "不存在的 xbl 镜像被跳过: " + res.skipped);
        check(output.contains("MD5 OK"), "刷入后 MD5 校验");
        for (ConverterEngine.EntryInfo e : res.entries) {
            byte[] got = Files.readAllBytes(new File(parts, e.partition).toPath());
            byte[] want = expectFor(e.partition, boot, vendor, userdata, vbmeta, dtbo);
            check(Arrays.equals(Arrays.copyOf(got, want.length), want), "模拟分区写入正确: " + e.partition);
        }
        byte[] rec = Files.readAllBytes(new File(parts, "recovery").toPath());
        boolean recUntouched = true;
        for (byte b : rec) if (b != 0) {
            recUntouched = false;
            break;
        }
        check(recUntouched, "recovery 未被写入");

        // 用 busybox ash（更接近 Recovery 环境）再跑一遍非 A/B 场景
        File partsBb = new File("/tmp/fakeparts_bb");
        delete(partsBb);
        partsBb.mkdirs();
        for (String n : names) write(new File(partsBb, n), new byte[12 * 1024 * 1024]);
        File bb = new File("/usr/bin/busybox");
        if (bb.canExecute()) {
            String outBb = runScriptWith(new String[]{"busybox", "sh"}, scriptFile, outZip, partsBb, null);
            System.out.println(outBb);
            check(outBb.contains("Flash completed successfully"), "busybox ash 模拟刷入成功: " + (outBb.contains("Flash completed") ? "" : outBb));
            check(outBb.contains("MD5 OK"), "busybox ash MD5 校验");
            check(outBb.contains("Log: "), "busybox ash 日志落盘提示");
            check(new File(outZip.getAbsolutePath() + ".rom2cf.log").isFile(), "日志文件已生成");
            // 复现真机问题：日志路径不可写（Recovery 用 /sideload/package.zip，
            // 位于只读 rootfs）。把 "<zip>.rom2cf.log" 建成目录即可让写入必然失败。
            File blockDir = new File(outZip.getAbsolutePath() + ".rom2cf.log");
            delete(blockDir);
            blockDir.mkdirs();
            new File("/tmp/rom2cf.log").delete();
            String outRoLog = runScriptWith(new String[]{"busybox", "sh"}, scriptFile, outZip, partsBb, null);
            System.out.println(outRoLog);
            check(outRoLog.contains("Flash completed successfully"), "日志不可写时仍能刷完（不再 exit 1）");
            check(!outRoLog.contains("Read-only") && !outRoLog.contains("can't create"),
                    "日志不可写时不报错: " + outRoLog);
            check(outRoLog.contains("/tmp/rom2cf.log"), "自动改用 /tmp/rom2cf.log");
            check(new File("/tmp/rom2cf.log").isFile(), "/tmp/rom2cf.log 已生成");
            blockDir.delete();

            // 模拟 dd 失败：分区位置是目录，dd 无法写入
            File partsRo = new File("/tmp/fakeparts_ro");
            delete(partsRo);
            partsRo.mkdirs();
            for (String n : names) new File(partsRo, n).mkdirs();
            String outRo = runScript(scriptFile, outZip, partsRo, null);
            check(outRo.contains("[exit code 1]") && outRo.contains("dd failed on boot"), "dd 失败时退出码 1 并指出分区: " + outRo);
            check(outRo.contains("target:") && outRo.contains("dd:"), "dd 失败时输出诊断信息");
        } else {
            System.out.println("SKIP busybox tests (busybox not installed)");
        }

        // 模拟 A/B：分区名带 _a 后缀，slot=_a
        File partsAb = new File("/tmp/fakeparts_ab");
        delete(partsAb);
        partsAb.mkdirs();
        for (String n : names) {
            if (n.equals("recovery")) continue;
            write(new File(partsAb, n + "_a"), new byte[12 * 1024 * 1024]);
        }
        String outAb = runScript(scriptFile, outZip, partsAb, "_a");
        System.out.println(outAb);
        check(outAb.contains("Active slot: _a"), "A/B 槽位识别");
        check(outAb.contains("Flash completed successfully"), "A/B 模拟刷入成功");
        for (ConverterEngine.EntryInfo e : res.entries) {
            byte[] got = Files.readAllBytes(new File(partsAb, e.partition + "_a").toPath());
            byte[] want = expectFor(e.partition, boot, vendor, userdata, vbmeta, dtbo);
            check(Arrays.equals(Arrays.copyOf(got, want.length), want), "A/B 写入正确: " + e.partition);
        }

        // 无脚本模式
        File root2 = new File("/tmp/romtest_noscript");
        delete(root2);
        new File(root2, "x").mkdirs();
        write(new File(root2, "boot.img"), boot);
        write(new File(root2, "vendor.img"), vendor);
        InputSource src2 = new FileSource(root2);
        Planner.Plan plan2 = Planner.analyze(src2, new Options());
        check(plan2.guessedFromNames, "无脚本时按文件名推断");
        check(plan2.includeCount() == 2, "无脚本包含 2 个分区，实际 " + plan2.includeCount());

        System.out.println(fail == 0 ? "ALL TESTS PASSED" : ("FAILURES: " + fail));
        if (fail > 0) System.exit(1);
    }

    static String runScript(File script, File zip, File partsDir, String slot) throws Exception {
        return runScriptWith(new String[]{"sh"}, script, zip, partsDir, slot);
    }

    /** 从 update-binary 的分区表里取出某个分区的字段。 */
    static String[] findPartsLine(String script, String partition) {
        for (String line : script.split("\n")) {
            if (!line.startsWith(partition + "|")) continue;
            String[] f = line.split("\\|", -1);
            if (f.length == 9) return f;
        }
        return null;
    }

    static String runScriptWith(String[] shell, File script, File zip, File partsDir, String slot) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.addAll(Arrays.asList(shell));
        cmd.add(script.getAbsolutePath());
        cmd.add("3");
        cmd.add("1");
        cmd.add(zip.getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("ROM2CF_BLOCKDIR", partsDir.getAbsolutePath());
        if (slot != null) pb.environment().put("ROM2CF_SLOT", slot);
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

    static byte[] expectFor(String part, byte[] boot, byte[] vendor, byte[] userdata,
                            byte[] vbmeta, byte[] dtbo) {
        switch (part) {
            case "boot":
                return boot;
            case "system":
                return expectedSparseRaw;
            case "vendor":
                return vendor;
            case "userdata":
                return userdata;
            case "vbmeta":
                return vbmeta;
            case "dtbo":
                return dtbo;
            default:
                return new byte[0];
        }
    }

    static String md5Hex(byte[] b) throws Exception {
        return hex(MessageDigest.getInstance("MD5").digest(b));
    }

    static boolean zfHasEntry(File zip, String name) throws IOException {
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
            return zf.getEntry(name) != null;
        }
    }

    static String readEntry(File zip, String name) throws IOException {
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
            return new String(readAll(zf.getInputStream(zf.getEntry(name))), StandardCharsets.UTF_8);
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

    static void write(File f, byte[] data) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(data);
        }
    }

    static void delete(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) delete(k);
        }
        f.delete();
    }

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
}
