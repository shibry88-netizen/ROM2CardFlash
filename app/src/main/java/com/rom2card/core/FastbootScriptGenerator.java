package com.rom2card.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 生成电脑端 fastboot 线刷脚本（flash_all.bat / flash_all.sh），
 * 写入卡刷包的 pc_fastboot/ 目录，刷写分区与卡刷包完全一致。
 * 默认不包含任何回锁 BL 指令。
 */
public final class FastbootScriptGenerator {

    public static final String DIR = "pc_fastboot/";
    public static final String BAT_NAME = DIR + "flash_all.bat";
    public static final String SH_NAME = DIR + "flash_all.sh";
    public static final String README_NAME = DIR + "README.txt";

    /** 动态分区（逻辑分区）名称，需要在 fastbootd 中刷写，或由 super.img 整体覆盖。 */
    private static final Set<String> LOGICAL = new HashSet<>(Arrays.asList(
            "system", "vendor", "product", "odm", "odm_dlkm", "system_ext",
            "system_dlkm", "vendor_dlkm", "mi_ext", "cust", "cache",
            "my_bigball", "my_carrier", "my_heytex", "my_region", "my_stock", "preload"));

    private FastbootScriptGenerator() {
    }

    static String base(String p) {
        return p.toLowerCase(Locale.ROOT).replaceAll("_[ab]$", "");
    }

    static boolean isLogical(String p) {
        return LOGICAL.contains(base(p));
    }

    private static final class Model {
        final List<ConverterEngine.EntryInfo> physical = new ArrayList<>();
        final List<ConverterEngine.EntryInfo> logical = new ArrayList<>();
        boolean hasSuper;
        boolean wipeData;
        boolean flashRecovery;
        boolean disableVerity;
        boolean disableVerification;
        boolean custom;
        int count;
    }

    private static Model build(List<ConverterEngine.EntryInfo> entries, Options opt, Planner.Plan plan) {
        Model m = new Model();
        for (ConverterEngine.EntryInfo e : entries) {
            if (base(e.partition).equals("super")) m.hasSuper = true;
            if (isLogical(e.partition)) m.logical.add(e);
            else m.physical.add(e);
            if (base(e.partition).equals("userdata")) m.wipeData = true;
            if (base(e.partition).equals("recovery")) m.flashRecovery = true;
        }
        if (plan != null) {
            m.disableVerity = plan.disableVeritySeen;
            m.disableVerification = plan.disableVerificationSeen;
            m.custom = plan.customSelection;
        }
        m.count = entries.size();
        return m;
    }

    private static String vbmetaFlags(Model m, String partition) {
        if (!base(partition).equals("vbmeta")) return "";
        StringBuilder sb = new StringBuilder();
        if (m.disableVerity) sb.append(" --disable-verity");
        if (m.disableVerification) sb.append(" --disable-verification");
        return sb.toString();
    }

    // ---------------------------------------------------------------- Windows

    public static String bat(List<ConverterEngine.EntryInfo> entries, Options opt, Planner.Plan plan) {
        return bat(entries, opt, plan, false);
    }

    /**
     * @param root true = 独立线刷包（脚本与 images/ 同级），false = 卡刷包里的 pc_fastboot/ 子目录
     */
    public static String bat(List<ConverterEngine.EntryInfo> entries, Options opt,
                             Planner.Plan plan, boolean root) {
        String up = root ? "" : "..\\";
        Model m = build(entries, opt, plan);
        StringBuilder sb = new StringBuilder();
        sb.append("@echo off\r\n");
        sb.append("REM ============================================================\r\n");
        sb.append("REM  ROM2CardFlash - PC fastboot flash script\r\n");
        sb.append(root
                ? "REM  Standalone fastboot package (converted from a recovery zip).\r\n"
                : "REM  Generated together with the recovery flashable zip.\r\n");
        sb.append("REM  IMPORTANT: this script does NOT relock the bootloader.\r\n");
        sb.append("REM  Locking BL with a modified ROM will hard-brick the device.\r\n");
        sb.append("REM ============================================================\r\n");
        sb.append("cd /d \"%~dp0\"\r\n");
        sb.append("title ROM2CardFlash fastboot flash_all\r\n");
        sb.append("echo.\r\n");
        sb.append("echo   ROM2CardFlash - PC fastboot script\r\n");
        sb.append("echo   BL will NOT be relocked.\r\n");
        if (m.wipeData) {
            sb.append("echo   WARNING: userdata.img WILL be flashed. All data will be erased!\r\n");
        } else {
            sb.append("echo   Data will NOT be wiped.\r\n");
        }
        if (m.flashRecovery) {
            sb.append("echo   WARNING: recovery partition WILL be overwritten (TWRP/SHRP lost).\r\n");
        } else {
            sb.append("echo   Recovery partition will NOT be flashed (TWRP/SHRP kept).\r\n");
        }
        if (m.custom) {
            sb.append("echo   CUSTOM selection: only these ").append(m.count)
                    .append(" partitions will be flashed.\r\n");
        }
        sb.append("echo.\r\n");
        sb.append("echo   Press any key to continue, or close this window to abort.\r\n");
        sb.append("pause >nul\r\n");
        sb.append("echo.\r\n");
        sb.append("where fastboot >nul 2>&1\r\n");
        sb.append("if errorlevel 1 (\r\n");
        sb.append("  echo [ERROR] fastboot.exe not found. Install Android platform-tools and add it to PATH.\r\n");
        sb.append("  pause\r\n");
        sb.append("  exit /b 1\r\n");
        sb.append(")\r\n");
        sb.append("fastboot devices | findstr /i \"fastboot\" >nul\r\n");
        sb.append("if errorlevel 1 (\r\n");
        sb.append("  echo [ERROR] No fastboot device detected. Boot the phone into fastboot mode first.\r\n");
        sb.append("  pause\r\n");
        sb.append("  exit /b 1\r\n");
        sb.append(")\r\n");

        // 把补零后的镜像截回真实大小（仅对需要截断的条目）
        for (ConverterEngine.EntryInfo e : entries) {
            if (e.paddedSize != e.rawSize) {
                String p = "%~dp0" + up + e.zipName.replace('/', '\\');
                sb.append("powershell -NoProfile -Command \"$f='").append(p)
                        .append("';$s=[IO.File]::OpenWrite($f);$s.SetLength(")
                        .append(e.rawSize).append(");$s.Close()\"\r\n");
                sb.append("if errorlevel 1 (\r\n");
                sb.append("  echo [ERROR] failed to trim ").append(p).append("\r\n");
                sb.append("  goto :error\r\n");
                sb.append(")\r\n");
            }
        }

        sb.append("\r\n");
        if (!m.physical.isEmpty()) {
            sb.append("echo.\r\n");
            sb.append("echo   [1/2] Flashing physical partitions...\r\n");
            for (ConverterEngine.EntryInfo e : m.physical) {
                String p = up + e.zipName.replace('/', '\\');
                sb.append("echo   - ").append(e.partition).append(" (")
                        .append(e.rawSize / 1048576).append(" MB)\r\n");
                sb.append("fastboot").append(vbmetaFlags(m, e.partition))
                        .append(" flash ").append(e.partition).append(" \"").append(p).append("\"\r\n");
                sb.append("if errorlevel 1 goto :error\r\n");
            }
        }

        if (m.hasSuper) {
            // super.img 已包含全部逻辑分区
            if (!m.logical.isEmpty()) {
                sb.append("REM logical partitions are included in super.img, skipped:\r\n");
                for (ConverterEngine.EntryInfo e : m.logical) {
                    sb.append("REM   fastboot flash ").append(e.partition).append("\r\n");
                }
            }
        } else if (!m.logical.isEmpty()) {
            sb.append("echo.\r\n");
            sb.append("echo   [2/2] Rebooting to fastbootd for logical (dynamic) partitions...\r\n");
            sb.append("fastboot reboot fastboot\r\n");
            sb.append("if errorlevel 1 goto :error\r\n");
            sb.append("timeout /t 5 /nobreak >nul\r\n");
            sb.append("fastboot devices | findstr /i \"fastboot\" >nul\r\n");
            sb.append("if errorlevel 1 (\r\n");
            sb.append("  echo [ERROR] fastbootd not detected. Run this script again after the phone enters fastbootd.\r\n");
            sb.append("  pause\r\n");
            sb.append("  exit /b 1\r\n");
            sb.append(")\r\n");
            for (ConverterEngine.EntryInfo e : m.logical) {
                String p = up + e.zipName.replace('/', '\\');
                sb.append("echo   - ").append(e.partition).append(" (")
                        .append(e.rawSize / 1048576).append(" MB)\r\n");
                sb.append("fastboot").append(vbmetaFlags(m, e.partition))
                        .append(" flash ").append(e.partition).append(" \"").append(p).append("\"\r\n");
                sb.append("if errorlevel 1 goto :error\r\n");
            }
        }

        sb.append("\r\n");
        sb.append("REM To wipe data, uncomment the next line:\r\n");
        sb.append("REM fastboot -w\r\n");
        sb.append("\r\n");
        sb.append("REM [DANGER] Do NOT uncomment unless flashing a FULL STOCK ROM:\r\n");
        sb.append("REM fastboot flashing lock\r\n");
        sb.append("\r\n");
        sb.append("echo.\r\n");
        sb.append("echo   All partitions flashed successfully. Rebooting...\r\n");
        sb.append("fastboot reboot\r\n");
        sb.append("echo.\r\n");
        sb.append("echo   Done. Bootloader remains UNLOCKED.\r\n");
        sb.append("pause\r\n");
        sb.append("exit /b 0\r\n");
        sb.append("\r\n");
        sb.append(":error\r\n");
        sb.append("echo.\r\n");
        sb.append("echo   [FAILED] A fastboot command returned an error. Do NOT lock BL. Retry or seek help.\r\n");
        sb.append("pause\r\n");
        sb.append("exit /b 1\r\n");
        return sb.toString();
    }

    // ------------------------------------------------------------- Linux/macOS

    public static String sh(List<ConverterEngine.EntryInfo> entries, Options opt, Planner.Plan plan) {
        return sh(entries, opt, plan, false);
    }

    public static String sh(List<ConverterEngine.EntryInfo> entries, Options opt,
                            Planner.Plan plan, boolean root) {
        String up = root ? "" : "../";
        Model m = build(entries, opt, plan);
        StringBuilder sb = new StringBuilder();
        sb.append("#!/bin/sh\n");
        sb.append("# ============================================================\n");
        sb.append("#  ROM2CardFlash - PC fastboot flash script (Linux / macOS)\n");
        sb.append("#  IMPORTANT: this script does NOT relock the bootloader.\n");
        sb.append("#  Locking BL with a modified ROM will hard-brick the device.\n");
        sb.append("# ============================================================\n");
        sb.append("cd \"$(dirname \"$0\")\" || exit 1\n");
        sb.append("command -v fastboot >/dev/null 2>&1 || { echo \"[ERROR] fastboot not found in PATH (install platform-tools)\"; exit 1; }\n");
        sb.append("fastboot devices 2>/dev/null | grep -q fastboot || { echo \"[ERROR] No fastboot device detected. Boot into fastboot mode first.\"; exit 1; }\n");
        sb.append("echo\n");
        sb.append("echo   \"ROM2CardFlash - PC fastboot script\"\n");
        sb.append("echo   \"BL will NOT be relocked.\"\n");
        if (m.wipeData) {
            sb.append("echo   \"WARNING: userdata.img WILL be flashed. All data will be erased!\"\n");
        } else {
            sb.append("echo   \"Data will NOT be wiped.\"\n");
        }
        if (m.flashRecovery) {
            sb.append("echo   \"WARNING: recovery partition WILL be overwritten (TWRP/SHRP lost).\"\n");
        } else {
            sb.append("echo   \"Recovery partition will NOT be flashed (TWRP/SHRP kept).\"\n");
        }
        if (m.custom) {
            sb.append("echo   \"CUSTOM selection: only these ").append(m.count)
                    .append(" partitions will be flashed.\"\n");
        }
        sb.append("echo   \"Press Ctrl+C within 5 seconds to abort...\"\n");
        sb.append("sleep 5\n");
        sb.append("echo\n");
        sb.append("set -e\n");

        for (ConverterEngine.EntryInfo e : entries) {
            if (e.paddedSize != e.rawSize) {
                sb.append("# trim padded image back to its real size\n");
                sb.append("truncate -s ").append(e.rawSize).append(" \"").append(up)
                        .append(e.zipName).append("\"\n");
            }
        }

        if (!m.physical.isEmpty()) {
            sb.append("echo\n");
            sb.append("echo   \"[1/2] Flashing physical partitions...\"\n");
            for (ConverterEngine.EntryInfo e : m.physical) {
                sb.append("echo   \"- ").append(e.partition).append(" (")
                        .append(e.rawSize / 1048576).append(" MB)\"\n");
                sb.append("fastboot").append(vbmetaFlags(m, e.partition))
                        .append(" flash ").append(e.partition).append(" \"").append(up)
                        .append(e.zipName).append("\"\n");
            }
        }

        if (m.hasSuper) {
            if (!m.logical.isEmpty()) {
                sb.append("# logical partitions are included in super.img, skipped:\n");
                for (ConverterEngine.EntryInfo e : m.logical) {
                    sb.append("#   fastboot flash ").append(e.partition).append("\n");
                }
            }
        } else if (!m.logical.isEmpty()) {
            sb.append("echo\n");
            sb.append("echo   \"[2/2] Rebooting to fastbootd for logical (dynamic) partitions...\"\n");
            sb.append("fastboot reboot fastboot\n");
            sb.append("sleep 5\n");
            sb.append("fastboot devices 2>/dev/null | grep -q fastboot || { echo \"[ERROR] fastbootd not detected. Re-run this script after the phone enters fastbootd.\"; exit 1; }\n");
            for (ConverterEngine.EntryInfo e : m.logical) {
                sb.append("echo   \"- ").append(e.partition).append(" (")
                        .append(e.rawSize / 1048576).append(" MB)\"\n");
                sb.append("fastboot").append(vbmetaFlags(m, e.partition))
                        .append(" flash ").append(e.partition).append(" \"").append(up)
                        .append(e.zipName).append("\"\n");
            }
        }

        sb.append("echo\n");
        sb.append("# To wipe data, uncomment the next line:\n");
        sb.append("# fastboot -w\n");
        sb.append("#\n");
        sb.append("# [DANGER] Do NOT uncomment unless flashing a FULL STOCK ROM:\n");
        sb.append("# fastboot flashing lock\n");
        sb.append("\n");
        sb.append("echo\n");
        sb.append("echo   \"All partitions flashed successfully. Rebooting...\"\n");
        sb.append("fastboot reboot\n");
        sb.append("echo   \"Done. Bootloader remains UNLOCKED.\"\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ README

    public static String readme(List<ConverterEngine.EntryInfo> entries, Options opt, Planner.Plan plan) {
        return readme(entries, opt, plan, false);
    }

    public static String readme(List<ConverterEngine.EntryInfo> entries, Options opt,
                                Planner.Plan plan, boolean root) {
        String up = root ? "" : "../";
        Model m = build(entries, opt, plan);
        StringBuilder sb = new StringBuilder();
        sb.append(root ? "ROM2CardFlash 生成的线刷包（不回锁 BL）\n"
                : "ROM2CardFlash 生成的电脑线刷脚本（不回锁 BL）\n");
        sb.append("================================================\n\n");
        if (root) {
            sb.append("本目录是一个完整的 fastboot 线刷包：images/ 里是从卡刷包还原出来的镜像，\n");
            sb.append("脚本刷写的分区与卡刷包 updater-script 完全一致，没有 TWRP/SHRP 也能刷。\n\n");
        } else {
            sb.append("本目录的脚本与卡刷包写入的分区完全一致，可在没有 TWRP/SHRP 的情况下\n");
            sb.append("用电脑 fastboot 刷入同一套镜像。\n\n");
        }
        sb.append("文件说明\n");
        sb.append("  flash_all.bat   Windows 双击运行\n");
        sb.append("  flash_all.sh    Linux / macOS：chmod +x flash_all.sh && ./flash_all.sh\n");
        sb.append("  ").append(up).append("images/      镜像目录（脚本按相对路径引用，请勿单独移动脚本）\n\n");
        sb.append("使用步骤\n");
        sb.append(root
                ? "  1. 把整个线刷包 zip 解压到电脑任意目录（路径尽量不含中文和空格）。\n"
                : "  1. 把整个卡刷包 zip 解压到电脑任意目录（路径尽量不含中文和空格）。\n");
        sb.append("  2. 电脑安装 Android platform-tools，命令行执行 fastboot --version 能输出版本。\n");
        sb.append("  3. 手机关机后按住「音量下 + 电源键」进入 fastboot 模式，USB 连接电脑，\n");
        sb.append("     执行 fastboot devices 能看到设备序列号。\n");
        sb.append("  4. 运行 flash_all.bat（Windows）或 ./flash_all.sh（Linux / macOS）。\n");
        sb.append("  5. 全部成功后手机会自动重启。\n\n");
        sb.append("本次脚本将刷写以下分区\n");
        if (m.custom) {
            sb.append("（自定义选择：只刷这 ").append(m.count)
                    .append(" 个分区，其余分区保持手机上现有的版本）\n");
        }
        for (ConverterEngine.EntryInfo e : entries) {
            sb.append(String.format(Locale.ROOT, "  %-24s %8d MB%s%n",
                    e.partition, e.rawSize / 1048576,
                    isLogical(e.partition) ? "  (逻辑分区)" : ""));
        }
        sb.append("\n重要说明\n");
        sb.append("  * 脚本不包含 fastboot oem lock / fastboot flashing lock，不会回锁 BL。\n");
        sb.append("    回锁 BL 会触发校验失败导致变砖，请勿自行回锁。\n");
        if (m.wipeData) {
            sb.append("  * 本次勾选了「清除 Data」：会写入 userdata.img，手机数据将被清空。\n");
        } else {
            sb.append("  * Data 不会被清除（保留数据升级）。\n");
        }
        if (m.flashRecovery) {
            sb.append("  * 本次勾选了「包含 recovery」：会覆盖当前 TWRP/SHRP。\n");
        } else {
            sb.append("  * recovery 分区不会被刷写，TWRP/SHRP 保留。\n");
        }
        boolean anyFirmware = false;
        for (ConverterEngine.EntryInfo e : entries) {
            if (Planner.FIRMWARE.contains(base(e.partition))) anyFirmware = true;
        }
        if (anyFirmware) {
            sb.append("  * 本次包含固件分区（bootloader / xbl / abl / modem 等）：\n");
            sb.append("    线刷刷固件是常规操作，但刷错 xbl / abl 会直接变砖，请确认包与机型严格匹配。\n");
        } else {
            sb.append("  * 固件类分区（bootloader / xbl / abl / modem 等）不会刷写。\n");
        }
        if (m.hasSuper) {
            sb.append("  * 包内含 super.img：已整体刷写 super，逻辑分区（system/vendor 等）不再单独刷。\n");
        } else if (!m.logical.isEmpty()) {
            sb.append("  * 动态分区机型：脚本会先刷物理分区，再 reboot fastboot 进入 fastbootd 刷逻辑分区。\n");
            sb.append("    若镜像大小与官改包分区定义不一致，fastbootd 会报错，此时请改用带 super.img 的包。\n");
        }
        if (m.disableVerity || m.disableVerification) {
            sb.append("  * 原线刷脚本对 vbmeta 使用了 --disable-verity / --disable-verification，已保留。\n");
        }
        sb.append("  * 刷机有风险，请先备份；本工具不承担任何变砖责任。\n");
        return sb.toString();
    }
}
