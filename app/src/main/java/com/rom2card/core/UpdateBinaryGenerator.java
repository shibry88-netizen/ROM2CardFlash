package com.rom2card.core;

import java.util.List;

/**
 * 生成 Recovery 刷写脚本 META-INF/com/google/android/update-binary。
 * 脚本为 POSIX sh（busybox ash），兼容 TWRP 与 SkyHawk(SHRP)。
 * 直接用 dd 按偏移读取 zip 内对齐的镜像数据并写入分区，不依赖 unzip。
 */
public final class UpdateBinaryGenerator {

    private UpdateBinaryGenerator() {
    }

    public static String generate(List<ConverterEngine.EntryInfo> entries, Options opt, Planner.Plan plan) {
        // 关键：所有偏移/大小都在 Java 侧用 long 算好，脚本只做字符串传递。
        // Recovery 的 busybox sh 在 32 位设备上算术是 32 位，$((POFF)) 一旦超过 2GB
        // 就会溢出成负数（8GB 的 super 包会导致 dd: bad -87168 这类错误），
        // 所以脚本里绝不能再出现 offset 级别的算术。
        StringBuilder parts = new StringBuilder();
        for (ConverterEngine.EntryInfo e : entries) {
            long bs = 4096;
            if (e.paddedSize >= 65536 && e.paddedSize % 65536 == 0) bs = 65536;
            long skip = e.zipOffset / bs;
            long cnt = e.paddedSize / bs;
            if (cnt <= 0) {
                bs = 4096;
                skip = e.zipOffset / 4096;
                cnt = e.paddedSize / 4096;
            }
            parts.append(e.partition).append('|')
                    .append(skip).append('|')
                    .append(cnt).append('|')
                    .append(bs).append('|')
                    .append(e.zipOffset / 1024).append('|')
                    .append(e.paddedSize / 1024).append('|')
                    .append(e.rawSize / 1024).append('|')
                    .append(sizeText(e.rawSize)).append('|')
                    .append(e.md5).append('\n');
        }

        StringBuilder warnings = new StringBuilder();
        if (plan != null) {
            if (plan.customSelection) {
                warnings.append("ui_print \"NOTE: CUSTOM partition selection.\"\n");
                warnings.append("ui_print \"      only the partitions listed below are written.\"\n");
                warnings.append("ui_print \"      system/vendor may stay on the OLD build.\"\n");
            }
            if (plan.disableVeritySeen || plan.disableVerificationSeen) {
                warnings.append("ui_print \"NOTE: original fastboot script used --disable-verity/--disable-verification\"\n");
                warnings.append("ui_print \"      vbmeta flags cannot be changed by recovery flashing.\"\n");
                warnings.append("ui_print \"      If the device fails AVB, flash a patched vbmeta manually.\"\n");
            }
            if (plan.rawBootSeen) {
                warnings.append("ui_print \"NOTE: flash:raw boot command detected and NOT converted.\"\n");
            }
            if (plan.guessedFromNames) {
                warnings.append("ui_print \"NOTE: no flash_all script found; partition names guessed from file names.\"\n");
            }
        }

        // 分区名字打进脚本：勾选了几个、是哪几个，Recovery 界面上一眼能核对，
        // 不用回头翻手机里的分析报告。
        StringBuilder partList = new StringBuilder();
        StringBuilder line = new StringBuilder();
        for (ConverterEngine.EntryInfo e : entries) {
            String nm = uiSafe(e.partition);
            if (line.length() > 0 && line.length() + nm.length() + 1 > 58) {
                partList.append("ui_print \"").append(line).append("\"\n");
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(nm);
        }
        if (line.length() > 0) partList.append("ui_print \"").append(line).append("\"\n");

        StringBuilder post = new StringBuilder();
        if (plan != null) {
            boolean eraseData = false;
            for (String p : plan.erasePartitions) {
                if (p.equalsIgnoreCase("userdata") || p.equalsIgnoreCase("data")) eraseData = true;
            }
            boolean writeData = false;
            for (ConverterEngine.EntryInfo e : entries) {
                if (e.partition.equalsIgnoreCase("userdata")) writeData = true;
            }
            if (eraseData && !writeData) {
                post.append("ui_print \"Data was NOT wiped. Wipe Data in TWRP/SHRP if the ROM requires it.\"\n");
            }
            boolean skippedRecovery = false;
            if (plan != null) {
                for (Planner.Item it : plan.items) {
                    if (it.partition.equalsIgnoreCase("recovery") && !it.include) skippedRecovery = true;
                }
            }
            if (skippedRecovery) {
                post.append("ui_print \"Recovery partition was NOT flashed (TWRP/SHRP kept).\"\n");
            }
        }
        post.append("ui_print \"Reboot to system when ready (no auto reboot).\"\n");

        return HEADER
                .replace("__VERIFY__", opt != null && opt.verifyAfterFlash ? "1" : "0")
                .replace("__SKIPCHK__", opt != null && opt.skipPartitionSizeCheck ? "1" : "0")
                .replace("__COUNT__", String.valueOf(entries.size()))
                .replace("__WARNINGS__", warnings.toString())
                .replace("__PARTLIST__", partList.toString())
                .replace("__PARTS__", parts.toString())
                .replace("__POST__", post.toString());
    }

    /** 分区名只保留 shell 与 Recovery 字体都安全的字符，避免引号把脚本搞坏。 */
    private static String uiSafe(String s) {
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
        return sb.length() == 0 ? "?" : sb.toString();
    }

    public static String updaterScript() {
        return "ui_print(\"ROM2CardFlash: fastboot ROM converted to recovery flashable zip\");\n"
                + "ui_print(\"Actual flashing is performed by META-INF/com/google/android/update-binary\");\n"
                + "ui_print(\"If you see this message, the recovery ignored update-binary. Use TWRP or SHRP.\");\n";
    }

    private static String sizeText(long bytes) {
        if (bytes <= 0) return "?";
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1024L * 1024) {
            long mb = bytes / 1048576;
            return mb + " MB";
        }
        return ((bytes + 1023) / 1024) + " KB";
    }

    private static final String HEADER =
            "#!/sbin/sh\n"
            + "# ROM2CardFlash generated update-binary (TWRP / SkyHawk compatible)\n"
            + "OUTFD=\"${2:-1}\"\n"
            + "ZIPFILE=\"${3:-}\"\n"
            + "\n"
            + "# ui_print channel: recoveries use fd as a pipe, probe before use.\n"
            + "# All redirections live inside a subshell on purpose: if a redirection\n"
            + "# fails, ash reports it AND aborts the whole script, which looks like\n"
            + "# a mysterious exit code 1 with nothing flashed.\n"
            + "UI_OK=0\n"
            + "if ( : >&\"$OUTFD\" ) 2>/dev/null; then UI_OK=1; fi\n"
            + "\n"
            + "# Log file: prefer the folder holding the zip, but when installed through\n"
            + "# sideload $3 is /sideload/package.zip on a read-only rootfs, so every\n"
            + "# candidate must be probed instead of assumed writable.\n"
            + "LOGF=\"\"\n"
            + "LOGF2=\"\"\n"
            + "picklog() {\n"
            + "  for c in \"$@\"; do\n"
            + "    [ -n \"$c\" ] || continue\n"
            + "    if ( : >> \"$c\" ) 2>/dev/null; then LOGF=\"$c\"; return 0; fi\n"
            + "  done\n"
            + "  return 1\n"
            + "}\n"
            + "# SHRP may hand over a symlink (/sideload/package.zip -> real file), so the\n"
            + "# log belongs next to the REAL file, where the user can pick it up later.\n"
            + "REALZIP=\"$(readlink -f \"$ZIPFILE\" 2>/dev/null)\"\n"
            + "[ -n \"$REALZIP\" ] || REALZIP=\"$ZIPFILE\"\n"
            + "picklog \"${REALZIP}.rom2cf.log\" \"${ZIPFILE}.rom2cf.log\" /tmp/rom2cf.log /cache/rom2cf.log /sdcard/rom2cf.log\n"
            + "if [ -n \"$LOGF\" ]; then ( : > \"$LOGF\" ) 2>/dev/null; fi\n"
            + "\n"
            + "logf() {\n"
            + "  [ -n \"$LOGF\" ] || return 0\n"
            + "  ( echo \"$*\" >> \"$LOGF\" ) 2>/dev/null\n"
            + "  return 0\n"
            + "}\n"
            + "\n"
            + "ui_print() {\n"
            + "  logf \"$*\"\n"
            + "  if [ \"$UI_OK\" = \"1\" ]; then\n"
            + "    ( echo \"ui_print $*\" >&\"$OUTFD\" ) 2>/dev/null\n"
            + "    ( echo \"ui_print\" >&\"$OUTFD\" ) 2>/dev/null\n"
            + "  else\n"
            + "    echo \"$*\"\n"
            + "  fi\n"
            + "  return 0\n"
            + "}\n"
            + "\n"
            + "# /tmp is gone after reboot, keep a copy on internal storage when possible\n"
            + "persistlog() {\n"
            + "  [ -n \"$LOGF\" ] || return 0\n"
            + "  case \"$LOGF\" in\n"
            + "    */sdcard/*) LOGF2=\"$LOGF\"; return 0 ;;\n"
            + "  esac\n"
            + "  for d in /sdcard/Download /sdcard /cache; do\n"
            + "    [ -d \"$d\" ] || continue\n"
            + "    if ( cat \"$LOGF\" > \"$d/rom2cf.log\" ) 2>/dev/null; then\n"
            + "      LOGF2=\"$d/rom2cf.log\"\n"
            + "      return 0\n"
            + "    fi\n"
            + "  done\n"
            + "  return 0\n"
            + "}\n"
            + "\n"
            + "logpath() {\n"
            + "  if [ -n \"$LOGF2\" ]; then printf '%s' \"$LOGF2\"\n"
            + "  elif [ -n \"$LOGF\" ]; then printf '%s' \"$LOGF\"\n"
            + "  else printf '%s' '(not writable)'; fi\n"
            + "}\n"
            + "\n"
            + "fail() {\n"
            + "  ui_print \" \"\n"
            + "  ui_print \"FAILED: $*\"\n"
            + "  if [ -n \"${DEV:-}\" ]; then\n"
            + "    ui_print \"  target: $DEV\"\n"
            + "    ui_print \"  ls: $(ls -l \"$DEV\" 2>&1 | head -n 1)\"\n"
            + "  fi\n"
            + "  if [ -s /tmp/rom2cf_dd_out ]; then\n"
            + "    ui_print \"  dd: $(tr '\\n' ' ' < /tmp/rom2cf_dd_out | head -c 400)\"\n"
            + "  fi\n"
            + "  if [ -s /tmp/rom2cf_dd_in ]; then\n"
            + "    ui_print \"  dd(in): $(tr '\\n' ' ' < /tmp/rom2cf_dd_in | head -c 400)\"\n"
            + "  fi\n"
            + "  ui_print \"Flash aborted. Some partitions may be half-written.\"\n"
            + "  ui_print \"Do NOT reboot. Re-flash the package or restore a backup.\"\n"
            + "  persistlog\n"
            + "  ui_print \"Log: $(logpath)\"\n"
            + "  sync\n"
            + "  exit 1\n"
            + "}\n"
            + "\n"
            + "getslotsuffix() {\n"
            + "  s=\"$(getprop ro.boot.slot_suffix 2>/dev/null)\"\n"
            + "  if [ -z \"$s\" ]; then\n"
            + "    s=\"$(sed -n 's/.*androidboot\\.slot_suffix=_*\\([ab]\\).*/\\1/p' /proc/cmdline 2>/dev/null | head -n 1)\"\n"
            + "    [ -n \"$s\" ] && s=\"_$s\"\n"
            + "  fi\n"
            + "  case \"$s\" in\n"
            + "    a) s=\"_a\" ;;\n"
            + "    b) s=\"_b\" ;;\n"
            + "  esac\n"
            + "  printf '%s\\n' \"$s\"\n"
            + "}\n"
            + "\n"
            + "findpart() {\n"
            + "  n=\"$1\"\n"
            + "  if [ -n \"$BLOCKDIR\" ] && [ -e \"$BLOCKDIR/$n\" ]; then printf '%s\\n' \"$BLOCKDIR/$n\"; return 0; fi\n"
            + "  if [ -e \"/dev/block/by-name/$n\" ]; then printf '%s\\n' \"/dev/block/by-name/$n\"; return 0; fi\n"
            + "  if [ -e \"/dev/block/bootdevice/by-name/$n\" ]; then printf '%s\\n' \"/dev/block/bootdevice/by-name/$n\"; return 0; fi\n"
            + "  for d in /dev/block/platform/*/by-name /dev/block/soc/*/by-name /dev/block/*/by-name; do\n"
            + "    if [ -e \"$d/$n\" ]; then printf '%s\\n' \"$d/$n\"; return 0; fi\n"
            + "  done\n"
            + "  if [ -e \"/dev/block/mapper/$n\" ]; then printf '%s\\n' \"/dev/block/mapper/$n\"; return 0; fi\n"
            + "  return 1\n"
            + "}\n"
            + "\n"
            + "resolve() {\n"
            + "  n=\"$1\"\n"
            + "  findpart \"$n\" && return 0\n"
            + "  case \"$n\" in\n"
            + "    *_a|*_b) return 1 ;;\n"
            + "  esac\n"
            + "  if [ -n \"$SLOT\" ]; then\n"
            + "    findpart \"$n$SLOT\" && return 0\n"
            + "  fi\n"
            + "  return 1\n"
            + "}\n"
            + "\n"
            + "# Partition size in KB (sectors/2). Everything below compares KB so that\n"
            + "# a 4GB super partition never overflows a 32-bit shell integer.\n"
            + "partsize_kb() {\n"
            + "  dev=\"$(readlink -f \"$1\" 2>/dev/null)\"\n"
            + "  [ -z \"$dev\" ] && dev=\"$1\"\n"
            + "  s=\"$(cat \"/sys/class/block/$(basename \"$dev\")/size\" 2>/dev/null)\"\n"
            + "  case \"$s\" in ''|*[!0-9]*) return 1 ;; esac\n"
            + "  printf '%s\\n' \"$((s / 2))\"\n"
            + "}\n"
            + "\n"
            + "BLOCKDIR=\"${ROM2CF_BLOCKDIR:-}\"\n"
            + "SLOT=\"${ROM2CF_SLOT:-$(getslotsuffix)}\"\n"
            + "VERIFY=\"${ROM2CF_VERIFY:-__VERIFY__}\"\n"
            + "SKIPCHK=\"${ROM2CF_SKIP_CHECK:-__SKIPCHK__}\"\n"
            + "COUNT=__COUNT__\n"
            + "DEV=\"\"\n"
            + "rm -f /tmp/rom2cf_dd_in /tmp/rom2cf_dd_out 2>/dev/null\n"
            + "\n"
            + "ui_print \" \"\n"
            + "ui_print \"======================================\"\n"
            + "ui_print \"  ROM2CardFlash (fastboot -> recovery)\"\n"
            + "ui_print \"======================================\"\n"
            + "model=\"$(getprop ro.product.model 2>/dev/null)\"\n"
            + "[ -n \"$model\" ] && ui_print \"Device: $model\"\n"
            + "if [ -n \"$SLOT\" ]; then\n"
            + "  ui_print \"Active slot: $SLOT\"\n"
            + "else\n"
            + "  ui_print \"Active slot: (non A/B device)\"\n"
            + "fi\n"
            + "ui_print \"Zip: $ZIPFILE\"\n"
            + "if [ \"$REALZIP\" != \"$ZIPFILE\" ] && [ -n \"$REALZIP\" ]; then ui_print \"Real: $REALZIP\"; fi\n"
            + "if [ ! -f \"$ZIPFILE\" ]; then\n"
            + "  ui_print \"  args: [$1] [$2] [$3]\"\n"
            + "  ui_print \"  dir: $(ls -l \"$(dirname \"$ZIPFILE\")\" 2>&1 | head -n 6 | tr '\\n' ';')\"\n"
            + "  ui_print \"  mounts: $(mount 2>/dev/null | grep -iE 'sdcard|media|usb|external|storage' | head -n 4 | tr '\\n' ';')\"\n"
            + "  fail \"Card flash zip not found or not a regular file\"\n"
            + "fi\n"
            + "ZSIZE=\"$(stat -c %s \"$ZIPFILE\" 2>/dev/null)\"\n"
            + "case \"$ZSIZE\" in ''|*[!0-9]*) ZSIZE=0 ;; esac\n"
            + "ui_print \"Zip size: $ZSIZE bytes\"\n"
            + "# KB 值走 du（64 位内部计算），避免 $((ZSIZE/1024)) 在 32 位 shell 溢出\n"
            + "ZSIZEKB=\"$(du -k \"$ZIPFILE\" 2>/dev/null | cut -f1)\"\n"
            + "case \"$ZSIZEKB\" in ''|*[!0-9]*) ZSIZEKB=0 ;; esac\n"
            + "if [ \"$ZSIZEKB\" = \"0\" ] && [ ${#ZSIZE} -gt 3 ]; then ZSIZEKB=${ZSIZE%???}; fi\n"
            + "ui_print \"Partitions to flash: $COUNT\"\n"
            + "__PARTLIST__"
            + "__WARNINGS__"
            + "ui_print \" \"\n"
            + "\n"
            + "IDX=0\n"
            + "BKEEP=\"\"\n"
            + "OKCNT=0\n"
            + "# 每行：分区|skip 块数|count 块数|块大小(KB->B)|zip 偏移KB|写入KB|镜像KB|显示大小|MD5\n"
            + "# skip/count 都是 Java 侧按 long 预计算的十进制常量，脚本不参与偏移运算。\n"
            + "while IFS='|' read -r PNAME SKIP CNT BS POFFKB PSIZEKB PORIGKB SZTXT PMD5; do\n"
            + "  [ -z \"$PNAME\" ] && continue\n"
            + "  IDX=$((IDX + 1))\n"
            + "  DEV=\"\"\n"
            + "  ui_print \"[$IDX/$COUNT] $PNAME ($SZTXT)\"\n"
            + "\n"
            + "  if [ \"$ZSIZEKB\" -gt 0 ] && [ $((POFFKB + PSIZEKB)) -gt \"$ZSIZEKB\" ]; then\n"
            + "    ui_print \"  zip size ${ZSIZEKB}KB, need $((POFFKB + PSIZEKB))KB\"\n"
            + "    fail \"Zip file is truncated ($PNAME)\"\n"
            + "  fi\n"
            + "\n"
            + "  DEV=\"$(resolve \"$PNAME\")\" || {\n"
            + "    DEV=\"\"\n"
            + "    ui_print \"  SKIP: partition not found on this device\"\n"
            + "    continue\n"
            + "  }\n"
            + "\n"
            + "  DEVSZKB=\"$(partsize_kb \"$DEV\")\"\n"
            + "  if [ -n \"$DEVSZKB\" ] && [ \"$DEVSZKB\" -gt 0 ] && [ \"$PORIGKB\" -gt \"$DEVSZKB\" ]; then\n"
            + "    if [ \"$SKIPCHK\" = \"1\" ]; then\n"
            + "      ui_print \"  WARNING: image (${PORIGKB}KB) > partition (${DEVSZKB}KB), forced\"\n"
            + "    else\n"
            + "      case \"$DEV\" in\n"
            + "        */mapper/*)\n"
            + "          ui_print \"  This is a LOGICAL partition; recovery cannot resize it.\"\n"
            + "          ui_print \"  Use a package with super.img, or use the PC fastboot script (fastbootd resizes).\" ;;\n"
            + "      esac\n"
            + "      fail \"$PNAME: image size ${PORIGKB}KB > partition size ${DEVSZKB}KB\"\n"
            + "    fi\n"
            + "  fi\n"
            + "\n"
            + "  TARGETKB=\"$PSIZEKB\"\n"
            + "  VTHIS=\"$VERIFY\"\n"
            + "  # 4KB padding 可能把存储长度顶到分区末尾之外（如 24KB 分区存 20KB 镜像）。\n"
            + "  # 镜像本身装得下，只截掉末尾补零：改成 4KB 块写到分区末尾。\n"
            + "  if [ -n \"$DEVSZKB\" ] && [ \"$DEVSZKB\" -gt 0 ] && [ \"$PSIZEKB\" -gt \"$DEVSZKB\" ]; then\n"
            + "    BS=4096\n"
            + "    CNT=$((DEVSZKB / 4))\n"
            + "    if [ \"$CNT\" -le 0 ]; then\n"
            + "      fail \"$PNAME: partition is smaller than one 4KB block (${DEVSZKB}KB)\"\n"
            + "    fi\n"
            + "    TARGETKB=$((CNT * 4))\n"
            + "    VTHIS=0\n"
            + "    ui_print \"  note: padding trimmed to partition end (${TARGETKB}KB, image ${PORIGKB}KB)\"\n"
            + "  fi\n"
            + "\n"
            + "  case \"$PNAME\" in\n"
            + "    super) ui_print \"  NOTE: writing super resets the dynamic partition layout; do not interrupt\" ;;\n"
            + "  esac\n"
            + "\n"
            + "  rm -f /tmp/rom2cf_dd_in /tmp/rom2cf_dd_out 2>/dev/null\n"
            + "  dd if=\"$ZIPFILE\" bs=$BS skip=$SKIP count=$CNT 2>/tmp/rom2cf_dd_in | dd of=\"$DEV\" bs=$BS 2>/tmp/rom2cf_dd_out\n"
            + "  rc=$?\n"
            + "  sync\n"
            + "  # 只读分区兜底：内核把 modem 这类基带分区当只读块设备，write() 直接返回\n"
            + "  # EPERM（dd 报 Operation not permitted），一个字节都不会落盘。\n"
            + "  # 先尝试 blockdev --setrw 清掉软件层面的只读标记，再原样重试一次。\n"
            + "  if [ \"$rc\" -ne 0 ] && grep -qi 'not permitted' /tmp/rom2cf_dd_out 2>/dev/null; then\n"
            + "    RDEV=\"$(readlink -f \"$DEV\" 2>/dev/null)\"\n"
            + "    [ -n \"$RDEV\" ] || RDEV=\"$DEV\"\n"
            + "    ui_print \"  partition is write-protected, clearing read-only flag ...\"\n"
            + "    if command -v blockdev >/dev/null 2>&1 && blockdev --setrw \"$RDEV\" 2>/dev/null; then\n"
            + "      rm -f /tmp/rom2cf_dd_in /tmp/rom2cf_dd_out 2>/dev/null\n"
            + "      dd if=\"$ZIPFILE\" bs=$BS skip=$SKIP count=$CNT 2>/tmp/rom2cf_dd_in | dd of=\"$DEV\" bs=$BS 2>/tmp/rom2cf_dd_out\n"
            + "      rc=$?\n"
            + "      sync\n"
            + "      if [ \"$rc\" -eq 0 ]; then ui_print \"  read-only flag cleared, retry OK\"; fi\n"
            + "    else\n"
            + "      ui_print \"  read-only flag is locked below the kernel (fastboot only)\"\n"
            + "    fi\n"
            + "  fi\n"
            + "  if [ \"$rc\" -ne 0 ]; then\n"
            + "    WOUT=\"$(sed -n 's/^\\([0-9]*\\)+[0-9]* records out.*/\\1/p' /tmp/rom2cf_dd_out 2>/dev/null | tail -n 1)\"\n"
            + "    case \"$WOUT\" in ''|*[!0-9]*) WOUT=\"\" ;; esac\n"
            + "    # 0 字节写入 = 分区一个字节都没被碰过，跳过是安全的；\n"
            + "    # 只要写了哪怕一块，分区已处于半写状态，必须立刻中止。\n"
            + "    if [ \"$WOUT\" = \"0\" ]; then\n"
            + "      case \"$PNAME\" in\n"
            + "        boot|init_boot|vendor_boot|super|dtbo|vbmeta|vbmeta_system|vbmeta_vendor|system|vendor|product|system_ext|odm|recovery)\n"
            + "          ui_print \"  nothing written, but $PNAME is a boot/system partition\" ;;\n"
            + "        *)\n"
            + "          ui_print \"  SKIPPED: protected partition, nothing written\"\n"
            + "          ui_print \"  (flash it with fastboot on a PC; continuing with the rest)\"\n"
            + "          BKEEP=\"$BKEEP $PNAME\"\n"
            + "          continue ;;\n"
            + "      esac\n"
            + "    fi\n"
            + "    fail \"dd failed on $PNAME (rc=$rc)\"\n"
            + "  fi\n"
            + "  OKCNT=$((OKCNT + 1))\n"
            + "  WOUT=\"$(sed -n 's/^\\([0-9]*\\)+[0-9]* records out.*/\\1/p' /tmp/rom2cf_dd_out 2>/dev/null | tail -n 1)\"\n"
            + "  if [ -n \"$WOUT\" ] && [ \"$WOUT\" -ne \"$CNT\" ]; then\n"
            + "    fail \"$PNAME: wrote $WOUT blocks of $BS, expected $CNT (zip read interrupted?)\"\n"
            + "  fi\n"
            + "\n"
            + "  if [ \"$VTHIS\" = \"1\" ]; then\n"
            + "    ui_print \"  verifying MD5 ...\"\n"
            + "    got=\"$(dd if=\"$DEV\" bs=$BS count=$CNT 2>/dev/null | md5sum | cut -d' ' -f1)\"\n"
            + "    if [ \"$got\" != \"$PMD5\" ]; then\n"
            + "      fail \"$PNAME: MD5 verification failed after write\"\n"
            + "    fi\n"
            + "    ui_print \"  MD5 OK\"\n"
            + "  fi\n"
            + "done <<'__ROM2CF_PARTS__'\n"
            + "__PARTS__"
            + "__ROM2CF_PARTS__\n"
            + "\n"
            + "DEV=\"\"\n"
            + "ui_print \" \"\n"
            + "if [ -n \"$BKEEP\" ]; then\n"
            + "  ui_print \"======================================\"\n"
            + "  ui_print \"  WARNING: NOT written:$BKEEP\"\n"
            + "  ui_print \"  these are protected in recovery mode.\"\n"
            + "  ui_print \"  Flash them with fastboot on a PC:\"\n"
            + "  ui_print \"    fastboot flash <name> <name>.img\"\n"
            + "  ui_print \"======================================\"\n"
            + "  if [ \"$OKCNT\" = \"0\" ]; then\n"
            + "    ui_print \"  NOTHING was flashed. Do not expect any change.\"\n"
            + "    ui_print \"======================================\"\n"
            + "  fi\n"
            + "  ui_print \"  Flash completed with WARNINGS\"\n"
            + "else\n"
            + "  ui_print \"======================================\"\n"
            + "  ui_print \"  Flash completed successfully\"\n"
            + "fi\n"
            + "ui_print \"======================================\"\n"
            + "__POST__"
            + "persistlog\n"
            + "ui_print \"Log: $(logpath)\"\n"
            + "exit 0\n";
}
