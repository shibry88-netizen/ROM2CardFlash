import com.rom2card.core.*;
import com.rom2card.flash.ArchiveExtractor;

import java.io.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 零解压直读（ArchiveExtractor.ZipSource）与解压后按文件读（FileSource）必须完全等价。
 *
 * 这条路径是 8GB 包"分析瞬间完成"的基础：App 用 /proc/self/fd 把 SAF 的 Uri 变成
 * ZipFile，不再把 8GB 解到缓存。测试里直接按文件构造，覆盖同样的读取语义。
 */
public class ZipSourceTest {

    static int fail = 0;
    static Random rnd = new Random(77);

    static void check(boolean c, String msg) {
        if (!c) {
            fail++;
            System.out.println("FAIL " + msg);
        } else {
            System.out.println("PASS " + msg);
        }
    }

    static byte[] sparseOf(byte[] data) throws IOException {
        int bs = 4096;
        int blocks = data.length / bs;

        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le32(o, 0xed26ff3a);
        le16(o, 1);
        le16(o, 0);
        le16(o, 28);
        le16(o, 12);
        le32(o, bs);
        le32(o, blocks);
        le32(o, 1);
        le32(o, 0);
        le16(o, 0xcac1);
        le16(o, 0);
        le32(o, blocks);
        le32(o, blocks * bs + 12);   // total_sz 含 12 字节 chunk header
        o.write(data);
        return o.toByteArray();
    }

    static byte[] boot() {
        byte[] b = new byte[64 * 1024];
        rnd.nextBytes(b);
        byte[] m = "ANDROID!".getBytes();
        System.arraycopy(m, 0, b, 0, m.length);
        return b;
    }

    public static void main(String[] args) throws Exception {
        File base = new File("/tmp/ziptest");
        delete(base);
        File pack = new File(base, "pack");
        pack.mkdirs();

        write(new File(pack, "flash_all.sh"),
                "fastboot flash boot boot.img\nfastboot flash dtbo dtbo.img\n".getBytes("UTF-8"));
        write(new File(pack, "boot.img"), boot());
        final byte[] dtboRaw = new byte[96 * 4096];
        rnd.nextBytes(dtboRaw);
        Arrays.fill(dtboRaw, 0, dtboRaw.length / 4, (byte) 0);
        write(new File(pack, "dtbo.img"), sparseOf(dtboRaw));
        write(new File(pack, "vbmeta.img"), new byte[8 * 1024]);

        File zip = new File(base, "pack.zip");
        try (ZipOutputStream zo = new ZipOutputStream(new FileOutputStream(zip))) {
            for (String n : new String[]{"flash_all.sh", "boot.img", "dtbo.img", "vbmeta.img"}) {
                zo.putNextEntry(new ZipEntry(n));
                try (InputStream in = new FileInputStream(new File(pack, n))) {
                    byte[] b = new byte[65536];
                    int r;
                    while ((r = in.read(b)) > 0) zo.write(b, 0, r);
                }
                zo.closeEntry();
            }
        }

        // 1) 两种来源的分析结果必须一致
        ArchiveExtractor.FileSource fs = new ArchiveExtractor.FileSource(pack);
        ArchiveExtractor.ZipSource zs = new ArchiveExtractor.ZipSource(zip);
        Planner.Plan a = Planner.analyze(fs, new Options());
        Planner.Plan b = Planner.analyze(zs, new Options());

        check(a.items.size() == b.items.size(), "两种来源分区数一致 (" + a.items.size() + ")");
        Map<String, Planner.Item> m = new HashMap<>();
        for (Planner.Item it : a.items) m.put(it.partition, it);
        for (Planner.Item it : b.items) {
            Planner.Item ref = m.get(it.partition);
            check(ref != null, "分区存在: " + it.partition);
            if (ref != null) {
                check(ref.rawSize == it.rawSize, "rawSize 一致: " + it.partition + " = " + it.rawSize);
                check(ref.include == it.include, "include 一致: " + it.partition);
            }
        }
        check(b.scriptPath != null, "脚本被识别: " + b.scriptPath);

        // 2) 用 ZipSource 直接转换，输出必须能正常解出同样的分区表
        File outZip = new File(base, "out.zip");
        ConverterEngine.Result r;
        try (OutputStream out = new FileOutputStream(outZip)) {
            r = ConverterEngine.convert(zs, out, new Options(), null);
        }
        zs.close();
        fs.close();

        check(r.entries.size() == 2, "转换输出 2 个镜像（vbmeta 未被脚本引用，跳过）(" + r.entries.size() + ")");
        check(outZip.length() > 0, "输出 zip 非空: " + outZip.length() + " bytes");

        // 3) 逐字节比对：ZipSource 读出来的镜像内容必须与原始一致
        boolean dtboOk = false;
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(outZip)) {
            ZipEntry e = zf.getEntry("images/dtbo.img");
            check(e != null, "输出含 images/dtbo.img");
            if (e != null) {
                byte[] got = new byte[(int) e.getSize()];
                try (InputStream in = zf.getInputStream(e)) {
                    int off = 0, n;
                    while (off < got.length && (n = in.read(got, off, got.length - off)) > 0) off += n;
                }
                dtboOk = Arrays.equals(got, dtboRaw);
            }
            ZipEntry ub = zf.getEntry("META-INF/com/google/android/update-binary");
            check(ub != null, "输出含 update-binary");
        }
        check(dtboOk, "dtbo 镜像内容逐字节一致（sparse 已展开为 raw）");

        System.out.println(fail == 0 ? "ALL ZIPSOURCE TESTS PASSED" : "FAILURES: " + fail);
        if (fail != 0) System.exit(1);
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

    static void write(File f, byte[] b) throws IOException {
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
    }

    static void delete(File f) {
        if (f.isDirectory()) {
            File[] k = f.listFiles();
            if (k != null) for (File x : k) delete(x);
        }
        f.delete();
    }
}
