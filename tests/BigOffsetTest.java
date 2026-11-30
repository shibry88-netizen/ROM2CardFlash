import com.rom2card.core.*;

import java.util.*;

/**
 * 大偏移分区表测试。
 *
 * 真机现场（v1.5，8.3GB 包）：super 解压后 3.6GB，update-binary 里
 *   skip=$((POFF / BS))
 * 在 32 位 busybox sh 上把 3,663,172,608 算成 -631,794,688，
 * 后面的 uefi 分区直接 dd: bad -87168。
 *
 * 修复方式：skip / count / bs 全部由 Java 用 long 预计算成十进制常量，
 * 脚本只做 KB 级别的比较。这里验证 8GB 包的分区表是否仍然正确。
 */
public class BigOffsetTest {
    static int fail = 0;

    static void check(boolean c, String m) {
        System.out.println((c ? "PASS " : "FAIL ") + m);
        if (!c) fail++;
    }

    static ConverterEngine.EntryInfo entry(String part, long offset, long padded, long raw, String md5) {
        ConverterEngine.EntryInfo e = new ConverterEngine.EntryInfo();
        e.partition = part;
        e.zipName = "images/" + part + ".img";
        e.zipOffset = offset;
        e.paddedSize = padded;
        e.rawSize = raw;
        e.md5 = md5;
        return e;
    }

    public static void main(String[] a) {
        List<ConverterEngine.EntryInfo> list = new ArrayList<>();
        long off = 0;

        long bootSize = 96L * 1024 * 1024;
        list.add(entry("boot", off, bootSize, bootSize, "aa"));
        off += bootSize;

        // super：3.6GB，跨过 2^31
        long superRaw = 3_663_172_608L;
        long superPadded = (superRaw + 4095) / 4096 * 4096;
        list.add(entry("super", off, superPadded, superRaw, "bb"));
        off += superPadded;
        check(off > 0x80000000L, "super 之后的偏移已超过 2GB (" + off + ")");

        long uefiSize = 2_842_624;
        list.add(entry("uefi", off, uefiSize, uefiSize, "cc"));
        off += uefiSize;

        String script = UpdateBinaryGenerator.generate(list, new Options(), null);

        check(!script.contains("$((POFF +") && !script.contains("$((POFF /"), "脚本不做字节级偏移算术");
        check(!script.contains("$((TARGET"), "脚本不做 TARGET 算术");

        String[] boot = CoreTest.findPartsLine(script, "boot");
        String[] sup = CoreTest.findPartsLine(script, "super");
        String[] uef = CoreTest.findPartsLine(script, "uefi");
        check(boot != null && sup != null && uef != null, "三个分区表行都存在");
        if (boot == null || sup == null || uef == null) {
            System.out.println("FAILURES: " + fail);
            System.exit(1);
        }

        // 每行：分区|skip|count|bs|offsetKB|paddedKB|rawKB|大小文本|md5
        check(Long.parseLong(boot[4]) == 0, "boot offsetKB = 0");
        check(Long.parseLong(sup[4]) == 96 * 1024, "super offsetKB = 98304，实际 " + sup[4]);
        check(Long.parseLong(uef[4]) == (96L * 1024 * 1024 + superPadded) / 1024,
                "uefi offsetKB 正确，实际 " + uef[4]);
        check(Long.parseLong(uef[4]) < Integer.MAX_VALUE, "uefi offsetKB 仍在安全范围（< 2^31）");

        long bsU = Long.parseLong(uef[3]);
        check(bsU * Long.parseLong(uef[1]) == Long.parseLong(uef[4]) * 1024,
                "uefi skip*bs 还原出 zip 偏移");
        check(bsU * Long.parseLong(uef[2]) == uefiSize, "uefi count*bs = 写入长度");

        long bsS = Long.parseLong(sup[3]);
        check(bsS * Long.parseLong(sup[1]) == 96L * 1024 * 1024, "super skip*bs = 96MB 偏移");
        check(bsS * Long.parseLong(sup[2]) == superPadded, "super count*bs = 3.6GB 长度");
        check(Long.parseLong(sup[5]) < Integer.MAX_VALUE, "super paddedKB 未溢出为负数: " + sup[5]);

        check(uef[7].equals("2 MB") || uef[7].startsWith("2"), "uefi 大小显示 " + uef[7]);
        check(sup[7].endsWith("GB"), "super 大小显示为 GB: " + sup[7]);

        // 整包 8GB 时，KB 级别的最大中间值必须远小于 2^31
        long maxKb = Long.parseLong(uef[4]) + Long.parseLong(uef[5]);
        check(maxKb < Integer.MAX_VALUE, "KB 级中间值 " + maxKb + " < 2^31");

        // 打印出来给人工核对
        System.out.println("---- parts ----");
        for (String line : script.split("\n")) {
            if (line.contains("|") && !line.contains("$(")) System.out.println(line);
        }
        System.out.println(fail == 0 ? "ALL BIGOFFSET TESTS PASSED" : ("FAILURES: " + fail));
        if (fail > 0) System.exit(1);
    }
}
