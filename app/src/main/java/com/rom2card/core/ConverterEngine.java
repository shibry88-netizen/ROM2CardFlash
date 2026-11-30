package com.rom2card.core;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

/** 转换主流程：分析 -> 打包 zip -> 生成刷写脚本。 */
public final class ConverterEngine {

    public interface Listener {
        void log(String line);

        void progress(long done, long total);
    }

    public static final class EntryInfo {
        public String partition;
        public String zipName;
        public long zipOffset;
        public long paddedSize;
        public long rawSize;
        public String md5;

        public EntryInfo copyFor(String newPartition) {
            EntryInfo e = new EntryInfo();
            e.partition = newPartition;
            e.zipName = zipName;
            e.zipOffset = zipOffset;
            e.paddedSize = paddedSize;
            e.rawSize = rawSize;
            e.md5 = md5;
            return e;
        }
    }

    public static final class Result {
        public final List<EntryInfo> entries = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public final List<String> skipped = new ArrayList<>();
        /** 关键分区缺失（super / boot / vbmeta 等），非空即代表这个包刷不完整 */
        public final List<String> criticalProblems = new ArrayList<>();
        public long totalPaddedBytes;
        public long zipBytes;
        public Planner.Plan plan;
        public boolean fastbootScript;
        /** 分析阶段来自刷机脚本还是按文件名推断 */
        public boolean guessedFromNames;
        public boolean disableVeritySeen;
        public boolean disableVerificationSeen;
    }

    private static final int BUF = 256 * 1024;

    private ConverterEngine() {
    }

    public static Result convert(InputSource src, OutputStream out, Options opt, Listener l)
            throws IOException {
        return convert(src, out, opt, null, l);
    }

    /**
     * @param preset 现成的分析结果（从历史记录恢复时传入），非 null 就不再重新扫包。
     *               调用方负责保证它的 include 标记已经按 {@code opt} 算过；
     *               这里只做一次 {@link Planner#replan} 兜底，保证不会写出用户没勾的分区。
     */
    public static Result convert(InputSource src, OutputStream out, Options opt,
                                 Planner.Plan preset, Listener l) throws IOException {
        Planner.Plan plan = preset != null ? preset : Planner.analyze(src, opt);
        if (preset != null) Planner.replan(plan, opt);
        Result res = new Result();
        res.plan = plan;
        res.warnings.addAll(plan.warnings);
        res.criticalProblems.addAll(plan.criticalProblems);

        if (plan.includeCount() == 0) {
            throw new IOException("没有找到可写入的分区镜像。请确认选择的是解压后的线刷包目录，"
                    + "或该包不是 payload.bin 格式。");
        }

        // 跳过项按文件大小排序：几 GB 的大文件（super 分卷、未识别的镜像包）
        // 必须排在最前面，不能被一堆 0 KB 的固件分区挤到看不见的地方。
        List<Planner.Item> byBig = new ArrayList<>(plan.items);
        java.util.Collections.sort(byBig, new java.util.Comparator<Planner.Item>() {
            @Override
            public int compare(Planner.Item a, Planner.Item b) {
                return Long.compare(sizeOf(b), sizeOf(a));
            }
        });
        for (Planner.Item it : byBig) {
            if (!it.include) {
                long sz = sizeOf(it);
                res.skipped.add(it.partition + (sz > 0 ? " " + fmtSize(sz) : "")
                        + (it.reason.isEmpty() ? "" : "（" + it.reason + "）"));
            }
        }

        long totalPadded = plan.totalPaddedBytes();
        res.totalPaddedBytes = totalPadded;
        long totalWork = Math.max(1, totalPadded * 2);
        long done = 0;
        Listener listener = l != null ? l : new Listener() {
            @Override
            public void log(String line) {
            }

            @Override
            public void progress(long done, long total) {
            }
        };

        log(listener, "开始转换，共 " + plan.includeCount() + " 个分区，约 "
                + (totalPadded / 1048576) + " MB");

        OutputStream bos = new BufferedOutputStream(out, 1024 * 1024);
        Zip64Writer zw = new Zip64Writer(bos);
        Map<String, EntryInfo> written = new HashMap<>();
        Set<String> usedNames = new HashSet<>();
        boolean success = false;

        try {
            for (Planner.Item it : plan.items) {
                if (!it.include) continue;

                if (it.dupOf != null) {
                    EntryInfo base = written.get(it.dupOf.toLowerCase(Locale.ROOT));
                    if (base != null) {
                        res.entries.add(base.copyFor(it.partition));
                        log(listener, "复用镜像: " + it.partition + " -> " + base.zipName);
                        continue;
                    }
                }

                String key = it.srcPath.toLowerCase(Locale.ROOT);
                EntryInfo existing = written.get(key);
                if (existing != null) {
                    res.entries.add(existing.copyFor(it.partition));
                    continue;
                }

                log(listener, "扫描 " + it.partition + " (" + it.srcPath + ")");

                ScanResult scan = scanEntry(src, it.srcPath, listener, done, totalWork);
                done += scan.paddedSize;
                listener.progress(done, totalWork);

                String zipName = "images/" + sanitize(it.partition) + ".img";
                int n = 2;
                String baseName = zipName;
                while (!usedNames.add(zipName)) {
                    zipName = baseName.replaceAll("\\.img$", "_" + n + ".img");
                    n++;
                }

                log(listener, "写入 " + it.partition + " (" + (scan.paddedSize / 1048576) + " MB)");

                zw.beginEntry(zipName, false, scan.paddedSize, scan.crc);
                writeEntryData(src, it.srcPath, zw, scan.paddedSize, listener, done, totalWork);
                done += scan.paddedSize;
                listener.progress(done, totalWork);
                Zip64Writer.Entry ze = zw.closeEntry();

                EntryInfo info = new EntryInfo();
                info.partition = it.partition;
                info.zipName = zipName;
                info.zipOffset = ze.dataOffset;
                info.paddedSize = scan.paddedSize;
                info.rawSize = scan.rawSize;
                info.md5 = scan.md5;
                written.put(key, info);
                res.entries.add(info);
            }

            // update-binary
            String script = UpdateBinaryGenerator.generate(res.entries, opt, plan);
            writeBlob(zw, "META-INF/com/google/android/update-binary", script, true);
            writeBlob(zw, "META-INF/com/google/android/updater-script",
                    UpdateBinaryGenerator.updaterScript(), false);

            // 电脑端 fastboot 线刷脚本（不回锁 BL）
            if (opt == null || opt.generateFastbootScript) {
                writeBlob(zw, FastbootScriptGenerator.BAT_NAME,
                        FastbootScriptGenerator.bat(res.entries, opt, plan), false);
                writeBlob(zw, FastbootScriptGenerator.SH_NAME,
                        FastbootScriptGenerator.sh(res.entries, opt, plan), true);
                writeBlob(zw, FastbootScriptGenerator.README_NAME,
                        FastbootScriptGenerator.readme(res.entries, opt, plan), false);
                res.fastbootScript = true;
            }
            res.guessedFromNames = plan.guessedFromNames;
            res.disableVeritySeen = plan.disableVeritySeen;
            res.disableVerificationSeen = plan.disableVerificationSeen;

            zw.finish();
            res.zipBytes = zw.getPos();
            success = true;
        } finally {
            try {
                zw.close();
            } catch (IOException e) {
                if (success) {
                    throw new IOException("写入输出文件失败（存储空间不足或 IO 错误）", e);
                }
            }
        }

        log(listener, "完成，输出大小 " + (res.zipBytes / 1048576) + " MB");
        return res;
    }

    private static void writeBlob(Zip64Writer zw, String name, String text, boolean executable)
            throws IOException {
        byte[] data = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        long padded = (data.length + 4095) / 4096 * 4096;
        CRC32 crc = new CRC32();
        crc.update(data);
        long pad = padded - data.length;
        if (pad > 0) crc.update(new byte[(int) pad]);
        zw.beginEntry(name, executable, padded, crc.getValue());
        zw.write(data);
        if (pad > 0) zw.writeZeros(pad);
        zw.closeEntry();
    }

    private static final class ScanResult {
        long paddedSize;
        long rawSize;
        long crc;
        String md5;
    }

    private static ScanResult scanEntry(InputSource src, String path, Listener l,
                                        long doneBase, long totalWork) throws IOException {
        InputStream raw = ImageStreams.open(src, path);
        try {
            CRC32 crc = new CRC32();
            MessageDigest md5;
            try {
                md5 = MessageDigest.getInstance("MD5");
            } catch (NoSuchAlgorithmException e) {
                throw new IOException("MD5 不可用", e);
            }
            byte[] buf = new byte[BUF];
            long size = 0;
            int n;
            while ((n = raw.read(buf)) > 0) {
                crc.update(buf, 0, n);
                md5.update(buf, 0, n);
                size += n;
                if (l != null) l.progress(doneBase + size, totalWork);
            }
            long padded = (size + 4095) / 4096 * 4096;
            long pad = padded - size;
            if (pad > 0) {
                byte[] z = new byte[(int) pad];
                crc.update(z);
                md5.update(z);
            }
            ScanResult r = new ScanResult();
            r.paddedSize = padded;
            r.rawSize = size;
            r.crc = crc.getValue();
            r.md5 = hex(md5.digest());
            return r;
        } finally {
            raw.close();
        }
    }

    private static void writeEntryData(InputSource src, String path, Zip64Writer zw,
                                       long padded, Listener l, long doneBase, long totalWork)
            throws IOException {
        InputStream raw = ImageStreams.open(src, path);
        try {
            byte[] buf = new byte[BUF];
            long written = 0;
            int n;
            while ((n = raw.read(buf)) > 0) {
                zw.write(buf, 0, n);
                written += n;
                if (l != null) l.progress(doneBase + written, totalWork);
            }
            if (written > padded) {
                throw new IOException("镜像在转换过程中发生变化: " + path);
            }
            if (padded - written > 0) zw.writeZeros(padded - written);
        } finally {
            raw.close();
        }
    }

    static String sanitize(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        if (sb.length() == 0) sb.append("partition");
        return sb.toString();
    }

    private static long sizeOf(Planner.Item it) {
        return Math.max(it.rawSize, it.srcSize);
    }

    static String fmtSize(long bytes) {
        if (bytes <= 0) return "0";
        if (bytes >= 1073741824L) {
            return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1048576L) return (bytes / 1048576L) + " MB";
        return ((bytes + 1023) / 1024) + " KB";
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static void log(Listener l, String line) {
        if (l != null) l.log(line);
    }
}
