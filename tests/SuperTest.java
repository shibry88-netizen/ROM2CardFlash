import com.rom2card.core.*;
import java.io.*;
import java.util.*;

/** super.img 与逻辑分区互斥测试。 */
public class SuperTest {
    static int fail = 0;
    static void check(boolean c, String m) { System.out.println((c?"PASS ":"FAIL ")+m); if(!c) fail++; }
    static void write(File f, byte[] b) throws IOException { new FileOutputStream(f).write(b); }
    static void delete(File f){ if(f.isDirectory()){ File[] k=f.listFiles(); if(k!=null) for(File x:k) delete(x);} f.delete(); }

    public static void main(String[] a) throws Exception {
        File root = new File("/tmp/supertest"); delete(root);
        File img = new File(root, "images"); img.mkdirs();
        Random r = new Random(3);
        String[] parts = {"super","system","vendor","product","system_ext","odm","boot","dtbo","vbmeta","userdata","recovery"};
        for (String p : parts) {
            byte[] d = new byte[p.equals("super") ? 5*1024*1024 : 512*1024];
            r.nextBytes(d);
            write(new File(img, p + ".img"), d);
        }
        CoreTest.FileSource src = new CoreTest.FileSource(root);
        Planner.Plan plan = Planner.analyze(src, new Options());

        Map<String, Boolean> inc = new HashMap<>();
        for (Planner.Item it : plan.items) inc.put(it.partition.toLowerCase(Locale.ROOT), it.include);
        check(inc.get("super"), "super 被包含");
        for (String p : new String[]{"system","vendor","product","system_ext","odm"}) {
            check(!inc.get(p), p + " 被 super 覆盖而跳过");
        }
        check(inc.get("boot") && inc.get("dtbo") && inc.get("vbmeta"), "物理分区仍包含");
        check(!inc.get("userdata") && !inc.get("recovery"), "userdata/recovery 默认跳过");
        check(plan.includeCount() == 4, "最终只刷 super+boot+dtbo+vbmeta = 4，实际 " + plan.includeCount());
        check(plan.warnings.toString().contains("super"), "给出 super 跳过提示: " + plan.warnings);

        // 没有 super 时不应受影响
        delete(new File(img, "super.img"));
        Planner.Plan p2 = Planner.analyze(src, new Options());
        Map<String, Boolean> inc2 = new HashMap<>();
        for (Planner.Item it : p2.items) inc2.put(it.partition.toLowerCase(Locale.ROOT), it.include);
        check(inc2.get("system") && inc2.get("vendor"), "无 super 时逻辑分区正常包含");
        check(p2.includeCount() == 8, "无 super 时 8 个分区，实际 " + p2.includeCount());

        System.out.println(fail == 0 ? "ALL SUPER TESTS PASSED" : "FAILURES " + fail);
        if (fail > 0) System.exit(1);
    }
}
