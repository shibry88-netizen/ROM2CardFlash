package com.rom2card.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 recovery 卡刷包的 Edify 脚本（META-INF/com/google/android/updater-script），
 * 提取「分区 ← 镜像文件」映射，供反向生成线刷包时使用。
 *
 * <p>卡刷包写分区就那几种写法，这里都覆盖：
 * <pre>
 *   package_extract_file("boot.img", "/dev/block/bootdevice/by-name/boot");
 *   package_extract_file("boot.img", "/tmp/boot.img");
 *   ... write_raw_image("/tmp/boot.img", "boot");
 *   write_raw_image(package_extract_file("boot.img"), "boot");
 *   assert(package_extract_file("recovery.img", "/tmp/recovery.img"),
 *          write_raw_image("/tmp/recovery.img", "recovery"), delete("/tmp/recovery.img"));
 * </pre>
 *
 * <p>system.new.dat 这类块映像（block_image_update）不在这里展开：镜像组由
 * {@link RecoveryImages} 折叠成虚拟 img，脚本只需要记下"这个分区是块映像"。
 */
public final class RecoveryScriptParser {

    public static final class Result {
        public final List<FlashScriptParser.Action> actions = new ArrayList<>();
        /** 提示（去重后进 Plan.warnings）。 */
        public final List<String> warnings = new ArrayList<>();
        /** 块映像分区（block_image_update），用于判断是否有 new.dat 组可展开。 */
        public final List<String> blockImagePartitions = new ArrayList<>();
        /** updater-script 里出现但无法映射到分区的镜像数。 */
        public int unmappedExtracts;
        /** package_extract_dir 调用次数：说明这是「文件型」卡刷包，没有整分区镜像。 */
        public int extractDirCount;
        /** 断言里的设备代号（ro.product.device == "xxx"）。 */
        public String device = "";
        /** 是否出现 payload.bin 相关指令。 */
        public boolean payloadSeen;
    }

    private static final Pattern P_EXTRACT_FILE = Pattern.compile(
            "package_extract_file\\s*\\(\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\"\\s*\\)");
    private static final Pattern P_WRITE_RAW = Pattern.compile(
            "write_raw_image\\s*\\(\\s*(?:\"([^\"]+)\"|package_extract_file\\s*\\(\\s*\"([^\"]+)\"\\s*\\))"
                    + "\\s*,\\s*\"([^\"]+)\"\\s*\\)");
    private static final Pattern P_BLOCK_IMAGE = Pattern.compile(
            "block_image_update\\s*\\(\\s*\"([^\"]+)\"");
    private static final Pattern P_EXTRACT_DIR = Pattern.compile(
            "package_extract_dir\\s*\\(\\s*\"([^\"]+)\"");
    private static final Pattern P_DEVICE = Pattern.compile(
            "getprop\\s*\\(\\s*\"ro\\.product\\.(?:device|product)\"\\s*\\)\\s*==\\s*\"([^\"]+)\"");
    private static final Pattern P_PAYLOAD = Pattern.compile(
            "payload|update_engine|delta_generator", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_BY_NAME = Pattern.compile("/by-name/([A-Za-z0-9_.\\-]+)/?$");

    private RecoveryScriptParser() {
    }

    public static Result parse(String text) {
        Result r = new Result();
        if (text == null || text.isEmpty()) return r;

        Map<String, String> tmp = new LinkedHashMap<>();
        Map<String, String> seen = new LinkedHashMap<>();
        if (P_PAYLOAD.matcher(text).find()) r.payloadSeen = true;

        String[] lines = text.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;

            // 1) package_extract_file(src, dest)
            Matcher m = P_EXTRACT_FILE.matcher(line);
            while (m.find()) {
                String src = m.group(1);
                String dest = m.group(2);
                String part = partitionOf(dest);
                if (part != null) {
                    addAction(r, seen, part, src);
                } else if (isTempTarget(dest)) {
                    tmp.put(norm(dest), src);
                } else {
                    r.unmappedExtracts++;
                }
            }

            // 2) write_raw_image(src | package_extract_file(src), partition)
            m = P_WRITE_RAW.matcher(line);
            while (m.find()) {
                String src = m.group(1) != null ? m.group(1) : m.group(2);
                String part = m.group(3);
                if (src == null || part == null) continue;
                String pkgPath = tmp.get(norm(src));
                if (pkgPath == null) pkgPath = src;
                addAction(r, seen, part, pkgPath);
            }

            // 3) block_image_update("/dev/block/.../by-name/system", ...)
            m = P_BLOCK_IMAGE.matcher(line);
            while (m.find()) {
                String part = partitionOf(m.group(1));
                if (part != null && !r.blockImagePartitions.contains(part)) {
                    r.blockImagePartitions.add(part);
                }
            }

            // 4) 统计 package_extract_dir：文件型卡刷包没有整分区镜像
            m = P_EXTRACT_DIR.matcher(line);
            while (m.find()) {
                String dest = m.group(1);
                if (dest != null && (dest.startsWith("system") || dest.contains("system"))) {
                    r.extractDirCount++;
                } else {
                    r.extractDirCount++;
                }
            }

            // 5) 设备断言
            m = P_DEVICE.matcher(line);
            if (m.find() && r.device.isEmpty()) r.device = m.group(1);
        }

        if (!r.blockImagePartitions.isEmpty()) {
            r.warnings.add("卡刷包用 new.dat 块映像写入 " + join(r.blockImagePartitions)
                    + "，已尝试还原为原始镜像");
        }
        if (r.payloadSeen) {
            r.warnings.add("检测到 payload.bin 相关指令：A/B OTA 包暂不支持反向转换");
        }
        if (r.extractDirCount > 0 && r.actions.isEmpty()) {
            r.warnings.add("这是「文件型」卡刷包（package_extract_dir 释放文件），"
                    + "没有整分区镜像，无法还原成 fastboot 线刷包");
        }
        return r;
    }

    private static void addAction(Result r, Map<String, String> seen, String part, String src) {
        if (part == null || src == null || src.isEmpty()) return;
        String key = part.toLowerCase(Locale.ROOT) + "\u0000" + src.toLowerCase(Locale.ROOT);
        if (seen.containsKey(key)) return;
        seen.put(key, part);
        r.actions.add(new FlashScriptParser.Action(
                FlashScriptParser.Type.FLASH, part, src, src + " -> " + part));
    }

    /** 目标路径是块设备分区时返回分区名（A/B 后缀保留，由 Options.base 归一化）。 */
    static String partitionOf(String dest) {
        if (dest == null) return null;
        String d = dest.trim();
        if (!d.startsWith("/dev/block/")) return null;
        Matcher m = P_BY_NAME.matcher(d);
        if (m.find()) {
            String p = m.group(1);
            // by-name 目录本身不是分区
            if ("by-name".equals(p)) return null;
            return p;
        }
        return null;
    }

    /** /tmp、/cache、/sdcard 这类中转目录：先记下来，等 write_raw_image 关联。 */
    static boolean isTempTarget(String dest) {
        if (dest == null) return false;
        String d = dest.toLowerCase(Locale.ROOT);
        return d.startsWith("/tmp/") || d.startsWith("/cache/") || d.startsWith("/sdcard/")
                || d.startsWith("/data/local/tmp/") || d.startsWith("/dev/tmp/");
    }

    private static String norm(String p) {
        if (p == null) return "";
        String s = p.replace('\\', '/');
        while (s.contains("//")) s = s.replace("//", "/");
        return s.toLowerCase(Locale.ROOT);
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(s);
        }
        return sb.toString();
    }
}
