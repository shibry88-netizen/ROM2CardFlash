import com.rom2card.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * 小分区（比 64KB 还小）刷写测试。
 * 真机现场：soccp_dcd_a 只有 24576 字节，旧版按 64KB 补齐写入 → ENOSPC。
 * 这里用 loop 设备做出"容量固定"的分区，才能真正复现 ENOSPC。
 */
public class SmallPartTest {
    static int fail = 0;
    static void check(boolean c, String m) { System.out.println((c?"PASS ":"FAIL ")+m); if(!c) fail++; }
    static void write(File f, byte[] b) throws IOException { try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); } }
    static void delete(File f){ if(f.isDirectory()){ File[] k=f.listFiles(); if(k!=null) for(File x:k) delete(x);} f.delete(); }

    static String sh(String... cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while ((n = p.getInputStream().read(buf)) > 0) bo.write(buf, 0, n);
        p.waitFor();
        return bo.toString("UTF-8").trim();
    }

    public static void main(String[] a) throws Exception {
        File root = new File("/tmp/smalltest"); delete(root);
        File img = new File(root, "images"); img.mkdirs();
        Random r = new Random(11);
        byte[] small = new byte[20000];  r.nextBytes(small);   // 20KB，补齐后 20480
        byte[] odd   = new byte[19968];  r.nextBytes(odd);     // 19900，用于触发尾部裁剪
        byte[] boot  = new byte[1024 * 1024]; r.nextBytes(boot);
        write(new File(img, "soccp_dcd.img"), small);
        write(new File(img, "pdp.img"), odd);
        write(new File(img, "boot.img"), boot);

        Planner.Plan plan = Planner.analyze(new CoreTest.FileSource(root), new Options());
        check(plan.includeCount() == 3, "3 个分区参与刷写，实际 " + plan.includeCount());
        for (Planner.Item it : plan.items) {
            if (it.partition.equals("soccp_dcd")) check(it.paddedSize() == 20480, "soccp_dcd 补齐到 4KB = 20480，实际 " + it.paddedSize());
            if (it.partition.equals("pdp")) check(it.paddedSize() == 20480, "pdp 补齐到 4KB = 20480，实际 " + it.paddedSize());
        }

        File outZip = new File("/tmp/smalltest_card.zip"); outZip.delete();
        Options opt = new Options();
        opt.verifyAfterFlash = true;
        try (OutputStream out = new FileOutputStream(outZip)) { ConverterEngine.convert(new CoreTest.FileSource(root), out, opt, null); }

        // 用 loop 设备造出固定容量的"分区"
        File loopSoc = new File("/tmp/loop_soc.img"), loopPdp = new File("/tmp/loop_pdp.img"), loopBoot = new File("/tmp/loop_boot.img");
        for (File f : new File[]{loopSoc, loopPdp, loopBoot}) f.delete();
        try (RandomAccessFile raf = new RandomAccessFile(loopSoc, "rw")) { raf.setLength(24576); }   // 24KB，真机同尺寸
        try (RandomAccessFile raf = new RandomAccessFile(loopPdp, "rw")) { raf.setLength(19968); }   // 非 4KB 对齐（但 512 对齐），触发裁剪
        try (RandomAccessFile raf = new RandomAccessFile(loopBoot, "rw")) { raf.setLength(2 * 1024 * 1024); }

        String devSoc = sh("losetup", "-f", "--show", loopSoc.getAbsolutePath());
        String devPdp = sh("losetup", "-f", "--show", loopPdp.getAbsolutePath());
        String devBoot = sh("losetup", "-f", "--show", loopBoot.getAbsolutePath());
        System.out.println("loop: " + devSoc + " " + devPdp + " " + devBoot);
        if (devSoc.isEmpty() || devPdp.isEmpty() || devBoot.isEmpty()) {
            System.out.println("SKIP: 无法创建 loop 设备");
            return;
        }
        try {
            File parts = new File("/tmp/smallparts"); delete(parts); parts.mkdirs();
            Files.createSymbolicLink(new File(parts, "soccp_dcd").toPath(), Paths.get(devSoc));
            Files.createSymbolicLink(new File(parts, "pdp").toPath(), Paths.get(devPdp));
            Files.createSymbolicLink(new File(parts, "boot").toPath(), Paths.get(devBoot));

            // 提取 update-binary
            File scriptFile = new File("/tmp/small_update-binary");
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(outZip)) {
                try (InputStream in = zf.getInputStream(zf.getEntry("META-INF/com/google/android/update-binary"));
                     OutputStream o = new FileOutputStream(scriptFile)) {
                    byte[] b = new byte[65536]; int n;
                    while ((n = in.read(b)) > 0) o.write(b, 0, n);
                }
            }

            String out = CoreTest.runScriptWith(new String[]{"busybox", "sh"}, scriptFile, outZip, parts, null);
            System.out.println(out);
            check(out.contains("Flash completed successfully"), "24KB 小分区不再 ENOSPC，整包刷完");
            check(out.contains("MD5 OK"), "小分区 MD5 校验通过");
            check(out.contains("padding trimmed"), "非对齐分区触发尾部裁剪提示");
            check(!out.contains("No space left"), "日志中无 No space left");
            check(out.contains("20 KB"), "小分区按 KB 显示而不是 0 MB");

            // 内容核对
            byte[] gotSoc = new byte[24576];
            try (RandomAccessFile raf = new RandomAccessFile(devSoc, "r")) { raf.readFully(gotSoc); }
            check(Arrays.equals(Arrays.copyOf(gotSoc, small.length), small), "soccp_dcd 内容正确（前 20KB）");
            boolean tailZero = true;
            for (int i = small.length; i < gotSoc.length; i++) if (gotSoc[i] != 0) tailZero = false;
            check(tailZero, "soccp_dcd 尾部为 0（补齐）");
        } finally {
            sh("losetup", "-d", devSoc);
            sh("losetup", "-d", devPdp);
            sh("losetup", "-d", devBoot);
        }
        System.out.println(fail == 0 ? "ALL SMALLPART TESTS PASSED" : "FAILURES " + fail);
        if (fail > 0) System.exit(1);
    }
}
