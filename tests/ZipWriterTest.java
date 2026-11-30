import com.rom2card.core.Zip64Writer;

import java.io.*;
import java.util.*;
import java.util.zip.CRC32;

public class ZipWriterTest {
    static int fail = 0;

    static void check(boolean c, String msg) {
        System.out.println((c ? "PASS " : "FAIL ") + msg);
        if (!c) fail++;
    }

    static boolean tailZero(byte[] b, int from) {
        for (int i = from; i < b.length; i++) if (b[i] != 0) return false;
        return true;
    }

    public static void main(String[] args) throws Exception {
        File f = new File(args.length > 0 ? args[0] : "/tmp/ztest.zip");
        Map<String, byte[]> expect = new LinkedHashMap<>();
        Random rnd = new Random(42);
        byte[] a = new byte[100];
        rnd.nextBytes(a);
        byte[] b = new byte[1536 * 1024 + 777];
        rnd.nextBytes(b);
        byte[] c = new byte[3 * 1024 * 1024];
        rnd.nextBytes(c);
        byte[] d = new byte[64 * 1024];
        rnd.nextBytes(d);
        expect.put("images/boot.img", a);
        expect.put("META-INF/com/google/android/update-binary", b);
        expect.put("images/system.img", c);
        expect.put("images/dtbo.img", d);

        Map<String, long[]> meta = new LinkedHashMap<>();
        try (Zip64Writer z = new Zip64Writer(new BufferedOutputStream(new FileOutputStream(f), 1 << 20))) {
            for (Map.Entry<String, byte[]> e : expect.entrySet()) {
                byte[] raw = e.getValue();
                long padded = (raw.length + 65535) / 65536 * 65536;
                CRC32 crc = new CRC32();
                crc.update(raw);
                long pad = padded - raw.length;
                if (pad > 0) crc.update(new byte[(int) pad]);
                meta.put(e.getKey(), new long[]{padded, crc.getValue(), pad});
                z.beginEntry(e.getKey(), e.getKey().contains("update-binary"), padded, crc.getValue());
                z.write(raw);
                if (pad > 0) z.writeZeros(pad);
                Zip64Writer.Entry ze = z.closeEntry();
                System.out.println(e.getKey() + " off=" + ze.dataOffset + " size=" + ze.size);
                check(ze.dataOffset % 65536 == 0, "data offset 64K aligned: " + e.getKey());
                check(ze.size % 65536 == 0, "size 64K multiple: " + e.getKey());
                check(ze.size == padded, "size == padded: " + e.getKey());
            }
            z.finish();
        }

        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(f)) {
            for (Map.Entry<String, byte[]> e : expect.entrySet()) {
                java.util.zip.ZipEntry ze = zf.getEntry(e.getKey());
                check(ze != null, "ZipFile entry exists: " + e.getKey());
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try (InputStream in = zf.getInputStream(ze)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                }
                byte[] got = bo.toByteArray();
                byte[] want = e.getValue();
                check(got.length == meta.get(e.getKey())[0], "ZipFile size == padded (" + got.length + "): " + e.getKey());
                check(Arrays.equals(Arrays.copyOf(got, want.length), want) && tailZero(got, want.length),
                        "ZipFile content matches: " + e.getKey());
            }
        }

        int count = 0;
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(
                new BufferedInputStream(new FileInputStream(f)))) {
            java.util.zip.ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int n;
                while ((n = zis.read(buf)) > 0) bo.write(buf, 0, n);
                byte[] got = bo.toByteArray();
                byte[] want = expect.get(ze.getName());
                check(want != null, "ZipInputStream known entry: " + ze.getName());
                check(got.length == meta.get(ze.getName())[0], "ZipInputStream size: " + ze.getName());
                check(Arrays.equals(Arrays.copyOf(got, want.length), want) && tailZero(got, want.length),
                        "ZipInputStream content matches: " + ze.getName());
                count++;
            }
        }
        check(count == expect.size(), "ZipInputStream read all entries: " + count);
        System.out.println(fail == 0 ? "ALL PASS size=" + f.length() : ("FAILURES=" + fail));
        if (fail > 0) System.exit(1);
    }
}
