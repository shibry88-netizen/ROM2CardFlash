import com.rom2card.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class ParserTest {
    static int fail = 0;
    static void check(boolean c, String m) { System.out.println((c?"PASS ":"FAIL ")+m); if(!c) fail++; }

    public static void main(String[] a) throws Exception {
        // call 子例程脚本
        File root = new File("/tmp/ptest"); delete(root);
        File img = new File(root, "images"); img.mkdirs();
        byte[] d = new byte[70000]; new Random(1).nextBytes(d);
        write(new File(img,"boot.img"), d);
        write(new File(img,"system.img"), d);
        write(new File(img,"xbl_a.img"), d);
        write(new File(img,"crclist.txt"), "abc".getBytes());
        String bat = "@echo off\r\n"
            + "call :FlashPart boot images\\boot.img\r\n"
            + "call :FlashPart system images\\system.img\r\n"
            + "call :FlashPart xbl_a images\\xbl_a.img\r\n"
            + "call :FlashPart crclist images\\crclist.txt\r\n"
            + "goto :eof\r\n"
            + ":FlashPart\r\n"
            + "fastboot flash %1 %2\r\n"
            + "goto :eof\r\n";
        write(new File(root,"flash_all.bat"), bat.getBytes("ISO-8859-1"));
        CoreTest.FileSource src = new CoreTest.FileSource(root);
        Planner.Plan p = Planner.analyze(src, new Options());
        check(p.includeCount()==2, "call 解析包含 boot+system=2，实际 "+p.includeCount());
        boolean xbl=false, crc=false;
        for (Planner.Item it : p.items) {
            if (it.partition.equals("xbl_a")) { xbl=true; check(!it.include, "xbl_a 固件跳过"); }
            if (it.partition.equals("crclist")) { crc=true; check(!it.include, "非镜像文件跳过"); }
        }
        check(xbl && crc, "所有条目都解析到");

        // 标准 sh 脚本
        List<String> lines = Arrays.asList(
            "#!/bin/sh",
            "fastboot flash boot boot.img",
            "fastboot flash system_a system.img",
            "fastboot flash vendor vendor.img",
            "fastboot erase userdata",
            "fastboot reboot");
        FlashScriptParser.Result r = FlashScriptParser.parse(lines);
        check(r.actions.size()==4, "sh 解析 4 个动作，实际 "+r.actions.size());
        check(r.actions.get(1).partition.equals("system_a"), "system_a 保留");

        System.out.println(fail==0?"ALL PARSER TESTS PASSED":"FAILURES "+fail);
        if(fail>0) System.exit(1);
    }
    static void write(File f, byte[] b) throws IOException { new FileOutputStream(f).write(b); }
    static void delete(File f){ if(f.isDirectory()){ File[] k=f.listFiles(); if(k!=null) for(File x:k) delete(x);} f.delete(); }
}
