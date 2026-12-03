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

/**
 * 卡刷包 → 线刷包：把 recovery 卡刷包里的镜像重新打包成
 * {@code images/ + flash_all.bat + flash_all.sh + README.txt} 的 fastboot 线刷包。
 *
 * <p>和正向转换共用 {@link Planner} 的分析结果：分区列表、勾选、固件规则都是同一套，
 * 区别只在输出结构——卡刷包要求 64KB 对齐 + update-binary 按偏移 dd，
 * 线刷包是电脑上解压后直接 {@code fastboot flash}，不补零、不对齐。
 */
public final class FastbootPackWriter {

    public interface Listener {
        void log(String line);

        void progress(long done, long total);
    }

    private static final int BUF = 256 * 1024;

    private FastbootPackWriter() {
    }

    public static ConverterEngine.Result convert(InputSource src, OutputStream out, Options opt,
                                                 Planner.Plan preset, Listener l)
            throws IOException {
        if (opt == null) opt = new Options();
        // Planner 内部已经折叠过 sdat（幂等）；这里再包一层是给 preset 快照用的：
        // 快照里的 srcPath 是虚拟的 system.img，原始输入源里并没有这个文件。
        src = RecoveryImages.wrap(src);
        Planner.Plan plan = preset != null ? preset : Planner.analyze(src, opt);
        if (preset != null) Planner.replan(plan, opt);

        ConverterEngine.Result res = new ConverterEngine.Result();
        res.plan = plan;
        res.warnings.addAll(plan.warnings);
        res.criticalProblems.addAll(plan.criticalProblems);

        if (plan.includeCount() == 0) {
            throw new IOException(emptyReason(plan));
        }

        // 跳过项按体积排序，几 GB 的未识别镜像要排在最前面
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
                res.skipped.add(it.partition + (sz > 0 ? " " + ConverterEngine.fmtSize(sz) : "")
                        + (it.reason.isEmpty() ? "" : "（" + it.reason + "）"));
            }
        }

        long total = 0;
        Set<String> counted = new HashSet<>();
        for (Planner.Item it : plan.items) {
            if (!it.include || it.srcPath == null) continue;
            if (!counted.add(it.srcPath.toLowerCase(Locale.ROOT))) continue;
            total += Math.max(it.rawSize, it.srcSize);
        }
        final long totalWork = Math.max(1, total * 2);

        Listener listener = l != null ? l : new Listener() {
            @Override
            public void log(String line) {
            }

            @Override
            public void progress(long done, long total) {
            }
        };

        listener.log("开始打包线刷包，共 " + plan.includeCount() + " 个分区，约 "
                + (total / 1048576) + " MB");

        OutputStream bos = new BufferedOutputStream(out, 1024 * 1024);
        Zip64Writer zw = new Zip64Writer(bos, false);
        Map<String, ConverterEngine.EntryInfo> written = new HashMap<>();
        Set<String> usedNames = new HashSet<>();
        long done = 0;
        boolean success = false;
        try {
            for (Planner.Item it : plan.items) {
                if (!it.include || it.srcPath == null) continue;
                String key = it.srcPath.toLowerCase(Locale.ROOT);
                ConverterEngine.EntryInfo base = written.get(key);
                if (base != null) {
                    res.entries.add(base.copyFor(it.partition));
                    listener.log("复用镜像: " + it.partition + " -> " + base.zipName);
                    continue;
                }

                listener.log("打包 " + it.partition + " (" + it.srcPath + ")");
                ScanResult scan = scan(src, it.srcPath, listener, done, totalWork);
                done += scan.size;
                listener.progress(done, totalWork);

                String name = imageName(it.partition, it.srcPath, usedNames);
                listener.log("写入 " + name + " (" + (scan.size / 1048576) + " MB)");
                zw.beginEntry(name, false, scan.size, scan.crc);
                writeData(src, it.srcPath, zw, scan.size, listener, done, totalWork);
                done += scan.size;
                listener.progress(done, totalWork);
                Zip64Writer.Entry ze = zw.closeEntry();

                ConverterEngine.EntryInfo info = new ConverterEngine.EntryInfo();
                info.partition = it.partition;
                info.zipName = name;
                info.zipOffset = ze.dataOffset;
                info.paddedSize = scan.size;
                info.rawSize = scan.size;
                info.md5 = scan.md5;
                written.put(key, info);
                res.entries.add(info);
            }

            if (res.entries.isEmpty()) {
                throw new IOException(emptyReason(plan));
            }

            // 电脑端 flash_all 脚本：和独立的线刷包一样，脚本与 images/ 同级
            zwWrite(zw, "flash_all.bat", FastbootScriptGenerator.bat(res.entries, opt, plan, true));
            zwWrite(zw, "flash_all.sh", FastbootScriptGenerator.sh(res.entries, opt, plan, true));
            zwWrite(zw, "README.txt", FastbootScriptGenerator.readme(res.entries, opt, plan, true));

            zw.finish();
            res.zipBytes = zw.getPos();
            success = true;
        } finally {
            try {
                zw.close();
            } catch (IOException e) {
                if (success) throw new IOException("写入输出文件失败（存储空间不足或 IO 错误）", e);
            }
        }

        listener.log("完成，输出大小 " + (res.zipBytes / 1048576) + " MB");
        return res;
    }

    /** 没有任何可写镜像时给出可执行的解释，而不是一句"没有分区"。 */
    static String emptyReason(Planner.Plan plan) {
        if (plan == null) return "没有可写入的分区镜像";
        if (plan.fileTypeRecovery) {
            return "这是「文件型」卡刷包（靠 package_extract_dir 往 system 里释放文件），"
                    + "没有整分区镜像，无法还原成 fastboot 线刷包。请改用带 .img 镜像的卡刷包。";
        }
        if (plan.payloadSeen) {
            return "检测到 payload.bin：这是 A/B OTA 包，镜像在 payload 里，"
                    + "手机端暂不支持解析。请先用 payload-dumper-go 解包后再转。";
        }
        StringBuilder sb = new StringBuilder("没有可写入的分区镜像");
        if (!plan.warnings.isEmpty()) {
            sb.append("。");
            sb.append(plan.warnings.get(0));
        }
        return sb.toString();
    }

    private static String imageName(String partition, String srcPath, Set<String> used) {
        String safe = ConverterEngine.sanitize(partition);
        String ext = ".img";
        String lower = srcPath.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".elf")) ext = ".elf";
        else if (lower.endsWith(".mbn")) ext = ".mbn";
        String name = "images/" + safe + ext;
        int n = 2;
        String baseName = name;
        while (!used.add(name)) {
            name = baseName.substring(0, baseName.length() - ext.length()) + "_" + n + ext;
            n++;
        }
        return name;
    }

    private static void zwWrite(Zip64Writer zw, String name, String text) throws IOException {
        byte[] data = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        CRC32 crc = new CRC32();
        crc.update(data);
        zw.beginEntry(name, name.endsWith(".sh"), data.length, crc.getValue());
        zw.write(data);
        zw.closeEntry();
    }

    private static final class ScanResult {
        long size;
        long crc;
        String md5;
    }

    private static ScanResult scan(InputSource src, String path, Listener l,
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
            ScanResult r = new ScanResult();
            r.size = size;
            r.crc = crc.getValue();
            r.md5 = ConverterEngine.hex(md5.digest());
            return r;
        } finally {
            raw.close();
        }
    }

    private static void writeData(InputSource src, String path, Zip64Writer zw, long expect,
                                  Listener l, long doneBase, long totalWork) throws IOException {
        InputStream raw = ImageStreams.open(src, path);
        try {
            byte[] buf = new byte[BUF];
            long written = 0;
            int n;
            while ((n = raw.read(buf)) > 0) {
                zw.write(buf, 0, n);
                written += n;
                if (written > expect) {
                    throw new IOException("镜像在转换过程中发生变化: " + path);
                }
                if (l != null) l.progress(doneBase + written, totalWork);
            }
            if (written != expect) {
                throw new IOException("镜像在转换过程中发生变化: " + path);
            }
        } finally {
            raw.close();
        }
    }

    private static long sizeOf(Planner.Item it) {
        return Math.max(it.rawSize, it.srcSize);
    }
}
