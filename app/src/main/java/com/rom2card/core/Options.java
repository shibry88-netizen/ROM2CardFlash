package com.rom2card.core;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** 转换选项。 */
public final class Options {
    /** 刷入时写入 userdata 镜像（仅当包内含 userdata.img）。 */
    public boolean wipeData;
    /** 是否刷入 recovery 分区（会覆盖当前 TWRP/SHRP，默认不刷）。 */
    public boolean includeRecovery;
    /** 刷入后对分区做 MD5 校验（更慢，但更安全）。 */
    public boolean verifyAfterFlash;
    /** 跳过分区大小检查（危险）。 */
    public boolean skipPartitionSizeCheck;
    /** 包含固件类分区（危险，默认关闭）。 */
    public boolean includeFirmware;
    /** 同时生成电脑端 fastboot 线刷脚本（不回锁 BL，默认开启）。 */
    public boolean generateFastbootScript = true;
    /** 用户选择的 Root 修补镜像（源文件路径），用来替换包内原版 init_boot / boot；null 为不使用。 */
    public String rootPatchSource;
    /**
     * 转换方向：false = 线刷包 → 卡刷包（默认），true = 卡刷包 → 线刷包。
     *
     * <p>反向时固件分区不再默认跳过——线刷本来就是刷固件的正常方式，
     * 跳过 xbl / modem 只会得到一个不完整的线刷包。
     */
    public boolean toFastboot;

    /**
     * 用户在分区页手动勾选后置为 true。
     *
     * 此时 {@link #selected} 是权威清单——只写这里列出的分区；
     * 反过来说，一个都没勾（selected 为空）就是"一个都不写"，
     * 而不是回退到默认规则，所以必须用这个开关区分"没勾选过"和"全取消"。
     */
    public boolean useSelection;
    /** 选中的分区名（小写，已去掉 _a / _b 后缀）。 */
    public final Set<String> selected = new LinkedHashSet<>();

    public boolean hasSelection() {
        return useSelection;
    }

    public boolean isSelected(String partition) {
        return selected.contains(base(partition));
    }

    public void select(String partition) {
        String b = base(partition);
        if (!b.isEmpty()) selected.add(b);
    }

    /** 分区名归一化：小写 + 去掉 A/B 槽位后缀。 */
    public static String base(String partition) {
        if (partition == null) return "";
        String s = partition.trim().toLowerCase(Locale.ROOT);
        if (s.endsWith("_a") || s.endsWith("_b")) s = s.substring(0, s.length() - 2);
        return s;
    }

    public Options copy() {
        Options o = new Options();
        o.wipeData = wipeData;
        o.includeRecovery = includeRecovery;
        o.verifyAfterFlash = verifyAfterFlash;
        o.skipPartitionSizeCheck = skipPartitionSizeCheck;
        o.includeFirmware = includeFirmware;
        o.generateFastbootScript = generateFastbootScript;
        o.rootPatchSource = rootPatchSource;
        o.toFastboot = toFastboot;
        o.useSelection = useSelection;
        o.selected.addAll(selected);
        return o;
    }
}
