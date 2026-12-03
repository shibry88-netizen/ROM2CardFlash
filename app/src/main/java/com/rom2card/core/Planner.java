package com.rom2card.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 分析线刷包：定位 flash 脚本、解析分区映射、探测 sparse 镜像、决定哪些分区写入。
 */
public final class Planner {

    public static final class Item {
        public String partition;
        public String srcPath;
        public long srcSize;
        public long rawSize;       // 转换后的原始大小（解压 + sparse 展开后）
        public boolean sparse;
        /** 源文件是 zstd / gzip 压缩镜像 */
        public boolean compressed;
        /** 按文件名推断时，文件名不像任何分区镜像（可能是分卷、payload、说明文件） */
        public boolean unparsed;
        /** 探测阶段已判定不可用（损坏 / 不支持的压缩格式），不再参与刷写 */
        public boolean blocked;
        public boolean include;
        public String reason = "";
        public FlashScriptParser.Action action;
        public boolean referencedByScript = true;
        public String dupOf;       // 与另一个条目指向同一镜像文件
        /** Root 管理器修补后的 boot/init_boot 备选镜像 */
        public boolean alternative;
        public String altTarget = "";   // init_boot / boot / ""(无法判断)
        public String altLabel = "";
        public String note = "";        // 列表上的附加说明
        /** 未应用自定义勾选时的 include / reason，界面反复勾选时用它还原 */
        public boolean defaultInclude;
        public String defaultReason = "";

        public long paddedSize() {
            // 4KB 页对齐即可：小分区（如 24KB 的 soccp_dcd）按 64KB 补齐会写溢出
            if (rawSize <= 0) return 0;
            return (rawSize + 4095) / 4096 * 4096;
        }
    }

    public static final class Plan {
        /** 输入是 fastboot 线刷包（转成卡刷包）。 */
        public static final int KIND_FASTBOOT = 0;
        /** 输入是 recovery 卡刷包（转成线刷包）。 */
        public static final int KIND_RECOVERY = 1;

        public String scriptPath;
        /** 输入包类型：线刷包 / 卡刷包。决定转换方向和结果文案。 */
        public int sourceKind = KIND_FASTBOOT;
        /** 卡刷包的 updater-script 路径（反向时替代 flash_all.bat）。 */
        public String recoveryScriptPath;
        /** 卡刷包断言里的设备代号。 */
        public String device = "";
        /** 文件型卡刷包：靠 package_extract_dir 释放文件，没有整分区镜像。 */
        public boolean fileTypeRecovery;
        /** 从 new.dat.br 还原出的块映像组数。 */
        public int sdatGroups;
        public boolean guessedFromNames;
        public boolean rawBootSeen;
        public boolean disableVeritySeen;
        public boolean disableVerificationSeen;
        public final List<Item> items = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        /** 关键分区缺失（super/boot/vbmeta 等）导致的严重问题，必须显式提示用户 */
        public final List<String> criticalProblems = new ArrayList<>();
        public final List<String> erasePartitions = new ArrayList<>();
        public final List<String> unresolvedImages = new ArrayList<>();
        public boolean payloadSeen;
        /** 包内体积很大但没参与转换的文件（分卷、解码失败、命名不认识等） */
        public final List<String> unusedBigFiles = new ArrayList<>();
        public long unusedBigBytes;
        /** 包里自带的一键刷机工具（ZhuiMengFlash.exe 之类） */
        public String officialTool = "";
        /** 用户在分区页自己勾选了分区：此时"缺 super"不再算关键问题 */
        public boolean customSelection;
        /** 自定义选择的说明文字，显示在摘要与结果里 */
        public String customNote = "";

        /** 生成一份可复制/分享的完整清单，用于远程排查。 */
        public String report() {
            StringBuilder sb = new StringBuilder();
            sb.append("ROM2CardFlash 分析报告\n");
            sb.append("方向: ").append(sourceKind == KIND_RECOVERY
                    ? "卡刷包 → 线刷包" : "线刷包 → 卡刷包").append('\n');
            sb.append("镜像条目: ").append(items.size())
                    .append("，写入: ").append(includeCount())
                    .append("，预计输出: ").append(fmtBytes(totalPaddedBytes())).append('\n');
            sb.append("脚本: ").append(scriptPath == null ? "未找到（按文件名推断）" : scriptPath).append('\n');
            if (!officialTool.isEmpty()) sb.append("官方工具: ").append(officialTool).append('\n');
            if (!customNote.isEmpty()) sb.append("选择: ").append(customNote).append('\n');
            if (unusedBigBytes > 0) {
                sb.append("包内未使用: ").append(fmtBytes(unusedBigBytes)).append('\n');
            }
            for (String c : criticalProblems) sb.append("[严重] ").append(c).append('\n');
            for (String w : warnings) sb.append("[提示] ").append(w).append('\n');
            sb.append("---- 条目 ----\n");
            for (Item it : items) {
                sb.append(it.include ? "写入 " : "跳过 ");
                sb.append(it.partition.isEmpty() ? "?" : it.partition);
                sb.append("  src=").append(it.srcPath == null ? "(无)" : it.srcPath);
                sb.append("  包内=").append(fmtBytes(it.srcSize < 0 ? 0 : it.srcSize));
                if (it.rawSize > 0) sb.append("  展开=").append(fmtBytes(it.rawSize));
                if (it.sparse) sb.append(" [sparse]");
                if (it.compressed) sb.append(" [压缩]");
                if (!it.reason.isEmpty()) sb.append("  原因=").append(it.reason);
                sb.append('\n');
            }
            return sb.toString();
        }

        public List<Item> alternatives() {
            List<Item> r = new ArrayList<>();
            for (Item i : items) if (i.alternative) r.add(i);
            return r;
        }

        public int includeCount() {
            int n = 0;
            for (Item i : items) if (i.include) n++;
            return n;
        }

        public long totalPaddedBytes() {
            long s = 0;
            Set<String> seen = new HashSet<>();
            for (Item i : items) {
                if (!i.include || i.dupOf != null) continue;
                if (!seen.add(i.srcPath.toLowerCase(Locale.ROOT))) continue;
                s += i.paddedSize();
            }
            return s;
        }

        public long rawBytes() {
            long s = 0;
            for (Item i : items) if (i.include) s += i.rawSize;
            return s;
        }
    }

    private static final Set<String> SKIP_BY_DEFAULT = new HashSet<>(Arrays.asList(
            "recovery", "cache", "userdata"));

    /** 动态分区设备上位于 super 内部的逻辑分区；有 super.img 时不能单独刷。 */
    private static final Set<String> LOGICAL = new HashSet<>(Arrays.asList(
            "system", "system_ext", "vendor", "product", "odm", "odm_dlkm",
            "vendor_dlkm", "system_dlkm", "mi_ext", "my_product", "my_heytap",
            "my_stock", "my_carrier", "my_company", "my_preload", "my_bigball",
            "my_manifest", "cust", "special_preload"));

    /** 缺了就刷不成系统的关键分区：少一个都要在界面上明确告警。 */
    private static final Set<String> CRITICAL = new HashSet<>(Arrays.asList(
            "super", "boot", "init_boot", "vendor_boot", "dtbo",
            "vbmeta", "vbmeta_system", "vbmeta_vendor"));

    static final Set<String> FIRMWARE = new HashSet<>(Arrays.asList(
            "bootloader", "bootloader1", "bootloader2", "sbl1", "sbl2", "sbl3",
            "xbl", "xbl_config", "xbl_config_gold", "xbl_elf", "abl", "abl_config",
            "rpm", "rpm_config", "tz", "tz_config", "hyp", "hyp_config",
            "aop", "aop_config", "devcfg", "qupfw", "cmnlib", "cmnlib64",
            "keymaster", "kms", "pmic", "pmic_config", "tcdb", "cpucp",
            "featenabler", "splash", "logo", "dsp", "dspso", "btfm",
            "modem", "modem_config", "radio", "bluetooth", "imgdata", "scp",
            "scp_config", "ssun", "apdp", "apdp_config", "hbmbg", "sec",
            "secservice", "cvpd", "multiimgoem", "multiimgqti", "fdsa",
            "fdem"));

    private Planner() {
    }

    /** 分析过程中的步骤回调，用于让界面显示"正在解析哪个镜像"。 */
    public interface Step {
        void step(String text);
    }

    public static Plan analyze(InputSource src, Options opt) throws IOException {
        return analyze(src, opt, null);
    }

    public static Plan analyze(InputSource src, Options opt, Step step) throws IOException {
        if (opt == null) opt = new Options();
        Plan plan = new Plan();
        if (step != null) step.step("读取文件列表…");
        // 卡刷包的 system.new.dat.br + transfer.list 先折叠成虚拟 system.img：
        // 后面的探测、勾选、转换都按普通 raw 镜像走，不用到处判断包类型。
        int sdat = 0;
        InputSource wrapped = RecoveryImages.wrap(src);
        if (wrapped != src && wrapped instanceof RecoveryImages) {
            sdat = ((RecoveryImages) wrapped).size();
        }
        src = wrapped;
        plan.sdatGroups = sdat;
        List<String> files = src.listFiles();
        Map<String, String> lowerToPath = new HashMap<>();
        for (String f : files) {
            lowerToPath.put(f.toLowerCase(Locale.ROOT), f);
        }

        String script = findScript(files, lowerToPath);
        String recoveryScript = null;
        if (script == null) {
            recoveryScript = findRecoveryScript(files, lowerToPath);
        }
        if (recoveryScript != null) {
            plan.sourceKind = Plan.KIND_RECOVERY;
            plan.recoveryScriptPath = recoveryScript;
            plan.scriptPath = recoveryScript;
        } else {
            plan.scriptPath = script;
            // 没有 updater-script 但有 META-INF / payload.bin：仍然是卡刷包，只是脚本不可读
            if (script == null && (lowerToPath.containsKey("meta-inf/com/google/android/update-binary")
                    || hasFile(files, "meta-inf/com/google/android/"))) {
                plan.sourceKind = Plan.KIND_RECOVERY;
            }
        }

        List<FlashScriptParser.Action> actions = new ArrayList<>();
        if (recoveryScript != null) {
            String text = readText(src, recoveryScript);
            RecoveryScriptParser.Result rr = RecoveryScriptParser.parse(text);
            actions.addAll(rr.actions);
            plan.device = rr.device;
            plan.fileTypeRecovery = rr.extractDirCount > 0 && rr.actions.isEmpty();
            for (String w : rr.warnings) addWarningOnce(plan, w);
            if (rr.unmappedExtracts > 0) {
                addWarningOnce(plan, "脚本里有 " + rr.unmappedExtracts
                        + " 处写入目标不是 by-name 分区（可能是 A/B 或厂商自定义路径），已按文件名推断");
            }
        } else if (script != null) {
            List<String> lines = readLines(src, script);
            FlashScriptParser.Result pr = FlashScriptParser.parse(lines);
            int usable = 0;
            for (FlashScriptParser.Action a : pr.actions) {
                if (a.type == FlashScriptParser.Type.FLASH
                        && a.image != null && !a.image.contains("%")) usable++;
            }
            if (usable == 0 && !pr.callActions.isEmpty()) {
                actions.addAll(pr.callActions);
                plan.warnings.add("刷机脚本使用 call 子例程，已按 call 参数解析分区映射");
            } else {
                actions.addAll(pr.actions);
            }
            plan.rawBootSeen = pr.rawBootSeen;
            plan.disableVeritySeen = pr.disableVeritySeen;
            plan.disableVerificationSeen = pr.disableVerificationSeen;
            for (FlashScriptParser.Unresolved u : pr.unresolved) {
                plan.unresolvedImages.add(u.partition + " (" + u.image + ")");
            }
            if (pr.rawBootSeen) {
                plan.warnings.add("脚本使用了 flash:raw（boot 镜像需拼接），该指令无法直接转换，请单独处理 boot 镜像");
            }
        } else {
            plan.guessedFromNames = true;
            plan.warnings.add("未找到 flash_all.bat / flash_all.sh，将按镜像文件名推断分区");
        }

        Map<String, String> byBaseName = new HashMap<>();
        for (String f : files) {
            String b = f.substring(f.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (!byBaseName.containsKey(b)) byBaseName.put(b, f);
        }

        LinkedHashMap<String, Item> byPartition = new LinkedHashMap<>();
        int order = 0;

        if (!actions.isEmpty()) {
            for (FlashScriptParser.Action a : actions) {
                if (a.type == FlashScriptParser.Type.ERASE) {
                    plan.erasePartitions.add(a.partition);
                    continue;
                }
                String resolved = resolveImagePath(script, a.image, lowerToPath, byBaseName);
                Item it = new Item();
                it.partition = a.partition;
                it.action = a;
                it.srcPath = resolved;
                if (resolved == null) {
                    it.include = false;
                    it.reason = "镜像文件不存在";
                }
                String key = a.partition.toLowerCase(Locale.ROOT);
                if (byPartition.containsKey(key)) {
                    Item prev = byPartition.get(key);
                    prev.include = false;
                    if (prev.reason.isEmpty()) prev.reason = "重复的分区指令";
                }
                byPartition.put(key, it);
                order++;
            }
        } else {
            // 无脚本：按镜像文件名推断
            List<String> imgs = new ArrayList<>();
            for (String f : files) {
                String lf = f.toLowerCase(Locale.ROOT);
                if (lf.endsWith("payload.bin")) {
                    plan.payloadSeen = true;
                    continue;
                }
                if (looksLikeImageFile(lf)) {
                    imgs.add(f);
                }
            }
            Collections.sort(imgs);
            for (String f : imgs) {
                String base = f.substring(f.lastIndexOf('/') + 1);
                Item it = new Item();
                it.partition = partitionFromFile(base);
                it.srcPath = f;
                it.referencedByScript = false;
                byPartition.put(it.partition.toLowerCase(Locale.ROOT), it);
            }

            // 大于 64MB 但文件名不像镜像的文件（super.img.1 / .part2 / .001 这类分卷，
            // 或者整个 payload）也要列出来：否则它们会被静默忽略，
            // 用户只会看到"生成成功"而不知道系统镜像根本没进包。
            Set<String> known = new HashSet<>(imgs);
            for (String f : files) {
                if (known.contains(f)) continue;
                String lf = f.toLowerCase(Locale.ROOT);
                if (lf.endsWith("payload.bin") || lf.endsWith(".bat") || lf.endsWith(".sh")
                        || lf.endsWith(".txt") || lf.endsWith(".xml") || lf.endsWith(".json")) {
                    continue;
                }
                long sz;
                try {
                    sz = src.size(f);
                } catch (IOException e) {
                    continue;
                }
                if (sz < 64L * 1024 * 1024) continue;
                Item it = new Item();
                String base = f.substring(f.lastIndexOf('/') + 1);
                it.partition = base;
                it.srcPath = f;
                it.srcSize = sz;
                it.referencedByScript = false;
                it.unparsed = true;
                byPartition.put("unknown:" + base.toLowerCase(Locale.ROOT), it);
            }
        }

        // payload.bin 检测
        if (!plan.payloadSeen) {
            for (String f : files) {
                if (f.toLowerCase(Locale.ROOT).endsWith("payload.bin")) {
                    plan.payloadSeen = true;
                    break;
                }
            }
        }

        // 脚本没提到的 Root 修补镜像也要列进来：官改包基本都带 flash_all.bat，
        // 只按脚本收分区的话，「Root 修补镜像」这个选项在实际的包上永远看不到。
        if (!actions.isEmpty()) {
            Set<String> usedPath = new HashSet<>();
            for (Item it : byPartition.values()) {
                if (it.srcPath != null) usedPath.add(it.srcPath.toLowerCase(Locale.ROOT));
            }
            for (String f : files) {
                String lb = baseNameLower(f);
                if (!looksLikeRootPatch(lb)) continue;
                if (!looksLikeImageFile(f.toLowerCase(Locale.ROOT))) continue;
                if (usedPath.contains(f.toLowerCase(Locale.ROOT))) continue;
                Item it = new Item();
                it.partition = f.substring(f.lastIndexOf('/') + 1);
                it.srcPath = f;
                it.referencedByScript = false;
                byPartition.put("unknown:" + lb, it);
            }
        }

        // 卡刷包：updater-script 不一定把每个镜像都逐条写出来（firmware-update 里
        // 有些文件由厂商二进制处理，或者脚本用的是别名的分区名），未引用的镜像
        // 按文件名补进列表，否则转出来的线刷包会缺一大截。
        if (plan.sourceKind == Plan.KIND_RECOVERY) {
            Set<String> usedPath = new HashSet<>();
            for (Item it : byPartition.values()) {
                if (it.srcPath != null) usedPath.add(it.srcPath.toLowerCase(Locale.ROOT));
            }
            for (String f : files) {
                String lf = f.toLowerCase(Locale.ROOT);
                if (!looksLikeImageFile(lf)) continue;
                if (lf.endsWith("payload.bin")) continue;
                if (usedPath.contains(lf)) continue;
                String base = f.substring(f.lastIndexOf('/') + 1);
                String part = aliasPartition(partitionFromFile(base));
                String key = part.toLowerCase(Locale.ROOT);
                if (byPartition.containsKey(key)) continue;
                Item it = new Item();
                it.partition = part;
                it.srcPath = f;
                it.referencedByScript = false;
                byPartition.put(key, it);
            }
        }

        // 探测每个镜像
        int idx = 0;
        int cnt = byPartition.size();
        for (Item it : byPartition.values()) {
            idx++;
            if (it.srcPath == null) {
                it.rawSize = 0;
                continue;
            }
            try {
                it.srcSize = src.size(it.srcPath);
            } catch (IOException e) {
                it.srcSize = -1;
            }
            if (step != null) {
                String nm = it.srcPath.substring(it.srcPath.lastIndexOf('/') + 1);
                step.step("分析镜像 " + idx + "/" + cnt + "：" + nm);
            }
            probe(src, it);
        }

        detectAlternatives(src, plan, byPartition, opt);

        // 应用包含规则
        computeDefaults(byPartition.values(), opt);

        // super.img 与逻辑分区互斥、同一镜像多分区共用、关键分区检查，
        // 都放到 replan() 里做：界面勾选分区后要能按同一套规则重算，不能只算一次。

        // 未被引用的镜像提示
        Set<String> referenced = new HashSet<>();
        for (Item it : byPartition.values()) {
            if (it.srcPath != null) referenced.add(it.srcPath.toLowerCase(Locale.ROOT));
        }
        int unreferenced = 0;
        for (String f : files) {
            String lf = f.toLowerCase(Locale.ROOT);
            if (!lf.endsWith(".img")) continue;
            if (!referenced.contains(lf)) {
                unreferenced++;
                if (unreferenced <= 5) {
                    plan.warnings.add("镜像未被刷机脚本引用，已忽略: " + f);
                }
            }
        }
        if (unreferenced > 5) plan.warnings.add("...另有 " + (unreferenced - 5) + " 个镜像未被引用");

        if (plan.payloadSeen && plan.includeCount() == 0) {
            plan.warnings.add("检测到 payload.bin：这是 payload 格式刷机包，本工具暂不支持，请先用 payload dumper 解包");
        }

        plan.items.addAll(byPartition.values());

        // 包里自带的一键刷机工具（如 ZhuiMengFlash.exe）：说明这个包没有 flash_all.bat，
        // 分区映射只能靠文件名推断，分析结果里要写清楚，避免用户以为是工具没读脚本。
        for (String f : files) {
            if (f.toLowerCase(Locale.ROOT).endsWith(".exe")) {
                plan.officialTool = f.substring(f.lastIndexOf('/') + 1);
                break;
            }
        }

        // 体积很大却没参与转换的文件（分卷、解码失败、命名不认识等）由 replan() 统一算，
        // 那里才知道哪些是用户主动排除的，哪些是真的漏掉了。
        snapshotDefaults(plan);
        replan(plan, opt);
        return plan;
    }

    // ------------------------------------------------------------ 自定义分区选择

    /**
     * 按当前的 Options 重算 include / dupOf / 关键问题。
     *
     * 分析阶段和界面上每次勾选分区都会走这里，保证"界面看到的"和"真正打进去的"
     * 永远是同一套规则；重算只动内存里的标记，不会重新读一次 8GB 的包。
     */
    /**
     * 按当前选项重算「默认规则」：哪些分区默认写入、哪些跳过。
     *
     * <p>分析时算一次，之后方向切换（线刷 → 卡刷 / 卡刷 → 线刷）也要重算——
     * 固件分区在卡刷方向默认跳过，在线刷方向必须默认写入，同一份分析结果
     * 不能两套规则混着用。
     */
    private static void computeDefaults(Iterable<Item> items, Options opt) {
        if (opt == null) opt = new Options();
        for (Item it : items) {
            String p = it.partition.toLowerCase(Locale.ROOT);
            if (it.srcPath == null) {
                it.include = false;
                continue;
            }
            if (it.alternative) {
                it.include = false;
                continue;
            }
            if (it.blocked) {
                it.include = false;
                continue;
            }
            if (it.unparsed) {
                it.include = false;
                it.reason = "文件名无法识别为分区镜像，已跳过（若是 super 分卷需先合并）";
                continue;
            }
            if (it.srcSize <= 0) {
                it.include = false;
                it.reason = "镜像文件为空";
                continue;
            }
            String lp = it.srcPath.toLowerCase(Locale.ROOT);
            if (!looksLikeImageFile(lp)) {
                it.include = false;
                it.reason = "不是镜像文件";
                continue;
            }
            String baseP = p.replaceAll("_[ab]$", "");
            if (FIRMWARE.contains(baseP) && !opt.includeFirmware && !opt.toFastboot) {
                it.include = false;
                it.reason = "固件分区，卡刷有变砖风险，已跳过";
                continue;
            }
            if (SKIP_BY_DEFAULT.contains(baseP)) {
                if (baseP.equals("recovery")) {
                    it.include = opt.includeRecovery;
                    it.reason = opt.includeRecovery ? "" : "默认不刷 recovery（会覆盖 TWRP/SHRP）";
                } else if (baseP.equals("cache")) {
                    it.include = false;
                    it.reason = "cache 分区无需刷写";
                } else {
                    it.include = opt.wipeData;
                    it.reason = opt.wipeData ? "" : "默认不清除 Data";
                }
                continue;
            }
            it.include = true;
            it.reason = "";
        }
    }

    public static void replan(Plan plan, Options opt) {
        if (plan == null) return;
        plan.customSelection = opt != null && opt.useSelection;
        // 上一次勾选算出来的提示要先撤掉，否则"全部"留下的固件警告会一直挂在那儿
        stripReplanWarnings(plan);
        for (Item it : plan.items) {
            it.dupOf = null;
        }
        // 按当前方向重算默认值：从"线刷 → 卡刷"切到反向后，固件分区的默认值不同
        computeDefaults(plan.items, opt);
        if (plan.customSelection) applySelection(plan, opt);
        applySuperRule(plan);
        assignDuplicates(plan);
        computeUnused(plan);
        plan.criticalProblems.clear();
        checkCritical(plan, opt);
        fillCustomNote(plan, opt);
    }

    private static void stripReplanWarnings(Plan plan) {
        for (int i = plan.warnings.size() - 1; i >= 0; i--) {
            String w = plan.warnings.get(i);
            if (w.startsWith("自定义选择包含固件分区")
                    || w.startsWith("检测到 super.img：已跳过")
                    || w.startsWith("本次不含系统分区")) {
                plan.warnings.remove(i);
            }
        }
    }

    /** 记录"默认规则"下的结果，供之后的勾选反复还原。 */
    private static void snapshotDefaults(Plan plan) {
        for (Item it : plan.items) {
            it.defaultInclude = it.include;
            it.defaultReason = it.reason;
        }
    }

    public static String partBase(String partition) {
        return Options.base(partition);
    }

    /**
     * 用户勾选的分区才是权威清单。
     *
     * 勾上的分区强制写入（包括默认会跳过的固件分区、随 super 跳过的逻辑分区），
     * 没勾的统一改成"未勾选"——这样"只做 boot + vendor_boot"或者"
     * 只补固件几个分区"都只是一次勾选的事。
     */
    private static void applySelection(Plan plan, Options opt) {
        for (Item it : plan.items) {
            if (it.alternative || it.unparsed || it.srcPath == null) continue;
            if (opt.isSelected(it.partition)) {
                // 损坏 / 空镜像即使勾了也不能写，否则刷进去就是半截数据
                if (it.blocked || it.srcSize <= 0) continue;
                it.include = true;
                it.reason = "";
            } else if (it.include) {
                it.include = false;
                it.reason = "未勾选";
            }
        }

        if (opt.includeFirmware || opt.toFastboot) return;
        List<String> fw = new ArrayList<>();
        for (Item it : plan.items) {
            if (!it.include) continue;
            if (FIRMWARE.contains(partBase(it.partition))) fw.add(it.partition);
        }
        if (!fw.isEmpty()) {
            StringBuilder sb = new StringBuilder("自定义选择包含固件分区（");
            for (int i = 0; i < fw.size() && i < 6; i++) {
                if (i > 0) sb.append(", ");
                sb.append(fw.get(i));
            }
            if (fw.size() > 6) sb.append(" 等 ").append(fw.size()).append(" 个");
            sb.append("）：卡刷写固件风险很高，尤其 xbl / abl 刷错会变砖，建议优先用电脑线刷");
            plan.warnings.add(sb.toString());
        }
    }

    /** 整刷 super 会重建动态分区布局，再逐个刷逻辑分区纯属浪费，顺序错了还会被覆盖回旧内容。 */
    private static void applySuperRule(Plan plan) {
        Item superItem = null;
        for (Item it : plan.items) {
            if (it.include && partBase(it.partition).equals("super")) superItem = it;
        }
        if (superItem == null) return;
        int dropped = 0;
        for (Item it : plan.items) {
            if (!it.include || it == superItem) continue;
            if (LOGICAL.contains(partBase(it.partition))) {
                it.include = false;
                it.reason = "已包含 super.img，逻辑分区随 super 一起写入";
                dropped++;
            }
        }
        if (dropped > 0) {
            addWarningOnce(plan, "检测到 super.img：已跳过 " + dropped
                    + " 个逻辑分区（system/vendor 等随 super 整体写入）");
        }
    }

    /** 多个分区指向同一个镜像文件时只写一份，后面的复用偏移。 */
    private static void assignDuplicates(Plan plan) {
        Map<String, String> firstForSrc = new HashMap<>();
        for (Item it : plan.items) {
            if (!it.include) continue;
            String k = it.srcPath.toLowerCase(Locale.ROOT);
            if (firstForSrc.containsKey(k)) {
                it.dupOf = firstForSrc.get(k);
            } else {
                firstForSrc.put(k, it.srcPath);
            }
        }
    }

    private static void addWarningOnce(Plan plan, String w) {
        if (!plan.warnings.contains(w)) plan.warnings.add(w);
    }

    private static void computeUnused(Plan plan) {
        plan.unusedBigBytes = 0;
        plan.unusedBigFiles.clear();
        for (Item it : plan.items) {
            if (it.include) continue;
            // 用户自己排除的不算"漏掉"，否则选了 3 个分区会跳出 12GB 的"未使用"吓人
            if ("未勾选".equals(it.reason)) continue;
            long sz = Math.max(it.rawSize, it.srcSize);
            if (sz < 128L * 1024 * 1024) continue;
            plan.unusedBigBytes += sz;
            String nm = it.srcPath == null
                    ? it.partition : it.srcPath.substring(it.srcPath.lastIndexOf('/') + 1);
            plan.unusedBigFiles.add(nm + "  " + fmtBytes(sz)
                    + (it.reason.isEmpty() ? "" : "（" + it.reason + "）"));
        }
    }

    private static void fillCustomNote(Plan plan, Options opt) {
        plan.customNote = "";
        if (!plan.customSelection) return;
        boolean system = false;
        for (Item it : plan.items) {
            if (!it.include) continue;
            String bp = partBase(it.partition);
            if (bp.equals("super") || LOGICAL.contains(bp)) system = true;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("自定义选择：只写入 ").append(plan.includeCount()).append(" 个分区");
        if (!system) sb.append("（不含 system / vendor，刷完系统版本不变）");
        plan.customNote = sb.toString();
    }

    /**
     * 关键分区缺失时必须显性告警。
     *
     * 真实故障：包里的 super.img.zst 因解码失败被静默跳过，8.3GB 的包只生成了 382MB，
     * 界面上却写着"卡刷包已生成"，刷进去等于系统分区完全没更新。
     */
    private static void checkCritical(Plan plan, Options opt) {
        Item superItem = null;
        boolean systemIncluded = false;
        for (Item it : plan.items) {
            String bp = partBase(it.partition);
            if (bp.equals("super")) superItem = it;
            if (it.include && LOGICAL.contains(bp)) systemIncluded = true;
        }
        if (superItem != null && superItem.include) systemIncluded = true;

        if (!systemIncluded) {
            if (plan.customSelection) {
                // 用户主动只勾了几个小分区（比如只补 boot + vendor_boot），这不是"包坏了"，
                // 但必须一眼看出"系统不会更新"，否则会以为刷完就是新版本。
                addWarningOnce(plan, "本次不含系统分区（super / system / vendor）："
                        + "刷完系统版本不变，只更新选中的那 " + plan.includeCount() + " 个分区");
            } else if (superItem != null) {
                String why = superItem.reason.isEmpty() ? "未选择写入" : superItem.reason;
                plan.criticalProblems.add("super 未写入（" + why + "）：系统分区不会更新，"
                        + "刷完仍是旧系统，只更新了 boot / 固件等小分区");
            } else {
                plan.criticalProblems.add("包内没有 super 镜像，也没有 system / vendor 等逻辑分区，"
                        + "这个包无法更新系统");
            }
        }

        for (Item it : plan.items) {
            String bp = partBase(it.partition);
            if (bp.equals("super") || !CRITICAL.contains(bp)) continue;
            // 自定义选择时，没勾的分区本来就不写，不该报"关键分区缺失"
            if (plan.customSelection && opt != null && !opt.isSelected(it.partition)) continue;
            if (!it.include && it.blocked) {
                plan.criticalProblems.add(bp + " 未写入（" + it.reason + "）");
            }
        }

        // 自定义选择时，"没用上的大文件"是用户自己排除的，computeUnused 已经滤掉，
        // 这里不再按体积报警——否则只做一个 boot 包会被 12GB 的"未使用"淹没。
        if (plan.customSelection) return;

        // 大文件没进包：直接给出名字和体积，这是判断"包里到底有没有系统镜像"的关键证据。
        // 系统分区已经写入时，残留的大文件多半是备用镜像，阈值放高只做提示；
        // 系统分区缺失时，任何上百 MB 的内容都可能是被漏掉的系统镜像，必须报严重问题。
        long unusedLimit = systemIncluded ? 1024L * 1024 * 1024 : 128L * 1024 * 1024;
        if (plan.unusedBigBytes >= unusedLimit) {
            StringBuilder sb = new StringBuilder();
            sb.append("包内有 ").append(fmtBytes(plan.unusedBigBytes))
                    .append(" 的内容没有进入卡刷包：");
            for (int i = 0; i < plan.unusedBigFiles.size() && i < 3; i++) {
                if (i > 0) sb.append("；");
                sb.append(plan.unusedBigFiles.get(i));
            }
            if (plan.unusedBigFiles.size() > 3) sb.append("；…");
            if (systemIncluded) {
                plan.warnings.add(sb.toString());
            } else {
                plan.criticalProblems.add(sb.toString());
            }
        }
    }

    private static final String[] ROOT_KEYWORDS = {
            "apatch", "kernelsu", "sukisu", "resukisu", "magisk", "patched", "ksu", "root"};

    static boolean looksLikeRootPatch(String lowerBase) {
        for (String k : ROOT_KEYWORDS) {
            if (lowerBase.contains(k)) return true;
        }
        return false;
    }

    static String baseNameLower(String path) {
        String b = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        int dot = b.lastIndexOf('.');
        if (dot > 0) b = b.substring(0, dot);
        return b;
    }

    private static final String[] IMAGE_SUFFIX = {
            ".img", ".bin", ".raw", ".zst", ".gz", ".xz", ".lz4",
            // 卡刷包的 firmware-update 里固件常用厂商后缀，fastboot 照样能刷
            ".elf", ".mbn"};

    /** 文件名是否像分区镜像（含 super.img.zst 这类压缩镜像）。 */
    static boolean looksLikeImageFile(String lowerPath) {
        for (String suf : IMAGE_SUFFIX) {
            if (lowerPath.endsWith(suf)) return true;
        }
        return false;
    }

    /**
     * 由文件名推断分区名。反复剥离镜像/压缩后缀：
     * super.img.zst -> super，boot.img -> boot，system.img.bin -> system。
     */
    /** firmware-update 里常见的文件名与分区名对不上，按 MIUI 线刷包的约定补一下。 */
    static String aliasPartition(String name) {
        String k = name.toLowerCase(Locale.ROOT);
        if (k.equals("non-hlos")) return "modem";
        if (k.equals("emmc_appsboot")) return "aboot";
        if (k.equals("adspso")) return "dsp";
        if (k.equals("btfm")) return "bluetooth";
        if (k.equals("lksecapp")) return "lksecapp";
        return name;
    }

    static String partitionFromFile(String fileName) {
        String s = fileName;
        boolean changed = true;
        while (changed) {
            changed = false;
            String l = s.toLowerCase(Locale.ROOT);
            for (String suf : IMAGE_SUFFIX) {
                if (l.length() > suf.length() && l.endsWith(suf)) {
                    s = s.substring(0, s.length() - suf.length());
                    changed = true;
                    break;
                }
            }
        }
        return s.isEmpty() ? "partition" : s;
    }

    static String parentDir(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    static String fmtBytes(long bytes) {
        if (bytes <= 0) return "0";
        if (bytes >= 1073741824L) {
            return String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1048576L) return (bytes / 1048576L) + " MB";
        return ((bytes + 1023) / 1024) + " KB";
    }

    /** 判断镜像是否为 Android boot 镜像（含 sparse 展开后的首部魔数 ANDROID!）。 */
    static boolean isBootImage(InputSource src, Item it) {
        InputStream in = null;
        try {
            in = new java.io.BufferedInputStream(ImageStreams.open(src, it.srcPath), 64 * 1024);
            byte[] head = new byte[8];
            int n = 0;
            while (n < 8) {
                int r = in.read(head, n, 8 - n);
                if (r < 0) break;
                n += r;
            }
            return n == 8 && new String(head, 0, 8, StandardCharsets.US_ASCII).equals("ANDROID!");
        } catch (IOException e) {
            return false;
        } finally {
            if (in != null) try {
                in.close();
            } catch (IOException ignore) {
                // ignore
            }
        }
    }

    private static Item findByBase(Map<String, Item> byPartition, String base) {
        Item exact = byPartition.get(base);
        if (exact != null && exact.srcPath != null) return exact;
        for (Item it : byPartition.values()) {
            if (it.srcPath == null || it.alternative) continue;
            String bp = it.partition.toLowerCase(Locale.ROOT).replaceAll("_[ab]$", "");
            if (bp.equals(base)) return it;
        }
        return null;
    }

    /**
     * 识别 Root 管理器（APatch / KernelSU / SukiSU / Magisk 等）修补后的 boot / init_boot 镜像。
     * 这些文件名不是分区名，不能当作分区写入；作为“备选镜像”列出，由用户选择是否替换原版。
     */
    private static void detectAlternatives(InputSource src, Plan plan, Map<String, Item> byPartition,
                                           Options opt) throws IOException {
        Item boot = findByBase(byPartition, "boot");
        Item initBoot = findByBase(byPartition, "init_boot");
        String refDir = boot != null ? parentDir(boot.srcPath)
                : (initBoot != null ? parentDir(initBoot.srcPath) : null);

        for (Item it : byPartition.values()) {
            if (it.srcPath == null || it.referencedByScript || it.unparsed) continue;
            if (it == boot || it == initBoot) continue;
            String base = baseNameLower(it.srcPath);
            boolean named = looksLikeRootPatch(base);
            boolean bootImg = isBootImage(src, it);
            if (!bootImg) {
                if (named) {
                    it.alternative = true;
                    it.altTarget = "";
                    it.altLabel = label(it.srcPath);
                    it.reason = "疑似 Root 修补镜像，但不是 boot 镜像格式，已忽略";
                }
                continue;
            }
            String target = null;
            if (initBoot != null && initBoot.rawSize > 0 && it.rawSize == initBoot.rawSize) {
                target = "init_boot";
            } else if (boot != null && boot.rawSize > 0 && it.rawSize == boot.rawSize) {
                target = "boot";
            }
            if (target == null && named) {
                if (initBoot != null && it.rawSize <= 32L * 1024 * 1024) target = "init_boot";
                else if (boot != null) target = "boot";
            }
            if (target == null) {
                if (named) {
                    it.alternative = true;
                    it.altTarget = "";
                    it.altLabel = label(it.srcPath);
                    it.reason = "Root 修补镜像，但大小与包内 boot / init_boot 都不一致，已忽略";
                }
                continue;
            }
            // 不是 Root 命名的文件：只有放在与原版不同的目录时才视为备选，避免 vendor_boot 等误判
            if (!named && refDir != null && refDir.equals(parentDir(it.srcPath))) continue;
            it.alternative = true;
            it.altTarget = target;
            it.altLabel = label(it.srcPath);
            it.reason = "Root 修补镜像（备选 → " + target + "）";
        }

        if (opt == null || opt.rootPatchSource == null) return;
        Item chosen = null;
        for (Item it : byPartition.values()) {
            if (it.alternative && opt.rootPatchSource.equals(it.srcPath)) chosen = it;
        }
        if (chosen == null) {
            plan.warnings.add("所选的 Root 修补镜像已不存在，改用包内原版");
            return;
        }
        if (chosen.altTarget.isEmpty()) {
            plan.warnings.add("所选的 Root 修补镜像无法判断目标分区，改用包内原版");
            return;
        }
        Item target = findByBase(byPartition, chosen.altTarget);
        if (target == null) {
            plan.warnings.add("包内没有 " + chosen.altTarget + " 分区，无法使用 Root 修补镜像");
            return;
        }
        target.srcPath = chosen.srcPath;
        target.srcSize = chosen.srcSize;
        target.rawSize = chosen.rawSize;
        target.sparse = chosen.sparse;
        target.note = "已替换为 " + chosen.altLabel + " 修补版";
        chosen.reason = "已用于替换 " + chosen.altTarget;
    }

    public static String label(String path) {
        String b = path.substring(path.lastIndexOf('/') + 1);
        int dot = b.lastIndexOf('.');
        if (dot > 0) b = b.substring(0, dot);
        return b;
    }

    private static void probe(InputSource src, Item it) throws IOException {
        if (it.unparsed) {
            // 文件名不认识的大文件（分卷等）：不做任何解码，只记录大小用于提示
            it.rawSize = it.srcSize;
            return;
        }
        if (ImageStreams.unsupportedCompression(it.srcPath)) {
            it.rawSize = 0;
            it.blocked = true;
            it.reason = "xz/lz4 压缩镜像，手机端无法解压，请先在电脑上解压";
            return;
        }
        try {
            ImageStreams.Probe p = ImageStreams.probe(src, it.srcPath);
            it.compressed = p.compressed;
            if (p.rawSize >= 0) {
                it.sparse = p.sparse;
                it.rawSize = p.rawSize;
            } else {
                it.sparse = false;
                if (it.srcSize < 0) it.srcSize = countBytes(src, it.srcPath);
                it.rawSize = it.srcSize;
            }
        } catch (Exception e) {
            // 压缩包损坏 / 解码失败：不能静默地把压缩数据写进分区
            it.rawSize = 0;
            it.blocked = true;
            it.reason = "镜像无法读取或解压失败（" + e.getMessage() + "）";
        } catch (LinkageError e) {
            it.rawSize = 0;
            it.blocked = true;
            it.reason = "本机缺少 zstd 解码支持（" + e + "），请在电脑上解压后再转换";
        }
    }

    private static long countBytes(InputSource src, String path) throws IOException {
        InputStream in = src.open(path);
        try {
            long n = 0;
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) n += r;
            return n;
        } finally {
            in.close();
        }
    }

    static String findScript(List<String> files, Map<String, String> lowerToPath) {
        String[] priority = {
                "flash_all.bat", "flash_all.sh",
                "flash_all_except_data_storage.bat", "flash_all_except_storage.bat",
                "flash_all_lock.bat", "flash_all_unlocked.bat"
        };
        for (String p : priority) {
            String path = lowerToPath.get(p);
            if (path != null) return path;
        }
        String fallback = null;
        for (String f : files) {
            String lf = f.toLowerCase(Locale.ROOT);
            String base = lf.substring(lf.lastIndexOf('/') + 1);
            if (base.startsWith("flash_all") && (base.endsWith(".bat") || base.endsWith(".sh"))) {
                if (fallback == null || base.endsWith(".sh")) {
                    fallback = f;
                    if (base.endsWith(".sh")) return f;
                }
            }
        }
        if (fallback != null) return fallback;
        for (String f : files) {
            String lf = f.toLowerCase(Locale.ROOT);
            if (lf.endsWith(".bat") || lf.endsWith(".sh")) {
                String base = lf.substring(lf.lastIndexOf('/') + 1);
                if (base.contains("flash") || base.contains("刷机")) return f;
            }
        }
        return null;
    }

    /** 卡刷包的 META-INF/com/google/android/updater-script（可能套在子目录里）。 */
    static String findRecoveryScript(List<String> files, Map<String, String> lowerToPath) {
        String direct = lowerToPath.get("meta-inf/com/google/android/updater-script");
        if (direct != null) return direct;
        for (String f : files) {
            String lf = f.toLowerCase(Locale.ROOT);
            if (lf.endsWith("/meta-inf/com/google/android/updater-script")) return f;
        }
        return null;
    }

    private static boolean hasFile(List<String> files, String lowerPrefix) {
        for (String f : files) {
            if (f.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) return true;
        }
        return false;
    }

    /** 读整个文本（updater-script 几十 KB 到几百 KB，一次读完最快）。 */
    static String readText(InputSource src, String path) throws IOException {
        InputStream in = src.open(path);
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[64 * 1024];
            int r;
            long total = 0;
            while ((r = in.read(buf)) > 0) {
                bo.write(buf, 0, r);
                total += r;
                if (total > 8L * 1024 * 1024) break;   // 脚本不可能这么大，防异常文件
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    static List<String> readLines(InputSource src, String path) throws IOException {
        InputStream in = src.open(path);
        try {
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.ISO_8859_1), 65536);
            List<String> lines = new ArrayList<>();
            String line;
            int n = 0;
            while ((line = br.readLine()) != null && n < 20000) {
                lines.add(line);
                n++;
            }
            return lines;
        } finally {
            in.close();
        }
    }

    /** 解析脚本中的镜像路径，返回实际存在的文件路径；找不到返回 null。 */
    static String resolveImagePath(String scriptPath, String raw, Map<String, String> lowerToPath,
                                   Map<String, String> byBaseName) {
        if (raw == null) return null;
        String p = raw.replace('\\', '/').trim();
        while (p.startsWith("\"") && p.endsWith("\"") && p.length() > 1) {
            p = p.substring(1, p.length() - 1).trim();
        }
        // Windows 批处理变量
        p = replaceIgnoreCase(p, "%~dp0", "");
        p = replaceIgnoreCase(p, "%~d0", "");
        p = replaceIgnoreCase(p, "%~p0", "");
        p = replaceIgnoreCase(p, "%cd%", "");
        p = p.replace("//", "/");
        while (p.startsWith("./")) p = p.substring(2);
        if (p.isEmpty()) return null;

        String scriptDir = "";
        if (scriptPath != null && scriptPath.contains("/")) {
            scriptDir = scriptPath.substring(0, scriptPath.lastIndexOf('/') + 1);
        }
        String full = normalize(scriptDir + p);
        if (lowerToPath.containsKey(full.toLowerCase(Locale.ROOT))) {
            return lowerToPath.get(full.toLowerCase(Locale.ROOT));
        }
        // 变量残留：按文件名兜底
        String base = p.substring(p.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (base.contains("%") || base.contains("$")) {
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            if (byBaseName.containsKey(base)) return byBaseName.get(base);
            return null;
        }
        if (byBaseName.containsKey(base)) return byBaseName.get(base);
        return null;
    }

    private static String replaceIgnoreCase(String s, String target, String repl) {
        String lower = s.toLowerCase(Locale.ROOT);
        String tl = target.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (true) {
            int idx = lower.indexOf(tl, i);
            if (idx < 0) {
                sb.append(s, i, s.length());
                break;
            }
            sb.append(s, i, idx).append(repl);
            i = idx + tl.length();
        }
        return sb.toString();
    }

    static String normalize(String p) {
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
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < st.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(st.get(i));
        }
        return sb.toString();
    }
}
