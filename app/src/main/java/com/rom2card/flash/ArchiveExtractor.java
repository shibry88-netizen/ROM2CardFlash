package com.rom2card.flash;

import android.content.Context;
import android.net.Uri;
import android.os.StatFs;

import com.rom2card.core.InputSource;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** 从 zip / tar.gz 线刷包解压到应用缓存目录；能直接读 zip 时优先零解压直读。 */
public final class ArchiveExtractor {

    /** 解压进度：done/total 均为字节，total<=0 表示总量未知；current 为当前文件名。 */
    public interface Progress {
        void progress(long done, long total, String current);
    }

    private static final String DIR_NAME = "rom_extract";

    private ArchiveExtractor() {
    }

    public static File cacheDir(Context ctx) {
        return new File(ctx.getCacheDir(), DIR_NAME);
    }

    public static void clean(Context ctx) {
        delete(cacheDir(ctx));
    }

    /**
     * 零解压直读：把 SAF 的 Uri 变成可随机访问的 ZipFile，分析阶段只读各条目的头部，
     * 8GB 的包也能几秒出结果。
     *
     * 实现方式是用 ParcelFileDescriptor 拿到真实的 fd，再用 /proc/self/fd/N 作为路径
     * 打开 ZipFile —— 这条路径在 Android 上等价于重新打开同一个 inode，偏移独立、
     * 可 seek，也能多次读取同一个 entry。任何一步不支持都会抛异常，调用方回退到解压。
     */
    public static ZipSource openZip(Context ctx, Uri uri) throws IOException {
        android.os.ParcelFileDescriptor pfd =
                ctx.getContentResolver().openFileDescriptor(uri, "r");
        if (pfd == null) throw new IOException("无法打开文件描述符");
        try {
            long size = pfd.getStatSize();
            if (size <= 0) throw new IOException("无法获取文件大小（该来源不支持直接读取）");
            File fdPath = new File("/proc/self/fd/" + pfd.getFd());
            if (!fdPath.exists()) throw new IOException("当前系统不支持直接读取压缩包");
            // 先用 ZipFile 试打开，失败就由调用方回退解压
            return new ZipSource(fdPath, pfd);
        } catch (IOException e) {
            try {
                pfd.close();
            } catch (IOException ignore) {
                // ignore
            }
            throw e;
        }
    }

    public static File extract(Context ctx, Uri uri, String displayName, Progress cb) throws IOException {
        File dest = cacheDir(ctx);
        delete(dest);
        if (!dest.mkdirs()) throw new IOException("无法创建缓存目录");

        long compressedSize = -1;
        try {
            compressedSize = ctx.getContentResolver().openAssetFileDescriptor(uri, "r").getLength();
        } catch (Exception ignore) {
            // 未知大小
        }
        boolean zip;
        boolean gzip;
        try (InputStream probe = ctx.getContentResolver().openInputStream(uri)) {
            if (probe == null) throw new IOException("无法打开压缩包");
            BufferedInputStream bs = new BufferedInputStream(probe, 65536);
            bs.mark(4);
            int b1 = bs.read();
            int b2 = bs.read();
            zip = b1 == 'P' && b2 == 'K';
            gzip = b1 == 0x1f && b2 == 0x8b;
            if (!zip && !gzip) {
                throw new IOException("不支持的压缩格式，请使用 zip / tgz / tar.gz（7z、rar 请先解压）");
            }
        }
        String name = displayName == null ? "" : displayName.toLowerCase();
        if (name.endsWith(".zip")) zip = true;
        if (name.endsWith(".tgz") || name.endsWith(".tar.gz") || name.endsWith(".gz")) zip = false;

        // 解压后的大小：zip 能直接读中央目录；读不出来（scoped storage 下很常见）就只能边解边看
        long expected = zip ? zipUncompressedSize(ctx, uri) : -1;
        long need = expected > 0 ? expected + (64L << 20)
                : (compressedSize > 0 ? compressedSize * 2 : -1);
        if (need > 0) {
            StatFs sf = new StatFs(ctx.getCacheDir().getAbsolutePath());
            if (sf.getAvailableBytes() < need) {
                throw new IOException("缓存空间不足：至少需要约 " + (need / 1048576)
                        + " MB 可用空间（内部存储）");
            }
        }

        if (zip) {
            extractZip(ctx, uri, dest, compressedSize, expected, cb);
        } else {
            extractTarGz(ctx, uri, dest, compressedSize, cb);
        }
        return singleRoot(dest);
    }

    /** zip 里所有条目解压后的总大小；读不到（来源不支持 seek）时返回 -1。 */
    private static long zipUncompressedSize(Context ctx, Uri uri) {
        ZipSource zs = null;
        try {
            zs = openZip(ctx, uri);
            return zs.uncompressedSize();
        } catch (Throwable t) {
            return -1;
        } finally {
            if (zs != null) zs.close();
        }
    }

    private static File singleRoot(File dir) {
        File[] kids = dir.listFiles();
        if (kids != null && kids.length == 1 && kids[0].isDirectory()) {
            return singleRoot(kids[0]);
        }
        return dir;
    }

    private static void extractZip(Context ctx, Uri uri, File dest, long total, long expected,
                                  Progress cb) throws IOException {
        InputStream raw = ctx.getContentResolver().openInputStream(uri);
        if (raw == null) throw new IOException("无法打开 zip");
        CountingInputStream cis = new CountingInputStream(raw);
        // 进度按落盘字节算：压缩包可能是 900MB 解压成 900KB 的极端情况，
        // 按压缩流字节算会一开始就 100%，看起来像卡死
        long written = 0;
        long lastCb = 0;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(cis, 1 << 20))) {
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName();
                if (e.isDirectory()) {
                    new File(dest, safePath(name)).mkdirs();
                    continue;
                }
                File f = new File(dest, safePath(name));
                File parent = f.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("无法创建目录: " + parent);
                }
                if (cb != null) {
                    cb.progress(written, expected > 0 ? expected : -1, shortName(name));
                }
                try (OutputStream o = new FileOutputStream(f)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        o.write(buf, 0, n);
                        written += n;
                        // 每 2MB 报一次，避免 UI 线程被回调刷屏
                        if (written - lastCb >= 2097152L) {
                            lastCb = written;
                            if (cb != null) {
                                cb.progress(written, expected > 0 ? expected : -1, shortName(name));
                            }
                        }
                    }
                }
                zis.closeEntry();
                if (cb != null) {
                    cb.progress(written, expected > 0 ? expected : -1, shortName(name));
                }
            }
        } finally {
            raw.close();
        }
    }

    private static String shortName(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    /** 统计已从压缩包读出的原始字节，用于算真实百分比。 */
    private static final class CountingInputStream extends java.io.FilterInputStream {
        private long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        long count() {
            return count;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) count++;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = super.skip(n);
            if (s > 0) count += s;
            return s;
        }
    }

    private static void extractTarGz(Context ctx, Uri uri, File dest, long total, Progress cb)
            throws IOException {
        InputStream raw = ctx.getContentResolver().openInputStream(uri);
        if (raw == null) throw new IOException("无法打开压缩包");
        CountingInputStream cis = new CountingInputStream(raw);
        try (InputStream gz = new GZIPInputStream(new BufferedInputStream(cis, 1 << 20), 1 << 18)) {
            extractTar(gz, dest, total, cb);
        } finally {
            raw.close();
        }
    }

    private static void extractTar(InputStream in, File dest, long total, Progress cb)
            throws IOException {
        byte[] h = new byte[512];
        long done = 0;
        String longName = null;
        while (true) {
            int n = readFully(in, h, 512);
            if (n == 0) break;
            if (n < 512) throw new EOFException("tar 数据不完整");
            if (isAllZero(h)) {
                readFully(in, new byte[512], 512);
                break;
            }
            String name = longName != null ? longName : trim(h, 0, 100);
            String prefix = trim(h, 345, 155);
            if (longName == null && prefix.length() > 0 && !prefix.startsWith("./")) {
                name = prefix + "/" + name;
            }
            longName = null;
            long size = parseOctal(h, 124, 12);
            char type = (char) h[156];

            if (type == 'L') {
                byte[] b = new byte[(int) size];
                if (readFully(in, b, (int) size) < size) throw new EOFException("tar 数据不完整");
                longName = new String(b, StandardCharsets.UTF_8);
                int z = longName.indexOf(0);
                if (z >= 0) longName = longName.substring(0, z);
                longName = longName.replace("\n", "").replace("\r", "").trim();
                skipPad(in, size);
                continue;
            }
            if (type == '5' || (name.length() > 0 && name.endsWith("/"))) {
                new File(dest, safePath(name)).mkdirs();
                skipFully(in, size);
                skipPad(in, size);
                continue;
            }
            if (type == '0' || type == '\0' || type == '7') {
                File f = new File(dest, safePath(name));
                File parent = f.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("无法创建目录: " + parent);
                }
                try (OutputStream o = new FileOutputStream(f)) {
                    byte[] buf = new byte[1 << 16];
                    long rem = size;
                    while (rem > 0) {
                        int r = in.read(buf, 0, (int) Math.min(rem, buf.length));
                        if (r < 0) throw new EOFException("tar 数据不完整");
                        o.write(buf, 0, r);
                        rem -= r;
                        done += r;
                        if (cb != null) cb.progress(done, total, shortName(name));
                    }
                }
                skipPad(in, size);
                continue;
            }
            skipFully(in, size);
            skipPad(in, size);
        }
    }

    static String safePath(String name) {
        String p = name.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        String[] parts = p.split("/");
        List<String> st = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (!st.isEmpty()) st.remove(st.size() - 1);
                continue;
            }
            st.add(part);
        }
        if (st.isEmpty()) return "_";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < st.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(st.get(i));
        }
        return sb.toString();
    }

    private static void skipPad(InputStream in, long size) throws IOException {
        long pad = (512 - (size % 512)) % 512;
        skipFully(in, pad);
    }

    private static void skipFully(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s > 0) {
                n -= s;
            } else {
                if (in.read() < 0) throw new EOFException("数据不完整");
                n--;
            }
        }
    }

    private static int readFully(InputStream in, byte[] b, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static boolean isAllZero(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    private static String trim(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && end < b.length && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8);
    }

    private static long parseOctal(byte[] b, int off, int len) {
        long v = 0;
        for (int i = off; i < off + len && i < b.length; i++) {
            char c = (char) (b[i] & 0xff);
            if (c == 0 || c == ' ') continue;
            if (c < '0' || c > '7') break;
            v = v * 8 + (c - '0');
        }
        return v;
    }

    private static void delete(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) delete(k);
        }
        f.delete();
    }

    /** 本地目录输入源（解压后的线刷包）。 */
    public static final class FileSource implements InputSource {
        private final File root;

        public FileSource(File root) {
            this.root = root;
        }

        @Override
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

        @Override
        public boolean exists(String path) {
            return new File(root, path).isFile();
        }

        @Override
        public long size(String path) {
            return new File(root, path).length();
        }

        @Override
        public InputStream open(String path) throws IOException {
            return new FileInputStream(new File(root, path));
        }

        @Override
        public void close() {
        }
    }

    /** 直接从 zip 文件读取的输入源（零解压）。 */
    public static final class ZipSource implements InputSource {
        private final ZipFile zf;
        private final android.os.ParcelFileDescriptor pfd;
        private boolean closed;

        public ZipSource(File file) throws IOException {
            this(file, null);
        }

        ZipSource(File file, android.os.ParcelFileDescriptor pfd) throws IOException {
            this.pfd = pfd;
            this.zf = new ZipFile(file);
        }

        @Override
        public List<String> listFiles() {
            List<String> out = new ArrayList<>();
            Enumeration<? extends ZipEntry> e = zf.entries();
            while (e.hasMoreElements()) {
                ZipEntry ze = e.nextElement();
                if (!ze.isDirectory()) out.add(ze.getName());
            }
            return out;
        }

        @Override
        public boolean exists(String path) {
            return zf.getEntry(path) != null;
        }

        @Override
        public long size(String path) {
            ZipEntry ze = zf.getEntry(path);
            return ze == null ? 0 : ze.getSize();
        }

        @Override
        public InputStream open(String path) throws IOException {
            ZipEntry ze = zf.getEntry(path);
            if (ze == null) throw new IOException("not found: " + path);
            return zf.getInputStream(ze);
        }

        /** 所有条目解压后的总大小，用来给解压进度算百分比。 */
        public long uncompressedSize() {
            long sum = 0;
            Enumeration<? extends ZipEntry> e = zf.entries();
            while (e.hasMoreElements()) {
                ZipEntry ze = e.nextElement();
                if (!ze.isDirectory() && ze.getSize() > 0) sum += ze.getSize();
            }
            return sum;
        }

        /** 逐个打开 entry 的流是否支持 seek（决定能否零解压直读）。 */
        public void close() {
            if (closed) return;
            closed = true;
            try {
                zf.close();
            } catch (IOException ignore) {
                // ignore
            }
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (IOException ignore) {
                    // ignore
                }
            }
        }
    }
}
