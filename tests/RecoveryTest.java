import com.rom2card.core.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class RecoveryTest {
    static class FileSource implements InputSource {
        final File root;

        FileSource(File r) {
            root = r;
        }

        public List<String> listFiles() {
            List<String> out = new ArrayList<>();
            walk(root, "", out);
            Collections.sort(out);
            return out;
        }

        void walk(File d, String pre, List<String> out) {
            File[] k = d.listFiles();
            if (k == null) return;
            for (File f : k) {
                String p = pre.isEmpty() ? f.getName() : pre + "/" + f.getName();
                if (f.isDirectory()) walk(f, p, out);
                else out.add(p);
            }
        }

        public boolean exists(String p) {
            return new File(root, p).exists();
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

    public static void main(String[] a) throws Exception {
        File root = new File("/tmp/rectest/data");
        delete(root);
        new File(root, "META-INF/com/google/android").mkdirs();
        new File(root, "firmware-update").mkdirs();

        String script = "ui_print(\"test\");\n"
                + "show_progress(0.1, 0);\n"
                + "assert(package_extract_file(\"boot.img\", \"/tmp/boot.img\"),\n"
                + "       write_raw_image(\"/tmp/boot.img\", \"boot\"),\n"
                + "       delete(\"/tmp/boot.img\"));\n"
                + "write_raw_image(package_extract_file(\"recovery.img\"), \"recovery\");\n"
                + "package_extract_file(\"firmware-update/xbl.elf\", \"/dev/block/bootdevice/by-name/xbl\");\n"
                + "package_extract_file(\"firmware-update/NON-HLOS.bin\", \"/dev/block/bootdevice/by-name/modem\");\n"
                + "block_image_update(\"/dev/block/bootdevice/by-name/system\", "
                + "package_extract_file(\"system.transfer.list\"), \"system.new.dat\", \"system.patch.dat\");\n"
                + "package_extract_file(\"vbmeta.img\", \"/dev/block/bootdevice/by-name/vbmeta\");\n";
        write(new File(root, "META-INF/com/google/android/updater-script"), script);
        write(new File(root, "META-INF/com/google/android/update-binary"), "#!/sbin/sh\n");

        // boot / recovery / vbmeta：小镜像，带 ANDROID! 魔数
        for (String n : new String[]{"boot.img", "recovery.img"}) {
            byte[] d = new byte[1024 * 1024];
            System.arraycopy("ANDROID!".getBytes(StandardCharsets.US_ASCII), 0, d, 0, 8);
            write(new File(root, n), d);
        }
        byte[] vb = new byte[64 * 1024];
        write(new File(root, "vbmeta.img"), vb);
        byte[] elf = new byte[512 * 1024];
        System.arraycopy(new byte[]{0x7f, 'E', 'L', 'F'}, 0, elf, 0, 4);
        write(new File(root, "firmware-update/xbl.elf"), elf);
        byte[] modem = new byte[2 * 1024 * 1024];
        write(new File(root, "firmware-update/NON-HLOS.bin"), modem);
        // 未在脚本里引用的固件，应被按文件名补进来
        write(new File(root, "firmware-update/tz.mbn"), new byte[256 * 1024]);

        // system.new.dat + transfer.list：8 块，其中 0-3 和 6-7 从 dat 取，4-5 留零
        String tl = "4\n8\nnew 4,0,4,6,2\n";
        write(new File(root, "system.transfer.list"), tl);
        byte[] dat = new byte[6 * 4096];
        for (int i = 0; i < dat.length; i++) dat[i] = (byte) (i % 251);
        write(new File(root, "system.new.dat"), dat);

        Options opt = new Options();
        opt.toFastboot = true;
        Planner.Plan plan = Planner.analyze(new FileSource(root), opt);
        System.out.println("kind=" + plan.sourceKind + " sdat=" + plan.sdatGroups
                + " items=" + plan.items.size() + " include=" + plan.includeCount());
        for (Planner.Item it : plan.items) {
            System.out.println("  " + it.partition + " include=" + it.include
                    + " raw=" + it.rawSize + " src=" + it.srcPath
                    + " reason=" + it.reason + " ref=" + it.referencedByScript);
        }

        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        Options o2 = new Options();
        o2.toFastboot = true;
        ConverterEngine.Result res = FastbootPackWriter.convert(new FileSource(root), bo, o2, plan,
                new FastbootPackWriter.Listener() {
                    public void log(String line) {
                        System.out.println("[log] " + line);
                    }

                    public void progress(long done, long total) {
                    }
                });
        System.out.println("zip=" + bo.size() + " entries=" + res.entries.size());
        File zf = new File("/tmp/rectest/out.zip");
        write(zf, bo.toByteArray());

        // 读回 zip 校验
        java.util.zip.ZipFile z = new java.util.zip.ZipFile(zf);
        Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            java.util.zip.ZipEntry e = en.nextElement();
            System.out.println("  zip: " + e.getName() + " " + e.getSize());
        }
        byte[] sys = readAll(z.getInputStream(z.getEntry("images/system.img")));
        System.out.println("system.img len=" + sys.length + " expect=" + (8 * 4096));
        System.out.println("block0[0]=" + (sys[0] & 0xff) + " block4[0]=" + (sys[4 * 4096] & 0xff)
                + " block6[0]=" + (sys[6 * 4096] & 0xff));
        System.out.println("--- script ---");
        System.out.println(new String(readAll(z.getInputStream(z.getEntry("flash_all.sh"))),
                StandardCharsets.UTF_8));
        z.close();
    }

    static void write(File f, byte[] d) throws IOException {
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(d);
        }
    }

    static void write(File f, String s) throws IOException {
        write(f, s.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toByteArray();
    }

    static void delete(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File x : k) delete(x);
        f.delete();
    }
}
