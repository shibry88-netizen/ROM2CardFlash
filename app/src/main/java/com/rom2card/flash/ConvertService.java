package com.rom2card.flash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.DocumentsContract;

import com.rom2card.core.ConverterEngine;
import com.rom2card.core.InputSource;
import com.rom2card.core.Options;
import com.rom2card.core.Planner;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;

/** 执行转换的前台服务。 */
public class ConvertService extends Service {

    public static final String EXTRA_KIND = "kind";
    public static final String EXTRA_INPUT = "input";
    public static final String EXTRA_OUTPUT = "output";
    public static final String EXTRA_WIPE = "wipe";
    public static final String EXTRA_RECOVERY = "recovery";
    public static final String EXTRA_VERIFY = "verify";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_FASTBOOT = "fastboot";
    public static final String EXTRA_ROOT_PATCH = "rootpatch";
    public static final String EXTRA_FIRMWARE = "firmware";
    /** 自定义勾选的分区名；存在即代表"只刷这些" */
    public static final String EXTRA_SELECTION = "selection";
    /** 现成的分析结果快照（PlanCodec 编码），从历史记录恢复时传入，可跳过重新扫包 */
    public static final String EXTRA_PLAN = "plan";
    /** 转换方向：true = 卡刷包 → 线刷包 */
    public static final String EXTRA_DIRECTION = "direction";

    public interface Callback {
        void progress(int pct, String text);

        void done(boolean ok, String message);
    }

    public static volatile Callback callback;
    public static volatile String lastMessage;
    public static volatile boolean lastOk;
    public static volatile int lastSeq;
    private static int seq = 0;

    private static final String CHANNEL_ID = "convert";
    private static final int NOTIF_ID = 1001;

    private PowerManager.WakeLock wakeLock;
    private NotificationManager nm;
    private long lastNotify = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        createChannel();
        Notification n = buildNotification("正在准备…", 0, true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rom2card:convert");
        wakeLock.acquire(3 * 60 * 60 * 1000L);

        final String kind = intent.getStringExtra(EXTRA_KIND);
        final String input = intent.getStringExtra(EXTRA_INPUT);
        final String output = intent.getStringExtra(EXTRA_OUTPUT);
        final String name = intent.getStringExtra(EXTRA_NAME);
        final Options opt = new Options();
        opt.wipeData = intent.getBooleanExtra(EXTRA_WIPE, false);
        opt.includeRecovery = intent.getBooleanExtra(EXTRA_RECOVERY, false);
        opt.verifyAfterFlash = intent.getBooleanExtra(EXTRA_VERIFY, false);
        opt.generateFastbootScript = intent.getBooleanExtra(EXTRA_FASTBOOT, true);
        opt.includeFirmware = intent.getBooleanExtra(EXTRA_FIRMWARE, false);
        opt.rootPatchSource = intent.getStringExtra(EXTRA_ROOT_PATCH);
        final boolean toFastboot = intent.getBooleanExtra(EXTRA_DIRECTION, false);
        opt.toFastboot = toFastboot;

        // 分区页勾选的结果必须原样带过来：服务端会重新分析一遍包，
        // 不带选择的话生成出来的包和用户看到的清单就不是同一套了。
        String[] sel = intent.getStringArrayExtra(EXTRA_SELECTION);
        if (sel != null) {
            opt.useSelection = true;
            for (String s : sel) opt.select(s);
        }

        // 历史记录恢复的会话：带上当时的分析结果，省掉一次全包扫描。
        // 解不开就退回 null，服务端照旧自己分析，不影响生成。
        Planner.Plan preset = null;
        byte[] planBytes = intent.getByteArrayExtra(EXTRA_PLAN);
        if (planBytes != null) {
            try {
                preset = com.rom2card.core.PlanCodec.decode(planBytes);
            } catch (Throwable ignore) {
                preset = null;
            }
        }
        final Planner.Plan presetPlan = preset;

        new Thread(new Runnable() {
            @Override
            public void run() {
                runConversion(kind, input, output, name, opt, presetPlan, toFastboot);
            }
        }, "rom2card-convert").start();
        return START_NOT_STICKY;
    }

    /**
     * 历史快照和当前输入源是否对得上：抽查前几个要写入的镜像路径。
     * 只做 exists()，不读内容，几毫秒的事。
     */
    private static boolean matchesSource(InputSource src, Planner.Plan plan) {
        // 卡刷包的 system.img 是 new.dat 折叠出来的虚拟条目，原始输入源里查不到
        src = com.rom2card.core.RecoveryImages.wrap(src);
        int checked = 0;
        for (Planner.Item it : plan.items) {
            if (!it.include || it.srcPath == null) continue;
            if (!src.exists(it.srcPath)) return false;
            if (++checked >= 3) break;
        }
        return checked > 0;
    }

    private void runConversion(String kind, String input, String output, String name, Options opt,
                               Planner.Plan preset, boolean toFastboot) {
        Uri outUri = Uri.parse(output);
        ContentResolver cr = getContentResolver();
        boolean ok = false;
        String message;
        try {
            post("正在读取刷机包…", 0);
            InputSource src;
            if ("dir".equals(kind)) {
                src = new ArchiveExtractor.FileSource(new File(input));
            } else if ("tree".equals(kind)) {
                TreeSource ts = new TreeSource(cr, Uri.parse(input));
                ts.scan();
                post("目录读取完成，共 " + ts.size() + " 个文件", 1);
                src = ts;
            } else {
                // 优先零解压直读，避免把 8GB 包再解一遍到缓存
                ArchiveExtractor.ZipSource zs = null;
                try {
                    zs = ArchiveExtractor.openZip(this, Uri.parse(input));
                    zs.listFiles();
                } catch (Throwable t) {
                    if (zs != null) zs.close();
                    zs = null;
                }
                if (zs != null) {
                    src = zs;
                    post("已直接读取压缩包，开始转换…", 1);
                } else {
                    post("正在解压压缩包…", 1);
                    final long start = System.currentTimeMillis();
                    File dir = ArchiveExtractor.extract(this, Uri.parse(input), name,
                            new ArchiveExtractor.Progress() {
                                @Override
                                public void progress(long done, long total, String current) {
                                    long now = System.currentTimeMillis();
                                    if (now - lastNotify < 400) return;
                                    lastNotify = now;
                                    StringBuilder sb = new StringBuilder("解压中 ");
                                    if (total > 0) {
                                        sb.append(done * 100 / total).append("%");
                                    } else {
                                        sb.append(fmt(done));
                                    }
                                    if (current != null && !current.isEmpty()) {
                                        sb.append("：").append(current);
                                    }
                                    post(sb.toString(), 2);
                                }
                            });
                    src = new ArchiveExtractor.FileSource(dir);
                }
            }

            OutputStream out = cr.openOutputStream(outUri);
            if (out == null) throw new IOException("无法创建输出文件（请选择内部存储位置）");

            // 历史快照里的路径必须和当前打开方式对得上：zip 直读带顶层目录（xxx/images/boot.img），
            // 解压后单根目录会被剥掉（images/boot.img）。对不上就老实重新分析，
            // 宁可慢一次，也不能按错位的路径读镜像。
            Planner.Plan usePlan = preset;
            if (usePlan != null && !matchesSource(src, usePlan)) {
                post("源与历史记录不一致，重新分析…", 1);
                usePlan = null;
            }

            final long totalStart = System.currentTimeMillis();
            ConverterEngine.Result r;
            try {
                if (toFastboot) {
                    r = com.rom2card.core.FastbootPackWriter.convert(src, out, opt, usePlan,
                            new com.rom2card.core.FastbootPackWriter.Listener() {
                                @Override
                                public void log(String line) {
                                    post(line, -1);
                                }

                                @Override
                                public void progress(long done, long total) {
                                    int pct = (int) (done * 100 / Math.max(1, total));
                                    long now = System.currentTimeMillis();
                                    if (now - lastNotify > 400) {
                                        lastNotify = now;
                                        post("打包中… " + pct + "%", pct);
                                    }
                                }
                            });
                } else {
                    r = ConverterEngine.convert(src, out, opt, usePlan, new ConverterEngine.Listener() {
                        @Override
                        public void log(String line) {
                            post(line, -1);
                        }

                        @Override
                        public void progress(long done, long total) {
                            int pct = (int) (done * 100 / Math.max(1, total));
                            long now = System.currentTimeMillis();
                            if (now - lastNotify > 400) {
                                lastNotify = now;
                                post("转换中… " + pct + "%", pct);
                            }
                        }
                    });
                }
            } finally {
                try {
                    out.close();
                } catch (IOException ignore) {
                    // ignore
                }
                try {
                    src.close();
                } catch (Exception ignore) {
                    // ignore
                }
            }

            StringBuilder sb = new StringBuilder();
            long totalIn = 0;
            if (r.plan != null) {
                for (com.rom2card.core.Planner.Item it : r.plan.items) {
                    if (it.rawSize > 0) totalIn += it.rawSize;
                }
            }
            long totalOut = 0;
            for (ConverterEngine.EntryInfo e : r.entries) totalOut += e.rawSize;

            boolean incomplete = !r.criticalProblems.isEmpty();
            sb.append(incomplete ? "转换完成，但缺少关键分区！"
                    : (toFastboot ? "线刷包已生成" : "卡刷包已生成")).append("\n\n");
            if (incomplete) {
                sb.append("⚠ 这个包刷不完整，先看完再决定：\n");
                for (String p : r.criticalProblems) {
                    sb.append("· ").append(p).append('\n');
                }
                sb.append('\n');
            }
            sb.append("输出: ").append(name == null ? "输出文件" : name).append('\n');
            sb.append("位置: ").append(output).append('\n');
            sb.append("大小: ").append(fmt(r.zipBytes)).append('\n');
            sb.append("内容: 包内镜像 ").append(fmt(totalIn))
                    .append(" → 实际写入 ").append(fmt(totalOut)).append('\n');

            // 把最大的几个镜像单独列出来：super 有没有进包，一眼就能看到
            if (r.plan != null && !r.plan.items.isEmpty()) {
                java.util.List<Planner.Item> big = new java.util.ArrayList<>(r.plan.items);
                java.util.Collections.sort(big, new java.util.Comparator<Planner.Item>() {
                    @Override
                    public int compare(Planner.Item a, Planner.Item b) {
                        return Long.compare(Math.max(b.rawSize, b.srcSize), Math.max(a.rawSize, a.srcSize));
                    }
                });
                sb.append("最大镜像:\n");
                for (int i = 0; i < Math.min(4, big.size()); i++) {
                    Planner.Item it = big.get(i);
                    long sz = Math.max(it.rawSize, it.srcSize);
                    if (sz <= 0) break;
                    sb.append("· ").append(it.partition).append(' ').append(fmt(sz));
                    if (it.include) {
                        sb.append("  已写入");
                    } else {
                        sb.append("  未写入");
                        if (!it.reason.isEmpty()) sb.append("（").append(it.reason).append("）");
                    }
                    sb.append('\n');
                }
            }
            sb.append("分区数: ").append(r.entries.size()).append('\n');
            long secs = (System.currentTimeMillis() - totalStart) / 1000;
            sb.append("用时: ").append(secs / 60).append(" 分 ").append(secs % 60).append(" 秒\n");

            // 关键状态一目了然
            sb.append("\n【本次设置】\n");
            if (r.plan != null && !r.plan.customNote.isEmpty()) {
                sb.append("· ").append(r.plan.customNote).append('\n');
            }
            boolean writeData = false;
            boolean writeRecovery = false;
            for (ConverterEngine.EntryInfo e : r.entries) {
                String b = e.partition.toLowerCase(java.util.Locale.ROOT).replaceAll("_[ab]$", "");
                if (b.equals("userdata")) writeData = true;
                if (b.equals("recovery")) writeRecovery = true;
            }
            if (writeData) {
                sb.append("· Data：将被清空（写入 userdata.img）\n");
            } else {
                sb.append("· Data：保留，未清除\n");
            }
            if (writeRecovery) {
                sb.append("· Recovery：将被覆盖为包内官方 Recovery（TWRP/SHRP 会丢失）\n");
            } else {
                sb.append("· Recovery：保留 TWRP/SHRP，未刷写\n");
            }
            if (r.guessedFromNames) {
                sb.append("· 分区映射：未找到 flash_all 脚本，按镜像文件名推断（刷前请核对列表）\n");
            } else if (r.plan != null && r.plan.scriptPath != null) {
                sb.append("· 分区映射：来自 ").append(r.plan.scriptPath).append('\n');
            }
            if (r.fastbootScript) {
                sb.append("· 电脑线刷脚本：已内置 pc_fastboot/flash_all.bat、flash_all.sh（不回锁 BL）\n");
            }
            if (toFastboot) {
                sb.append("· 线刷包结构：images/ 镜像目录 + flash_all.bat / flash_all.sh（脚本不回锁 BL）\n");
            }

            if (!r.skipped.isEmpty()) {
                sb.append("\n跳过 ").append(r.skipped.size()).append(" 项");
                boolean dataSkipped = false, recSkipped = false;
                for (String sk : r.skipped) {
                    String lk = sk.toLowerCase(java.util.Locale.ROOT);
                    if (lk.startsWith("userdata")) dataSkipped = true;
                    if (lk.startsWith("recovery")) recSkipped = true;
                }
                sb.append("（");
                if (dataSkipped) sb.append("userdata ");
                if (recSkipped) sb.append("recovery ");
                sb.append("固件分区等）:\n");
                for (int i = 0; i < Math.min(8, r.skipped.size()); i++) {
                    sb.append("· ").append(r.skipped.get(i)).append('\n');
                }
                if (r.skipped.size() > 8) sb.append("…\n");
            }
            if (!r.warnings.isEmpty()) {
                sb.append("\n注意:\n");
                for (int i = 0; i < Math.min(6, r.warnings.size()); i++) {
                    sb.append("· ").append(r.warnings.get(i)).append('\n');
                }
            }
            if (toFastboot) {
                sb.append("\n刷入方法: 把 zip 解压到电脑（路径别带中文空格）→ 手机进 fastboot →\n");
                sb.append("Windows 双击 flash_all.bat，Linux / macOS 运行 chmod +x flash_all.sh && ./flash_all.sh。\n");
                sb.append("脚本会校验 fastboot 和设备连接，全部成功后才重启；BL 保持解锁。");
            } else {
                sb.append("\n刷入方法: 重启到 TWRP/SHRP → 安装(Install) → 选择该 zip → 滑动确认。\n");
                sb.append("若 Recovery 开启了 zip 签名验证，请先关闭。\n");
                sb.append("\n若刷入报错（如 退出代码 1）：刷机脚本会把全部输出写到 zip 同目录的\n");
                sb.append("zip 同目录的 xxx.zip.rom2cf.log；该位置只读时改为 /sdcard/Download/rom2cf.log。\n");
                sb.append("高级 → 复制日志 导出 /tmp/recovery.log，发给我即可定位。");
            }
            message = sb.toString();
            ok = true;
        } catch (Throwable t) {
            message = "转换失败:\n" + t.getMessage();
            try {
                DocumentsContract.deleteDocument(cr, outUri);
            } catch (Exception ignore) {
                // ignore
            }
        } finally {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        }

        final boolean fOk = ok;
        final String fMsg = message;
        lastMessage = fMsg;
        lastOk = fOk;
        lastSeq = ++seq;
        String notifTitle;
        if (!fOk) {
            notifTitle = toFastboot ? "打包失败" : "转换失败";
        } else if (fMsg.startsWith("转换完成，但缺少")) {
            notifTitle = "转换完成（缺少关键分区）";
        } else {
            notifTitle = toFastboot ? "线刷包已生成" : "转换完成";
        }
        nm.notify(NOTIF_ID, buildNotification(notifTitle, 100, false));
        Callback cb = callback;
        if (cb != null) {
            new android.os.Handler(getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    Callback c = callback;
                    if (c != null) c.done(fOk, fMsg);
                }
            });
        }
        stopForeground(true);
        stopSelf();
    }

    private static String fmt(long bytes) {
        if (bytes >= 1073741824L) {
            return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1048576L) return (bytes / 1048576L) + " MB";
        return (bytes / 1024L) + " KB";
    }

    private void post(final String text, final int pct) {
        Callback cb = callback;
        if (cb != null) {
            new android.os.Handler(getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    Callback c = callback;
                    if (c != null) c.progress(pct, text);
                }
            });
        }
        long now = System.currentTimeMillis();
        if (now - lastNotify > 600) {
            lastNotify = now;
            nm.notify(NOTIF_ID, buildNotification(text, pct < 0 ? 0 : pct, true));
        }
    }

    private void createChannel() {
        nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "卡刷包转换",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("线刷包转卡刷包进度");
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text, int pct, boolean ongoing) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("ROM2CardFlash")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setProgress(100, Math.max(0, Math.min(100, pct)), false);
        return b.build();
    }
}
