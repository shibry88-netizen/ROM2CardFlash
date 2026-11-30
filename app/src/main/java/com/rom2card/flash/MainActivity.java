package com.rom2card.flash;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.rom2card.core.HistoryStore;
import com.rom2card.core.Options;
import com.rom2card.core.PlanCodec;
import com.rom2card.core.Planner;
import com.rom2card.flash.ui.CapsuleTabs;
import com.rom2card.flash.ui.GlassButton;
import com.rom2card.flash.ui.GlassCard;
import com.rom2card.flash.ui.GlassDialog;
import com.rom2card.flash.ui.Interp;
import com.rom2card.flash.ui.LiquidBar;
import com.rom2card.flash.ui.M3Check;
import com.rom2card.flash.ui.M3Radio;
import com.rom2card.flash.ui.M3TopBar;
import com.rom2card.flash.ui.Pill;
import com.rom2card.flash.ui.SegControl;
import com.rom2card.flash.ui.SwitchRow;
import com.rom2card.flash.ui.Ui;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 主界面：Material 3 Expressive。
 *
 * <p>大标题随滚动收缩、页面用 fade-through 切换、进度条是波浪形、
 * 卡片用 tonal 色阶而非阴影堆叠。转换链路与 v1.6 完全一致，
 * 这里只负责界面与动效。
 */
public class MainActivity extends Activity {

    private static final int REQ_TREE = 1;
    private static final int REQ_ARCHIVE = 2;
    private static final int REQ_OUT = 3;
    private static final int REQ_NOTIF = 4;

    private static final int PAGE_HOME = 0;
    private static final int PAGE_PARTS = 1;
    private static final int PAGE_TASK = 2;
    private static final int PAGE_HISTORY = 3;
    private static final int PAGE_SETTINGS = 4;

    /** 引导链：换内核、修快充 / 相机 / 指纹时的最小集合 */
    private static final String[] BOOT_PART_LIST = {
            "boot", "init_boot", "vendor_boot", "dtbo",
            "vbmeta", "vbmeta_system", "vbmeta_vendor"};

    /** 系统：整刷 super，或逐刷逻辑分区 */
    private static final String[] SYSTEM_PART_LIST = {
            "super", "system", "system_ext", "vendor", "product", "odm", "odm_dlkm",
            "vendor_dlkm", "system_dlkm", "mi_ext", "my_product", "my_bigball", "cust"};

    private Uri treeUri;
    private Uri archiveUri;
    private Uri outputUri;
    private String extractedDir;
    private String inputName;
    private String outputName;
    private Planner.Plan plan;
    private String rootPatchSource;
    private int seenSeq = -1;
    private boolean busy;

    // 页面骨架
    private FrameLayout pageHost;
    private final View[] pages = new View[5];
    private final ScrollView[] pageScrolls = new ScrollView[5];
    private CapsuleTabs tabs;
    private M3TopBar topBar;
    private int currentPage = PAGE_HOME;
    private int textPadTop;

    // 首页
    private TextView tvInput;
    private TextView tvOutput;
    private GlassButton btnAnalyze;
    private GlassButton btnZip;
    private GlassButton btnDir;
    private GlassButton btnOut;
    private GlassButton btnConvert;
    private TextView btnClear;

    // 分区页
    private TextView tvSummary;
    private TextView statIn;
    private TextView statSkip;
    private TextView statSize;
    private Pill pillCount;
    private SegControl seg;
    private LinearLayout listLayout;
    private LinearLayout altLayout;
    private int filter;
    /** 勾选后重画列表时不要重新播入场动画，否则每点一下整页都在闪 */
    private boolean suppressAnim;
    private TextView tvSelInfo;
    private TextView chipDefault;
    private TextView chipBoot;
    private TextView chipSystem;
    private TextView chipAll;
    /** 勾选的分区名（小写、无 _a/_b 后缀） */
    private final LinkedHashSet<String> chosen = new LinkedHashSet<>();
    /** 用户是否动过勾选；没动过就走默认规则 */
    private boolean customSel;

    // 任务页
    private TextView tvPct;
    private TextView tvTaskText;
    private LiquidBar bar;
    private TextView statDone;
    private TextView statTotal;
    private TextView statTime;
    private TextView tvLog;
    private final List<String> logs = new ArrayList<>();
    private long convertStart;
    /** 最近一次确定进度；-1 表示还没有拿到百分比 */
    private int lastPct = -1;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!busy && convertStart == 0) return;
            long sec = (System.currentTimeMillis() - convertStart) / 1000;
            if (statTime != null) {
                statTime.setText(sec < 60 ? (sec + " 秒")
                        : (sec / 60 + " 分 " + (sec % 60) + " 秒"));
            }
            if (busy) ticker.postDelayed(this, 1000);
        }
    };

    // 设置页
    private SwitchRow swWipe;
    private SwitchRow swRecovery;
    private SwitchRow swVerify;
    private SwitchRow swFastboot;
    private SwitchRow swFirmware;

    // 历史页
    private HistoryStore history;
    private File historyFile;
    private LinearLayout historyList;
    private Pill historyCount;
    private TextView btnClearHistory;
    /** 当前恢复自哪条历史；改过勾选或换了包就不再对应 */
    private long activeHistoryId;

    private final ConvertService.Callback serviceCallback = new ConvertService.Callback() {
        @Override
        public void progress(final int pct, final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!alive()) return;
                    onProgress(pct, text);
                }
            });
        }

        @Override
        public void done(final boolean ok, final String message) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!alive()) return;
                    seenSeq = ConvertService.lastSeq;
                    setBusy(false);
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    showResult(ok, message);
                }
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            String s = savedInstanceState.getString("tree");
            if (s != null) treeUri = Uri.parse(s);
            s = savedInstanceState.getString("archive");
            if (s != null) archiveUri = Uri.parse(s);
            s = savedInstanceState.getString("out");
            if (s != null) outputUri = Uri.parse(s);
            extractedDir = savedInstanceState.getString("extracted");
            rootPatchSource = savedInstanceState.getString("rootpatch");
            inputName = savedInstanceState.getString("inputName");
            outputName = savedInstanceState.getString("outputName");
            seenSeq = savedInstanceState.getInt("seenSeq", -1);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        applyWindow();
        historyFile = new File(getFilesDir(), "history.bin");
        history = HistoryStore.load(historyFile);
        handleIntent(getIntent());
        buildUi();
        refreshInputText();
        refreshOutputText();
        showPage(PAGE_HOME, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ConvertService.callback = serviceCallback;
        if (ConvertService.lastSeq > 0 && ConvertService.lastSeq != seenSeq && !busy) {
            seenSeq = ConvertService.lastSeq;
            showResult(ConvertService.lastOk, ConvertService.lastMessage);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (ConvertService.callback == serviceCallback) ConvertService.callback = null;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ticker.removeCallbacksAndMessages(null);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (treeUri != null) outState.putString("tree", treeUri.toString());
        if (archiveUri != null) outState.putString("archive", archiveUri.toString());
        if (outputUri != null) outState.putString("out", outputUri.toString());
        if (extractedDir != null) outState.putString("extracted", extractedDir);
        if (rootPatchSource != null) outState.putString("rootpatch", rootPatchSource);
        if (inputName != null) outState.putString("inputName", inputName);
        if (outputName != null) outState.putString("outputName", outputName);
        outState.putInt("seenSeq", seenSeq);
    }

    private boolean alive() {
        if (isFinishing()) return false;
        return Build.VERSION.SDK_INT < 17 || !isDestroyed();
    }

    private int dp(int v) {
        return Ui.dp(this, v);
    }

    private static String fmtSize(long bytes) {
        if (bytes <= 0) return "—";
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1024L * 1024) return (bytes / 1048576) + " MB";
        return ((bytes + 1023) / 1024) + " KB";
    }

    // ---------------------------------------------------------------- 窗口

    private void applyWindow() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(0x00000000);
        w.setNavigationBarColor(Ui.SURFACE_CONT);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (Build.VERSION.SDK_INT >= 23) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);

        int res = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int sb = res > 0 ? getResources().getDimensionPixelSize(res) : dp(24);
        textPadTop = sb + dp(10);
    }

    // ---------------------------------------------------------------- 骨架

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.addView(new com.rom2card.flash.ui.AuroraBackground(this),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        // 底部导航是叠在 root 上的，这里留出它的高度，否则页面底部（含 FAB）会被盖住
        column.setPadding(0, 0, 0, dp(80));
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // M3 Large Top App Bar：滚动时标题收缩、副标题淡出
        topBar = new M3TopBar(this, "线刷卡刷助手",
                "线刷包 → TWRP / SHRP 卡刷包", Math.max(0, textPadTop - dp(2)));
        topBar.addAction(R.drawable.ic_help, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHelp();
            }
        });
        column.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 页面容器
        pageHost = new FrameLayout(this);
        column.addView(pageHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        pages[PAGE_HOME] = buildHome();
        pages[PAGE_PARTS] = buildParts();
        pages[PAGE_TASK] = buildTask();
        pages[PAGE_HISTORY] = buildHistory();
        pages[PAGE_SETTINGS] = buildSettings();
        for (View p : pages) {
            p.setVisibility(View.GONE);
            pageHost.addView(p, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // M3 NavigationBar：贴底、全宽、80dp
        String[] labels = {"首页", "分区", "任务", "历史", "设置"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_parts,
                R.drawable.ic_task, R.drawable.ic_history, R.drawable.ic_gear};
        tabs = new CapsuleTabs(this, labels, icons);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(80));
        tlp.gravity = Gravity.BOTTOM;
        root.addView(tabs, tlp);
        tabs.setOnTab(new CapsuleTabs.OnTab() {
            @Override
            public void onTab(int index) {
                showPage(index, true);
            }
        });

        setContentView(root);
    }

    private ScrollView page() {
        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        sv.setVerticalScrollBarEnabled(false);
        sv.setPadding(dp(16), dp(10), dp(16), dp(28));
        return sv;
    }

    private void showPage(int idx, boolean animate) {
        if (idx == currentPage && pages[idx].getVisibility() == View.VISIBLE) return;
        if (idx == PAGE_HISTORY) renderHistory();   // 每次进来重新探测源是否还在
        View in = pages[idx];
        View out = pages[currentPage];
        currentPage = idx;
        if (tabs != null && tabs.selected() != idx) tabs.setSelected(idx, animate);
        if (topBar != null) topBar.bind(pageScrolls[idx]);

        if (!animate || !Ui.animationsEnabled(this)) {
            out.setVisibility(View.GONE);
            out.setAlpha(1f);
            out.setScaleX(1f);
            out.setScaleY(1f);
            in.setVisibility(View.VISIBLE);
            in.setAlpha(1f);
            in.setScaleX(1f);
            in.setScaleY(1f);
            in.setTranslationX(0f);
            return;
        }

        // M3 fade-through：旧页快速缩小淡出，新页稍后放大淡入
        in.animate().cancel();
        out.animate().cancel();
        in.setVisibility(View.VISIBLE);
        in.setAlpha(0f);
        in.setScaleX(1.03f);
        in.setScaleY(1.03f);
        in.setTranslationX(0f);
        in.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setStartDelay(90).setDuration(280)
                .setInterpolator(Interp.expressive()).start();

        out.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f)
                .setDuration(110).setInterpolator(Interp.standard())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        out.setVisibility(View.GONE);
                        out.setAlpha(1f);
                        out.setScaleX(1f);
                        out.setScaleY(1f);
                    }
                }).start();
    }

    // ---------------------------------------------------------------- 首页

    private LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        if (top != 0) p.topMargin = dp(top);
        return p;
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTypeface(Ui.font(bold ? Typeface.BOLD : Typeface.NORMAL));
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        return v;
    }

    private View buildHome() {
        ScrollView sv = page();
        pageScrolls[PAGE_HOME] = sv;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        // ① 来源：tonal 卡，整页视觉重心
        GlassCard inCard = new GlassCard(this);
        inCard.style(GlassCard.TONAL);
        inCard.setRadius(24);
        col.addView(inCard, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        inCard.addView(titleRow);

        TextView t = label("导入线刷包", 21f, Ui.ON_PRIMARY_CONTAINER, true);
        t.setLetterSpacing(-0.01f);
        titleRow.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(Pill.make(this, "zip / tgz", Ui.PRIMARY));

        TextView hint = label("官方包、官改包都行。直接选压缩包，或选解压后 images 的上一级目录。",
                13f, Ui.alpha(Ui.ON_PRIMARY_CONTAINER, 0.72f), false);
        hint.setLineSpacing(dp(4), 1f);
        hint.setPadding(0, dp(8), 0, dp(16));
        inCard.addView(hint);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        inCard.addView(row);

        btnZip = GlassButton.primary(this, "选择文件");
        btnZip.setCorner(26);
        btnDir = GlassButton.ghost(this, "选择目录");
        btnDir.setVariant(GlassButton.OUTLINED);
        btnDir.setCorner(26);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        blp.rightMargin = dp(10);
        row.addView(btnZip, blp);
        row.addView(btnDir, new LinearLayout.LayoutParams(0, dp(52), 1f));

        btnZip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickArchive();
            }
        });
        btnDir.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickTree();
            }
        });

        tvInput = label("尚未选择线刷包", 13f, Ui.alpha(Ui.ON_PRIMARY_CONTAINER, 0.8f), false);
        tvInput.setLineSpacing(dp(3), 1f);
        tvInput.setPadding(0, dp(14), 0, 0);
        inCard.addView(tvInput);

        btnClear = label("清理解压缓存", 12.5f, Ui.PRIMARY, true);
        btnClear.setPadding(0, dp(12), 0, 0);
        btnClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ArchiveExtractor.clean(MainActivity.this);
                extractedDir = null;
                Toast.makeText(MainActivity.this, "缓存已清理", Toast.LENGTH_SHORT).show();
            }
        });
        inCard.addView(btnClear);

        // ② 输出：描边卡，弱于来源
        GlassCard outCard = new GlassCard(this);
        outCard.style(GlassCard.OUTLINED);
        col.addView(outCard, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        outCard.addView(label("保存到", 16f, Ui.ON_SURFACE, true));
        TextView oh = label("不选也行，默认存到系统「下载」目录。",
                12.5f, Ui.ON_SURFACE_VAR, false);
        oh.setLineSpacing(dp(3), 1f);
        oh.setPadding(0, dp(5), 0, dp(12));
        outCard.addView(oh);

        btnOut = GlassButton.tonal(this, "选择保存位置");
        btnOut.setCorner(23);
        outCard.addView(btnOut, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
        btnOut.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickOutput();
            }
        });

        tvOutput = label("", 12.5f, Ui.ON_SURFACE_VAR, false);
        tvOutput.setPadding(0, dp(10), 0, 0);
        outCard.addView(tvOutput);

        // ③ 主操作
        btnAnalyze = GlassButton.primary(this, "分析包内容");
        btnAnalyze.setCorner(28);
        col.addView(btnAnalyze, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), 16));
        btnAnalyze.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (plan != null) {
                    startConvert();
                } else {
                    analyze();
                }
            }
        });

        // ④ 提示：tertiary 容器，最弱一层
        GlassCard note = new GlassCard(this);
        note.style(GlassCard.TERTIARY);
        col.addView(note, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 16));

        TextView nt = label("刷入报错时，脚本会把日志写到 zip 同目录的 "
                + "xxx.zip.rom2cf.log（只读时改写到 /sdcard/Download/rom2cf.log），"
                + "连同 Recovery 日志一起发出来即可定位。",
                12f, Ui.ON_TERTIARY_CONTAINER, false);
        nt.setLineSpacing(dp(4), 1f);
        note.addView(nt);

        return sv;
    }

    // ---------------------------------------------------------------- 分区页

    private View buildParts() {
        ScrollView sv = page();
        pageScrolls[PAGE_PARTS] = sv;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        // ① 摘要：三个数字先说话，细节放下面
        GlassCard sum = new GlassCard(this);
        col.addView(sum, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        sum.addView(titleRow);

        TextView t = label("分区清单", 18f, Ui.ON_SURFACE, true);
        titleRow.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pillCount = Pill.make(this, "未分析", Ui.INK3);
        titleRow.addView(pillCount);

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setPadding(0, dp(14), 0, 0);
        sum.addView(stats);
        statIn = bigStat(stats, "0", "写入");
        statSkip = bigStat(stats, "0", "跳过");
        statSize = bigStat(stats, "—", "预计大小");

        tvSummary = label("", 12.5f, Ui.ON_SURFACE_VAR, false);
        tvSummary.setLineSpacing(dp(4), 1f);
        tvSummary.setPadding(0, dp(12), 0, 0);
        tvSummary.setText("还没有分析。回到首页选择线刷包，点「分析包内容」。");
        sum.addView(tvSummary);

        // ② 自选分区
        GlassCard selCard = new GlassCard(this);
        selCard.style(GlassCard.OUTLINED);
        col.addView(selCard, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        selCard.addView(label("自己选分区", 16f, Ui.ON_SURFACE, true));
        TextView sh = label("勾选要写进卡刷包的分区；脚本按勾选结果重新生成，没勾的保持现状。",
                12.5f, Ui.ON_SURFACE_VAR, false);
        sh.setLineSpacing(dp(3), 1f);
        sh.setPadding(0, dp(5), 0, 0);
        selCard.addView(sh);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(12), 0, 0);
        selCard.addView(chips);

        chipDefault = chip("默认");
        chipBoot = chip("仅引导");
        chipSystem = chip("仅系统");
        chipAll = chip("全部");
        addChip(chips, chipDefault);
        addChip(chips, chipBoot);
        addChip(chips, chipSystem);
        addChip(chips, chipAll);

        chipDefault.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                customSel = false;
                chosen.clear();
                applySelection();
            }
        });
        chipBoot.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickOnly(BOOT_PART_LIST);
            }
        });
        chipSystem.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickOnly(SYSTEM_PART_LIST);
            }
        });
        chipAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmSelectAll();
            }
        });

        tvSelInfo = label("", 12.5f, Ui.PRIMARY, false);
        tvSelInfo.setLineSpacing(dp(3), 1f);
        tvSelInfo.setPadding(0, dp(10), 0, 0);
        tvSelInfo.setText("分析后可以在这里逐项勾选");
        selCard.addView(tvSelInfo);

        // ③ 过滤
        seg = new SegControl(this, new String[]{"全部", "已选", "未选"});
        seg.setIndex(0);
        col.addView(seg, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 14));
        seg.setOnSeg(new SegControl.OnSeg() {
            @Override
            public void onSeg(int index) {
                filter = index;
                renderPartList();
            }
        });

        // ④ 列表
        listLayout = new LinearLayout(this);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        col.addView(listLayout, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        altLayout = new LinearLayout(this);
        altLayout.setOrientation(LinearLayout.VERTICAL);
        col.addView(altLayout, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        // ⑤ 次要动作（主操作改成右下角的悬浮按钮）
        GlassButton share = GlassButton.text(this, "分享完整清单（排查用）");
        col.addView(share, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 8));
        share.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (plan == null) {
                    Toast.makeText(MainActivity.this, "还没有分析结果", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, "ROM2CardFlash 分析清单");
                i.putExtra(Intent.EXTRA_TEXT, plan.report());
                try {
                    startActivity(Intent.createChooser(i, "分享清单"));
                } catch (Exception e) {
                    copy(plan.report());
                }
            }
        });

        // 主操作做成 extended FAB：列表再长也不用滚到底
        FrameLayout wrap = new FrameLayout(this);
        wrap.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sv.setPadding(dp(16), dp(10), dp(16), dp(160));

        btnConvert = GlassButton.primary(this, "生成卡刷包");
        btnConvert.setCorner(20);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(58));
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.rightMargin = dp(18);
        flp.bottomMargin = dp(16);
        wrap.addView(btnConvert, flp);
        btnConvert.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startConvert();
            }
        });
        return wrap;
    }

    /** 大数字统计块：28sp 数字 + 12sp 标签，三等分。 */
    private TextView bigStat(LinearLayout parent, String value, String name) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        parent.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = label(value, 26f, Ui.ON_SURFACE, true);
        v.setLetterSpacing(-0.02f);
        col.addView(v);

        TextView l = label(name, 12f, Ui.ON_SURFACE_VAR, false);
        l.setPadding(0, dp(2), 0, 0);
        col.addView(l);
        return v;
    }

    private TextView chip(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        v.setTypeface(Ui.font(Typeface.BOLD));
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12), dp(9), dp(12), dp(9));
        v.setClickable(true);
        styleChip(v, false);
        return v;
    }

    private void addChip(LinearLayout parent, TextView v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        parent.addView(v, lp);
    }

    /** M3 filter chip：选中是主色 12% 底 + 主色文字，未选是描边。 */
    private void styleChip(TextView v, boolean on) {
        if (v == null) return;
        if (on) {
            v.setBackground(Ui.round(this, Ui.alpha(Ui.PRIMARY, 0.13f), Ui.R_S));
            v.setTextColor(Ui.PRIMARY);
        } else {
            v.setBackground(Ui.strokeRound(this, 0x00000000, Ui.OUTLINE_VARIANT, Ui.R_S));
            v.setTextColor(Ui.ON_SURFACE_VAR);
        }
    }

    private boolean selectable(Planner.Item it) {
        return it != null && !it.alternative && !it.unparsed && !it.blocked
                && it.srcPath != null && it.srcSize > 0;
    }

    /** 点一下某一行的勾选框：勾上 / 取消。 */
    private void togglePart(Planner.Item it) {
        if (plan == null || !selectable(it)) return;
        String bp = Planner.partBase(it.partition);
        if (!customSel) {
            // 第一次勾选以当前默认清单为起点，否则"点一下"会把二十几个分区全清掉
            chosen.clear();
            for (Planner.Item x : plan.items) {
                if (x.include) chosen.add(Planner.partBase(x.partition));
            }
            customSel = true;
        }
        if (!chosen.remove(bp)) chosen.add(bp);
        applySelection();
    }

    /** 只选给定的这几个分区（不存在的自动忽略）。 */
    private void pickOnly(String[] names) {
        if (plan == null) {
            Toast.makeText(this, "请先点「分析包内容」", Toast.LENGTH_SHORT).show();
            return;
        }
        Set<String> want = new LinkedHashSet<>(java.util.Arrays.asList(names));
        chosen.clear();
        for (Planner.Item it : plan.items) {
            if (!selectable(it)) continue;
            String bp = Planner.partBase(it.partition);
            if (want.contains(bp)) chosen.add(bp);
        }
        if (chosen.isEmpty()) {
            Toast.makeText(this, "这个包里没有对应的分区", Toast.LENGTH_SHORT).show();
            return;
        }
        customSel = true;
        applySelection();
    }

    private void confirmSelectAll() {
        if (plan == null) {
            Toast.makeText(this, "请先点「分析包内容」", Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog d = GlassDialog.build(this, "选中全部分区？",
                "全选会把固件分区（xbl / abl / modem / tz 等）一起写进卡刷包。\n\n"
                        + "卡刷写 bootloader 中途断电会直接变砖，只有明确需要时才这么做；"
                        + "只想修快充、换内核，用「仅引导」就够。",
                "全选", new Runnable() {
                    @Override
                    public void run() {
                        chosen.clear();
                        for (Planner.Item it : plan.items) {
                            if (selectable(it)) chosen.add(Planner.partBase(it.partition));
                        }
                        customSel = true;
                        applySelection();
                    }
                },
                "取消", null);
        GlassDialog.showAnimated(d);
    }

    /** 重算 include → 重画列表 / 摘要 / 按钮文案。不重新读包。 */
    private void applySelection() {
        if (plan == null) return;
        Planner.replan(plan, options());
        suppressAnim = true;
        renderPartList();
        suppressAnim = false;
        updateConvertLabel();
        // 任务页的"将写入 N 个"也要跟着勾选走，否则切回任务页还是旧数字
        if (tvTaskText != null) {
            tvTaskText.setText(plan.includeCount() + " 个分区将写入，预计输出 "
                    + fmtSize(plan.totalPaddedBytes()));
        }
        if (statTotal != null) statTotal.setText(String.valueOf(plan.includeCount()));
    }

    private void updateSelInfo() {
        if (tvSelInfo == null) return;
        if (plan == null) {
            tvSelInfo.setText("分析后可以在这里逐项勾选");
            return;
        }
        boolean system = false;
        boolean boot = false;
        for (Planner.Item it : plan.items) {
            if (!it.include) continue;
            String bp = Planner.partBase(it.partition);
            if (bp.equals("super") || bp.equals("system") || bp.equals("vendor")) system = true;
            if (bp.equals("boot") || bp.equals("init_boot") || bp.equals("vendor_boot")) boot = true;
        }
        StringBuilder sb = new StringBuilder();
        if (customSel) {
            sb.append("只写 ");
            int shown = 0;
            for (Planner.Item it : plan.items) {
                if (!it.include) continue;
                if (shown > 0) sb.append(" · ");
                sb.append(Planner.partBase(it.partition));
                shown++;
                if (shown >= 3) break;
            }
            if (plan.includeCount() > 3) sb.append(" 等 ").append(plan.includeCount()).append(" 个");
        } else {
            sb.append("默认规则：系统 + 引导链，跳过固件与 recovery");
        }
        if (customSel && !system) {
            sb.append(boot
                    ? "\n只换引导链：适合修快充 / 相机 / 指纹"
                    : "\n不含 system / vendor，刷完系统版本不变");
        }
        tvSelInfo.setText(sb.toString());

        styleChip(chipDefault, !customSel);
        styleChip(chipBoot, chosenMatches(BOOT_PART_LIST));
        styleChip(chipSystem, chosenMatches(SYSTEM_PART_LIST));
        styleChip(chipAll, customSel && plan.includeCount() == selectableCount());
    }

    private int selectableCount() {
        int n = 0;
        if (plan != null) {
            for (Planner.Item it : plan.items) if (selectable(it)) n++;
        }
        return n;
    }

    private boolean chosenMatches(String[] names) {
        if (!customSel || plan == null) return false;
        // 预设里有、但这个包里没有的分区（比如没有 vbmeta_vendor）不能算进"应选集合"，
        // 否则永远匹配不上，快捷按钮就永远不高亮。
        Set<String> available = new java.util.HashSet<>();
        for (Planner.Item it : plan.items) {
            if (selectable(it)) available.add(Planner.partBase(it.partition));
        }
        Set<String> want = new java.util.HashSet<>();
        for (String n : names) {
            if (available.contains(n)) want.add(n);
        }
        Set<String> got = new java.util.HashSet<>();
        for (Planner.Item it : plan.items) {
            if (it.include) got.add(Planner.partBase(it.partition));
        }
        return !want.isEmpty() && got.equals(want);
    }

    private void updateConvertLabel() {
        if (btnConvert == null) return;
        if (customSel && plan != null) {
            btnConvert.setText("生成卡刷包 · " + plan.includeCount() + " 个分区");
        } else {
            btnConvert.setText("生成卡刷包");
        }
    }

    private void renderSummary() {
        if (plan == null) {
            pillCount.update("未分析", Ui.INK3);
            if (statIn != null) statIn.setText("0");
            if (statSkip != null) statSkip.setText("0");
            if (statSize != null) statSize.setText("—");
            tvSummary.setText("还没有分析。回到首页选择线刷包，点「分析包内容」。");
            return;
        }
        int total = plan.items.size();
        int written = plan.includeCount();
        int skipped = total - written;
        pillCount.update(written + " / " + total, Ui.ACCENT);
        if (statIn != null) statIn.setText(String.valueOf(written));
        if (statSkip != null) statSkip.setText(String.valueOf(skipped));
        if (statSize != null) statSize.setText(fmtSize(plan.totalPaddedBytes()));

        StringBuilder sb = new StringBuilder();
        if (plan.scriptPath != null) {
            sb.append("\n映射来自 ").append(plan.scriptPath);
        } else if (plan.guessedFromNames) {
            sb.append("\n未找到刷机脚本，按文件名推断分区");
        }
        if (!plan.officialTool.isEmpty()) {
            sb.append("\n包里自带 ").append(plan.officialTool).append("（命令加密，按文件名处理）");
        }
        if (plan.unusedBigBytes > 0) {
            sb.append("\n⚠ 包内未使用 ").append(fmtSize(plan.unusedBigBytes)).append("：");
            for (int i = 0; i < plan.unusedBigFiles.size() && i < 3; i++) {
                if (i > 0) sb.append("；");
                sb.append(plan.unusedBigFiles.get(i));
            }
            if (plan.unusedBigFiles.size() > 3) sb.append("；…");
        }
        for (String c : plan.criticalProblems) {
            sb.append("\n⚠ ").append(c);
        }
        // 勾了固件分区必须在这张卡上就能看见，不能只藏在 warnings 里
        if (plan.customSelection) {
            for (String w : plan.warnings) {
                if (w.contains("固件分区")) {
                    sb.append("\n⚠ ").append(w);
                    break;
                }
            }
        }
        tvSummary.setText(sb.toString());
        tvSummary.setTextColor(plan.criticalProblems.isEmpty() ? Ui.INK2 : Ui.DANGER);
    }

    private void renderPartList() {
        listLayout.removeAllViews();
        altLayout.removeAllViews();
        renderSummary();
        if (plan == null) return;

        int shown = 0;
        List<Planner.Item> items = new ArrayList<>();
        for (Planner.Item it : plan.items) {
            if (filter == 1 && !it.include) continue;
            if (filter == 2 && it.include) continue;
            items.add(it);
        }

        GlassCard card = new GlassCard(this);
        card.style(GlassCard.OUTLINED);
        card.setContentPadding(0, dp(4), 0, dp(4));
        listLayout.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (final Planner.Item it : items) {
            View row = partRow(it);
            card.addView(row);
            if (shown < 14 && Ui.animationsEnabled(this) && !suppressAnim) {
                row.setAlpha(0f);
                row.setTranslationY(dp(8));
                row.animate().alpha(1f).translationY(0f)
                        .setStartDelay(Math.min(260, shown * 22))
                        .setDuration(300).setInterpolator(Interp.spring()).start();
            }
            if (items.indexOf(it) < items.size() - 1) {
                View line = new View(this);
                line.setBackgroundColor(Ui.LINE);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.7f)));
                lp.leftMargin = dp(14);
                lp.rightMargin = dp(14);
                card.addView(line, lp);
            }
            shown++;
        }

        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(filter == 1 ? "还没有勾选任何分区" : "全部分区都已选上");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            empty.setTextColor(Ui.ON_SURFACE_VAR);
            empty.setPadding(dp(16), dp(20), dp(16), dp(20));
            card.addView(empty);
        }

        buildAlternatives();
        updateSelInfo();
    }

    private View partRow(final Planner.Item it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));

        if (selectable(it)) {
            M3Check dot = new M3Check(this);
            dot.setChecked(it.include);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(20), dp(20));
            dlp.rightMargin = dp(12);
            row.addView(dot, 0, dlp);
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (busy) return;
                    togglePart(it);
                }
            });
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(line1);

        TextView name = new TextView(this);
        String title = it.alternative
                ? it.altLabel + (it.altTarget.isEmpty() ? "" : " → " + it.altTarget)
                : it.partition;
        name.setText(TextUtils.isEmpty(title) ? "?" : title);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(Ui.font(Typeface.BOLD));
        name.setTextColor(it.include ? Ui.INK : Ui.INK2);
        name.setIncludeFontPadding(false);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        line1.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String tag;
        int color;
        if (it.alternative) {
            tag = "可选";
            color = Ui.ACCENT2;
        } else if (it.include) {
            tag = "写入";
            color = Ui.ACCENT;
        } else if (it.blocked) {
            tag = "跳过";
            color = Ui.WARN;
        } else {
            tag = "跳过";
            color = Ui.INK3;
        }
        line1.addView(Pill.make(this, tag, color));

        TextView sub = new TextView(this);
        String path = it.srcPath == null ? "（镜像缺失）" : it.srcPath;
        sub.setText(path);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sub.setTextColor(Ui.INK3);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        sub.setPadding(0, dp(3), 0, 0);
        col.addView(sub);

        if (!it.include && !TextUtils.isEmpty(it.reason) && !it.alternative) {
            TextView why = new TextView(this);
            why.setText(it.reason);
            why.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            why.setTextColor(it.blocked ? Ui.WARN : Ui.INK3);
            why.setPadding(0, dp(2), 0, 0);
            col.addView(why);
        }

        TextView size = new TextView(this);
        size.setText(fmtSize(Math.max(it.rawSize, it.srcSize)));
        size.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        size.setTextColor(Ui.ON_SURFACE_VAR);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(10);
        row.addView(size, slp);

        return row;
    }

    private void buildAlternatives() {
        if (plan == null) return;
        final List<Planner.Item> alts = plan.alternatives();
        if (alts.isEmpty()) return;

        GlassCard card = new GlassCard(this);
        card.style(GlassCard.OUTLINED);
        altLayout.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView t = new TextView(this);
        t.setText("Root 修补镜像（可选）");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        t.setTypeface(Ui.font(Typeface.BOLD));
        t.setTextColor(Ui.INK);
        t.setIncludeFontPadding(false);
        card.addView(t);

        TextView s = new TextView(this);
        s.setText("单选，替换包内原版 boot / init_boot；不需要 Root 就选第一个");
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        s.setTextColor(Ui.INK3);
        s.setPadding(0, dp(4), 0, dp(6));
        card.addView(s);

        addAltRow(card, null, "不使用（刷包内原版）", "");
        for (Planner.Item it : alts) {
            if (it.altTarget.isEmpty()) continue;
            addAltRow(card, it, it.altLabel + " → " + it.altTarget,
                    String.format(java.util.Locale.ROOT, "%.1f MB", it.paddedSize() / 1048576.0));
        }
    }

    private void addAltRow(GlassCard parent, final Planner.Item item, String label, String meta) {
        final String src = item == null ? null : item.srcPath;
        boolean on = src == null ? rootPatchSource == null : src.equals(rootPatchSource);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));
        row.setClickable(true);

        M3Radio dot = new M3Radio(this);
        dot.setChecked(on);
        row.addView(dot, new LinearLayout.LayoutParams(dp(20), dp(20)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTextColor(Ui.INK);
        tv.setPadding(dp(10), 0, 0, 0);
        row.addView(tv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(meta)) {
            TextView m = new TextView(this);
            m.setText(meta);
            m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            m.setTextColor(Ui.INK3);
            row.addView(m);
        }
        parent.addView(row);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (src == null) {
                    if (rootPatchSource == null) return;
                    rootPatchSource = null;
                } else {
                    if (src.equals(rootPatchSource)) return;
                    rootPatchSource = src;
                }
                analyze();
            }
        });
    }

    // ---------------------------------------------------------------- 任务页

    private View buildTask() {
        ScrollView sv = page();
        pageScrolls[PAGE_TASK] = sv;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        GlassCard card = new GlassCard(this);
        card.setRadius(24);
        col.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0));

        tvPct = label("待开始", 38f, Ui.ON_SURFACE, true);
        tvPct.setLetterSpacing(-0.03f);
        card.addView(tvPct);

        tvTaskText = label("选择线刷包 → 分析 → 生成卡刷包", 13.5f, Ui.ON_SURFACE_VAR, false);
        tvTaskText.setLineSpacing(dp(3), 1f);
        tvTaskText.setPadding(0, dp(6), 0, dp(18));
        card.addView(tvTaskText);

        bar = new LiquidBar(this);
        card.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(stats, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 16));

        statDone = stat(stats, "0", "已写分区");
        statTotal = stat(stats, "0", "总分区");
        statTime = stat(stats, "0 秒", "已用时");

        // 日志：最低一层的表面，等宽字，像终端
        TextView logTitle = label("实时日志", 14f, Ui.ON_SURFACE, true);
        col.addView(logTitle, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 20));

        tvLog = new TextView(this);
        tvLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvLog.setTextColor(Ui.ON_SURFACE_VAR);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setLineSpacing(dp(4), 1f);
        tvLog.setText("等待开始…");
        GlassCard logCard = new GlassCard(this);
        logCard.style(GlassCard.OUTLINED);
        logCard.setRadius(12);
        logCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        logCard.addView(tvLog);
        col.addView(logCard, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        GlassButton back = GlassButton.ghost(this, "回到分区清单");
        back.setCorner(26);
        col.addView(back, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 16));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPage(PAGE_PARTS, true);
            }
        });

        return sv;
    }

    private TextView stat(LinearLayout parent, String value, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        parent.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        v.setTypeface(Ui.font(Typeface.BOLD));
        v.setTextColor(Ui.ON_SURFACE);
        v.setIncludeFontPadding(false);
        v.setLetterSpacing(-0.02f);
        col.addView(v);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        l.setTextColor(Ui.INK3);
        l.setPadding(0, dp(3), 0, 0);
        col.addView(l);
        return v;
    }

    // ---------------------------------------------------------------- 历史页

    private View buildHistory() {
        ScrollView sv = page();
        pageScrolls[PAGE_HISTORY] = sv;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        // ① 说明卡：和首页的「导入线刷包」同一层级，用 tonal 面
        GlassCard head = new GlassCard(this);
        head.style(GlassCard.TONAL);
        head.setRadius(24);
        col.addView(head, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(titleRow);

        TextView t = label("解析历史", 21f, Ui.ON_PRIMARY_CONTAINER, true);
        t.setLetterSpacing(-0.01f);
        titleRow.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        historyCount = Pill.make(this, "0 条", Ui.PRIMARY);
        titleRow.addView(historyCount);

        TextView hint = label("解析过的一次就记住了。点一下直接回到分区表，"
                + "不用重新选包、不用重新扫目录、不用重新解压。",
                13f, Ui.alpha(Ui.ON_PRIMARY_CONTAINER, 0.72f), false);
        hint.setLineSpacing(dp(4), 1f);
        hint.setPadding(0, dp(8), 0, 0);
        head.addView(hint);

        btnClearHistory = label("清空全部记录", 12.5f, Ui.PRIMARY, true);
        btnClearHistory.setPadding(0, dp(14), 0, 0);
        head.addView(btnClearHistory);
        btnClearHistory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearHistory();
            }
        });

        // ② 记录列表
        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        col.addView(historyList, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        // ③ 尾注：说清楚上限和缓存的关系，免得用户以为记录丢了是 bug
        TextView foot = label("最多保留 " + HistoryStore.MAX + " 条，再多了自动删最早的。"
                + "记录只存分区表和选项，不存镜像本身；压缩包删了或缓存清了，"
                + "下次生成时会重新解压一次。",
                11.5f, Ui.INK3, false);
        foot.setLineSpacing(dp(3), 1f);
        foot.setPadding(dp(2), dp(14), dp(2), 0);
        col.addView(foot);

        renderHistory();
        return sv;
    }

    private void renderHistory() {
        if (historyList == null) return;
        if (history == null) history = new HistoryStore();
        historyList.removeAllViews();

        int n = history.size();
        if (historyCount != null) {
            historyCount.update(n + " 条", n > 0 ? Ui.PRIMARY : Ui.INK3);
        }
        if (btnClearHistory != null) {
            btnClearHistory.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        }

        if (n == 0) {
            GlassCard empty = new GlassCard(this);
            empty.style(GlassCard.OUTLINED);
            empty.setRadius(20);
            TextView a = label("还没有解析记录", 15f, Ui.ON_SURFACE, true);
            a.setGravity(Gravity.CENTER);
            TextView b = label("在首页选好线刷包、点「分析包内容」，\n记录会自动出现在这里。",
                    12.5f, Ui.ON_SURFACE_VAR, false);
            b.setGravity(Gravity.CENTER);
            b.setLineSpacing(dp(4), 1f);
            b.setPadding(0, dp(8), 0, dp(8));
            empty.addView(a);
            empty.addView(b);
            historyList.addView(empty, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0));
            return;
        }

        for (int i = 0; i < n; i++) {
            HistoryStore.Entry e = history.list().get(i);
            e.alive = historyAlive(e);
            View card = historyCard(e);
            historyList.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, i == 0 ? 0 : 10));
        }
    }

    private View historyCard(final HistoryStore.Entry e) {
        GlassCard card = new GlassCard(this);
        card.setRadius(20);
        card.style(e.id == activeHistoryId ? GlassCard.TONAL : GlassCard.FILLED);
        boolean onTonal = e.id == activeHistoryId;
        int titleColor = onTonal ? Ui.ON_PRIMARY_CONTAINER : Ui.ON_SURFACE;
        int bodyColor = onTonal
                ? Ui.alpha(Ui.ON_PRIMARY_CONTAINER, 0.72f) : Ui.ON_SURFACE_VAR;

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top);

        TextView name = label(e.name == null || e.name.isEmpty() ? "未命名线刷包" : e.name,
                16f, titleColor, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLineSpacing(dp(2), 1f);
        top.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView more = new ImageView(this);
        more.setImageResource(R.drawable.ic_more);
        more.setColorFilter(onTonal ? Ui.ON_PRIMARY_CONTAINER : Ui.INK3);
        more.setPadding(dp(7), dp(7), dp(7), dp(7));
        more.setClickable(true);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(38), dp(38));
        mlp.leftMargin = dp(4);
        top.addView(more, mlp);
        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDeleteHistory(e);
            }
        });

        TextView meta = label(historyMeta(e), 12.5f, bodyColor, false);
        meta.setPadding(0, dp(6), dp(6), 0);
        meta.setLineSpacing(dp(3), 1f);
        card.addView(meta);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, dp(10), 0, 0);
        card.addView(foot);

        TextView time = label(relTime(e.time), 11.5f,
                onTonal ? Ui.alpha(Ui.ON_PRIMARY_CONTAINER, 0.6f) : Ui.INK3, false);
        foot.addView(time, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String stText;
        int stColor;
        if (!e.alive) {
            stText = "源已失效";
            stColor = Ui.ERROR;
        } else if (onTonal) {
            stText = "当前";
            stColor = Ui.TERTIARY;
        } else {
            stText = "可恢复";
            stColor = Ui.PRIMARY;
        }
        foot.addView(Pill.make(this, stText, stColor));

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreHistory(e);
            }
        });
        return card;
    }

    /** Plan 深拷贝：历史里存的和界面上用的是两份，勾选不会反向改掉存档。 */
    private Planner.Plan copyPlan(Planner.Plan p) {
        if (p == null) return null;
        try {
            return PlanCodec.decode(PlanCodec.encode(p));
        } catch (Exception e) {
            return null;
        }
    }

    private String historyMeta(HistoryStore.Entry e) {        StringBuilder sb = new StringBuilder("tree".equals(e.kind) ? "文件夹" : "压缩包");
        if (e.totalBytes > 0) sb.append(" · ").append(fmtSize(e.totalBytes));
        sb.append(" · 写入 ").append(e.includeCount).append(" / ").append(e.itemCount);
        if (e.useSelection) sb.append("（自选）");
        if (e.extractedDir != null && new File(e.extractedDir).isDirectory()) {
            sb.append(" · 已缓存");
        }
        return sb.toString();
    }

    private String relTime(long t) {
        long d = System.currentTimeMillis() - t;
        if (d < 0) d = 0;
        if (d < 60_000L) return "刚刚";
        if (d < 3600_000L) return (d / 60_000L) + " 分钟前";
        if (d < 86400_000L) return (d / 3600_000L) + " 小时前";
        if (d < 7 * 86400_000L) return (d / 86400_000L) + " 天前";
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new java.util.Date(t));
    }

    /** 历史记录对应的源现在还能不能打开。只做一次轻量探测，不扫目录。 */
    private boolean historyAlive(HistoryStore.Entry e) {
        if (e == null || e.source == null || e.source.isEmpty()) return false;
        if ("tree".equals(e.kind)) {
            Cursor c = null;
            try {
                c = getContentResolver().query(Uri.parse(e.source),
                        new String[]{"document_id"}, null, null, null);
                return c != null && c.moveToFirst();
            } catch (Throwable t) {
                return false;
            } finally {
                if (c != null) c.close();
            }
        }
        if (e.extractedDir != null && new File(e.extractedDir).isDirectory()) return true;
        android.content.res.AssetFileDescriptor fd = null;
        try {
            fd = getContentResolver().openAssetFileDescriptor(Uri.parse(e.source), "r");
            return fd != null;
        } catch (Throwable t) {
            return false;
        } finally {
            if (fd != null) {
                try {
                    fd.close();
                } catch (Exception ignore) {
                    // ignore
                }
            }
        }
    }

    /** 从历史回到分区页：全程只读内存里的 Plan 快照，不碰源文件。 */
    private void restoreHistory(HistoryStore.Entry e) {
        if (busy) {
            Toast.makeText(this, "正在转换，等这次结束再切换", Toast.LENGTH_SHORT).show();
            return;
        }
        if (e == null || e.plan == null) {
            Toast.makeText(this, "这条记录的数据不完整，请重新解析", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!e.alive) {
            Toast.makeText(this, "源文件已不在了，只能查看分区表；生成前需要重新选包",
                    Toast.LENGTH_LONG).show();
        }

        plan = copyPlan(e.plan);
        if (plan == null) {
            Toast.makeText(this, "这条记录的数据不完整，请重新解析", Toast.LENGTH_SHORT).show();
            return;
        }
        activeHistoryId = e.id;
        if ("tree".equals(e.kind)) {
            treeUri = Uri.parse(e.source);
            archiveUri = null;
            extractedDir = null;
        } else {
            archiveUri = Uri.parse(e.source);
            treeUri = null;
            extractedDir = e.extractedDir;
        }
        inputName = e.name;
        rootPatchSource = null;

        // 选项和勾选一起回到当时的状态
        if (swWipe != null) swWipe.setChecked(e.optWipe);
        if (swRecovery != null) swRecovery.setChecked(e.optRecovery);
        if (swVerify != null) swVerify.setChecked(e.optVerify);
        if (swFastboot != null) swFastboot.setChecked(e.optFastboot);
        if (swFirmware != null) swFirmware.setChecked(e.optFirmware);

        customSel = e.useSelection;
        chosen.clear();
        chosen.addAll(e.selected);
        Planner.replan(plan, options());

        refreshInputText();
        refreshOutputText();
        if (btnAnalyze != null) btnAnalyze.setText("生成卡刷包");
        if (bar != null) {
            bar.setIndeterminate(false);
            bar.setImmediate(0);
        }
        if (tvPct != null) tvPct.setText("已恢复");
        if (tvTaskText != null) {
            tvTaskText.setText(plan.includeCount() + " 个分区将写入，预计输出 "
                    + fmtSize(plan.totalPaddedBytes()));
        }
        if (statTotal != null) statTotal.setText(String.valueOf(plan.includeCount()));
        if (statDone != null) statDone.setText("0");
        filter = 0;
        if (seg != null) seg.setIndex(0);
        renderPartList();
        updateSelInfo();
        updateConvertLabel();
        renderHistory();
        showPage(PAGE_PARTS, true);
    }

    private void confirmDeleteHistory(final HistoryStore.Entry e) {
        Dialog d = GlassDialog.build(this, "删除这条记录？",
                "只删历史记录，不动手机里的线刷包和已经生成的卡刷包。",
                "删除", new Runnable() {
                    @Override
                    public void run() {
                        history.remove(e.id);
                        if (activeHistoryId == e.id) activeHistoryId = 0;
                        saveHistory();
                        renderHistory();
                    }
                }, "取消", null);
        GlassDialog.showAnimated(d);
    }

    private void confirmClearHistory() {
        if (history == null || history.isEmpty()) return;
        Dialog d = GlassDialog.build(this, "清空全部解析记录？",
                "共 " + history.size() + " 条。清空后需要重新选包、重新分析才能回到分区表，"
                        + "线刷包本身不受影响。",
                "清空", new Runnable() {
                    @Override
                    public void run() {
                        history.clear();
                        activeHistoryId = 0;
                        saveHistory();
                        renderHistory();
                    }
                }, "取消", null);
        GlassDialog.showAnimated(d);
    }

    /** 把当前分析与勾选状态写进历史。分析成功、生成成功后各存一次。 */
    private void recordHistory() {
        if (plan == null || history == null) return;
        String kind;
        String source;
        if (archiveUri != null) {
            kind = "zip";
            source = archiveUri.toString();
        } else if (treeUri != null) {
            kind = "tree";
            source = treeUri.toString();
        } else {
            return;
        }

        HistoryStore.Entry e = new HistoryStore.Entry();
        e.time = System.currentTimeMillis();
        e.name = inputName == null ? "" : inputName;
        e.kind = kind;
        e.source = source;
        e.extractedDir = extractedDir;
        e.optWipe = options().wipeData;
        e.optRecovery = options().includeRecovery;
        e.optVerify = options().verifyAfterFlash;
        e.optFastboot = options().generateFastbootScript;
        e.optFirmware = options().includeFirmware;
        e.useSelection = customSel;
        e.selected.addAll(chosen);
        e.itemCount = plan.items.size();
        e.includeCount = plan.includeCount();
        e.totalBytes = plan.totalPaddedBytes();
        e.plan = copyPlan(plan);
        if (e.plan == null) return;

        HistoryStore.Entry old = history.find(kind, source);
        if (old != null) {
            e.id = old.id;   // 同一来源沿用 id，列表里的「当前」标记不会跳
        }
        history.put(e);
        activeHistoryId = e.id;
        saveHistory();
        renderHistory();
    }

    /**
     * 历史只有几十 KB，直接同步写：后台线程写会和下一次 put 抢同一份 entries，
     * 落盘这点耗时远小于一次重解析，不值得为它引入并发。
     */
    private void saveHistory() {
        if (history == null || historyFile == null) return;
        try {
            history.save(historyFile);
        } catch (Exception ignore) {
            // 历史写不进去不影响主流程
        }
    }

    // ---------------------------------------------------------------- 设置页

    private View buildSettings() {
        ScrollView sv = page();
        pageScrolls[PAGE_SETTINGS] = sv;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        GlassCard card = new GlassCard(this);
        col.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0));

        TextView t = label("刷写默认值", 16f, Ui.ON_SURFACE, true);
        t.setPadding(0, 0, 0, dp(4));
        card.addView(t);

        swWipe = new SwitchRow(this, "清除 Data", "默认保留；只有写入包内 userdata.img 才需要打开", false);
        swRecovery = new SwitchRow(this, "包含 recovery", "默认不刷，避免覆盖当前 TWRP / SHRP", false);
        swVerify = new SwitchRow(this, "刷入后校验 MD5", "更安全，约多花 30% 时间", false);
        swFastboot = new SwitchRow(this, "生成 fastboot 线刷脚本", "不回锁 BL，附带 pc_fastboot/", true);
        card.addView(swWipe);
        divider(card);
        card.addView(swRecovery);
        divider(card);
        card.addView(swVerify);
        divider(card);
        card.addView(swFastboot);

        GlassCard danger = new GlassCard(this);
        danger.style(GlassCard.ERROR);
        col.addView(danger, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        TextView dt = label("危险选项", 13f, Ui.ON_ERROR_CONTAINER, true);
        dt.setPadding(0, 0, 0, dp(4));
        danger.addView(dt);

        swFirmware = new SwitchRow(this, "包含固件分区",
                "bootloader / xbl / modem 等，刷错会变砖", false);
        swFirmware.setDanger(true);
        danger.addView(swFirmware);
        swFirmware.setOnChecked(new SwitchRow.OnCheckedChange() {
            @Override
            public void onChanged(boolean checked) {
                if (!checked) return;
                Dialog d = GlassDialog.build(MainActivity.this, "确定要包含固件分区？",
                        "bootloader、xbl、modem 这些分区刷错会直接变砖，且卡刷写固件本身风险很高。\n\n"
                                + "只有在你明确知道自己在做什么、并且已经有线刷救砖方案时才打开。",
                        "仍然打开", new Runnable() {
                            @Override
                            public void run() {
                                swFirmware.setChecked(true);
                            }
                        },
                        "取消", new Runnable() {
                            @Override
                            public void run() {
                                swFirmware.setChecked(false);
                            }
                        });
                GlassDialog.showAnimated(d);
            }
        });

        GlassCard about = new GlassCard(this);
        about.style(GlassCard.OUTLINED);
        col.addView(about, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        about.addView(label("关于", 16f, Ui.ON_SURFACE, true));

        TextView ver = label(appVersion(), 12f, Ui.ON_SURFACE_VAR, false);
        ver.setPadding(0, dp(6), 0, dp(14));
        about.addView(ver);

        GlassButton help = GlassButton.tonal(this, "使用说明 / 常见问题");
        help.setCorner(24);
        about.addView(help, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        help.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHelp();
            }
        });

        GlassButton clean = GlassButton.text(this, "清理解压缓存");
        about.addView(clean, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44), 4));
        clean.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ArchiveExtractor.clean(MainActivity.this);
                extractedDir = null;
                Toast.makeText(MainActivity.this, "缓存已清理", Toast.LENGTH_SHORT).show();
            }
        });

        TextView foot = label("输出位置请选内部存储。FAT32 的 SD 卡单文件不能超过 4GB，8GB 的包会写失败。",
                11.5f, Ui.ON_SURFACE_VAR, false);
        foot.setLineSpacing(dp(4), 1f);
        foot.setPadding(dp(4), dp(16), dp(4), 0);
        col.addView(foot);

        return sv;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.7f)));
        parent.addView(line, lp);
    }

    // ---------------------------------------------------------------- 业务

    /** 换了输入包：勾选、历史标记、主按钮文案都回到初始状态。 */
    private void resetSel() {
        customSel = false;
        chosen.clear();
        activeHistoryId = 0;
        if (btnAnalyze != null) btnAnalyze.setText("分析包内容");
    }

    private Options options() {        Options o = new Options();
        o.wipeData = swWipe != null && swWipe.isChecked();
        o.includeRecovery = swRecovery != null && swRecovery.isChecked();
        o.verifyAfterFlash = swVerify != null && swVerify.isChecked();
        o.generateFastbootScript = swFastboot == null || swFastboot.isChecked();
        o.includeFirmware = swFirmware != null && swFirmware.isChecked();
        o.rootPatchSource = rootPatchSource;
        o.useSelection = customSel;
        if (customSel) o.selected.addAll(chosen);
        return o;
    }

    /** 从“用其他应用打开 / 分享”进入时，直接把该文件当成线刷包。 */
    private void handleIntent(Intent it) {
        if (it == null) return;
        Uri u = it.getData();
        if (u == null && Intent.ACTION_SEND.equals(it.getAction())) {
            Object extra = it.getParcelableExtra(Intent.EXTRA_STREAM);
            if (extra instanceof Uri) u = (Uri) extra;
        }
        if (u == null) return;
        archiveUri = u;
        treeUri = null;
        extractedDir = null;
        plan = null;
        resetSel();
        try {
            getContentResolver().takePersistableUriPermission(u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignore) {
            // 临时授权也能读
        }
        inputName = displayName(u);
    }

    /** 没选输出位置时自动落到系统「下载」目录，省一步 SAF。 */
    private Uri ensureOutput() {
        if (outputUri != null) return outputUri;
        String base = "rom";
        if (inputName != null) {
            String n = inputName;
            int dot = n.lastIndexOf('.');
            if (dot > 0) n = n.substring(0, dot);
            n = n.replaceAll("[^A-Za-z0-9._-]", "_");
            if (n.length() > 0) base = n;
        }
        String name = base + "_cardflash.zip";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u != null) {
                    outputUri = u;
                    outputName = name;
                    refreshOutputText();
                    return u;
                }
            }
            File dir = getExternalFilesDir(null);
            if (dir != null) {
                outputUri = Uri.fromFile(new File(dir, name));
                outputName = name;
                refreshOutputText();
                return outputUri;
            }
        } catch (Exception ignore) {
            // 落到下面的提示
        }
        return null;
    }

    private void pickTree() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        startActivityForResult(i, REQ_TREE);
    }

    private void pickArchive() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_ARCHIVE);
    }

    private void pickOutput() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        String base = "rom";
        if (inputName != null) {
            String n = inputName;
            int dot = n.lastIndexOf('.');
            if (dot > 0) n = n.substring(0, dot);
            n = n.replaceAll("[^A-Za-z0-9._-]", "_");
            if (n.length() > 0) base = n;
        }
        i.putExtra(Intent.EXTRA_TITLE, base + "_cardflash.zip");
        startActivityForResult(i, REQ_OUT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        ContentResolver cr = getContentResolver();
        if (requestCode == REQ_TREE) {
            treeUri = uri;
            archiveUri = null;
            extractedDir = null;
            plan = null;
            resetSel();
            try {
                cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignore) {
                // ignore
            }
            inputName = displayName(uri);
            refreshInputText();
            btnAnalyze.setText("分析包内容");
            Toast.makeText(this, "已选择文件夹，点「分析包内容」", Toast.LENGTH_SHORT).show();
        } else if (requestCode == REQ_ARCHIVE) {
            archiveUri = uri;
            treeUri = null;
            extractedDir = null;
            plan = null;
            resetSel();
            try {
                cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignore) {
                // ignore
            }
            inputName = displayName(uri);
            refreshInputText();
            btnAnalyze.setText("分析包内容");
            Toast.makeText(this, "已选择压缩包，点「分析包内容」", Toast.LENGTH_SHORT).show();
        } else if (requestCode == REQ_OUT) {
            outputUri = uri;
            outputName = displayName(uri);
            try {
                cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignore) {
                // ignore
            }
            refreshOutputText();
        }
    }

    private String displayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null) return n;
                }
            }
        } catch (Exception ignore) {
            // ignore
        } finally {
            if (c != null) c.close();
        }
        return uri.getLastPathSegment();
    }

    private void refreshInputText() {
        if (tvInput == null) return;
        String kind;
        if (treeUri != null) {
            kind = "文件夹";
        } else if (archiveUri != null) {
            kind = "压缩包";
        } else {
            HistoryStore.Entry last = history == null ? null : history.latest();
            if (last != null && last.name != null && !last.name.isEmpty()) {
                String nm = last.name.length() > 22
                        ? last.name.substring(0, 21) + "…" : last.name;
                tvInput.setText("尚未选择线刷包\n上次解析过「" + nm + "」，到「历史」可以直接继续");
            } else {
                tvInput.setText("尚未选择线刷包");
            }
            return;
        }
        String name = inputName == null ? "" : inputName;
        tvInput.setText("已选" + kind + "\n" + name);
    }

    private void refreshOutputText() {
        if (tvOutput == null) return;
        if (outputUri == null) {
            tvOutput.setText("尚未选择保存位置（建议 /sdcard/Download）");
            return;
        }
        tvOutput.setText("保存为 " + (outputName != null ? outputName : outputUri.getLastPathSegment()));
    }

    private void setBusy(boolean b) {
        busy = b;
        if (btnDir != null) btnDir.setEnabled(!b);
        if (btnZip != null) btnZip.setEnabled(!b);
        if (btnOut != null) btnOut.setEnabled(!b);
        if (btnAnalyze != null) btnAnalyze.setEnabled(!b);
        if (btnConvert != null) btnConvert.setEnabled(!b);
        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void onProgress(int pct, String text) {
        if (text != null) {
            appendLog(text);
            // "转换中… 78%" 这类纯进度行不复述，大数字已经在显示百分比，
            // 这里保留"正在写入 super"这种有信息量的动作描述
            boolean pctOnly = text.startsWith("转换中")
                    || text.matches(".*\\s\\d+%$");
            if (!pctOnly) tvTaskText.setText(text);
        }
        if (pct >= 0) {
            // 有一确定进度后就不再退回“处理中”，否则日志一刷就把百分比顶掉
            lastPct = pct;
            bar.setIndeterminate(false);
            bar.setProgress(pct);
            tvPct.setText(pct + "%");
            if (plan != null && plan.includeCount() > 0) {
                statDone.setText(String.valueOf(Math.round(pct / 100f * plan.includeCount())));
            }
        } else if (lastPct < 0) {
            bar.setIndeterminate(true);
            tvPct.setText("处理中");
        }
    }

    private void appendLog(String line) {
        if (tvLog == null || line == null) return;
        if (!logs.isEmpty() && logs.get(logs.size() - 1).equals(line)) return;
        logs.add(line);
        while (logs.size() > 9) logs.remove(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < logs.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(logs.get(i));
        }
        tvLog.setText(sb.toString());
    }

    private void analyze() {
        if (treeUri == null && archiveUri == null) {
            Toast.makeText(this, "请先选择线刷包文件夹或压缩包", Toast.LENGTH_SHORT).show();
            return;
        }
        final Options opt = options();
        lastPct = -1;
        setBusy(true);
        logs.clear();
        showPage(PAGE_TASK, true);
        tvPct.setText("分析中");
        tvTaskText.setText("读取文件列表…");
        tvLog.setText("读取文件列表…");
        bar.setIndeterminate(true);
        statTotal.setText("0");
        statDone.setText("0");
        convertStart = System.currentTimeMillis();
        ticker.removeCallbacks(tick);
        ticker.post(tick);

        new Thread(new Runnable() {
            @Override
            public void run() {
                com.rom2card.core.InputSource src = null;
                boolean closeSrc = false;
                try {
                    if (archiveUri != null) {
                        File cached = extractedDir == null ? null : new File(extractedDir);
                        if (cached != null && cached.isDirectory()) {
                            src = new ArchiveExtractor.FileSource(cached);
                        } else {
                            // 直读 zip（不解压），失败再退回解压
                            ArchiveExtractor.ZipSource zs = null;
                            try {
                                zs = ArchiveExtractor.openZip(MainActivity.this, archiveUri);
                                zs.listFiles();
                            } catch (Throwable t) {
                                if (zs != null) zs.close();
                                zs = null;
                            }
                            if (zs != null) {
                                src = zs;
                                closeSrc = true;
                                uiProgress(-1, "已直接读取压缩包，正在分析…");
                            } else {
                                final long start = System.currentTimeMillis();
                                long size = -1;
                                try {
                                    size = getContentResolver()
                                            .openAssetFileDescriptor(archiveUri, "r").getLength();
                                } catch (Exception ignore) {
                                    // 未知大小
                                }
                                final long total = size;
                                uiProgress(-1, "正在解压压缩包…（大包需要几分钟）");
                                File dir = ArchiveExtractor.extract(MainActivity.this, archiveUri,
                                        inputName, new ArchiveExtractor.Progress() {
                                            long last = 0;

                                            @Override
                                            public void progress(long bytes, long sum, String current) {
                                                long now = System.currentTimeMillis();
                                                if (now - last > 400) {
                                                    last = now;
                                                    long all = sum > 0 ? sum : total;
                                                    String p = all > 0
                                                            ? (bytes * 100 / all) + "%（"
                                                            + fmtSize(bytes) + " / " + fmtSize(all) + "）"
                                                            : fmtSize(bytes);
                                                    uiProgress(-1, "解压中 " + p
                                                            + (current == null || current.isEmpty()
                                                            ? "" : " · " + current));
                                                }
                                            }
                                        });
                                extractedDir = dir.getAbsolutePath();
                                src = new ArchiveExtractor.FileSource(dir);
                            }
                        }
                    } else {
                        final TreeSource ts = new TreeSource(getContentResolver(), treeUri);
                        ts.scan();
                        uiProgress(-1, "目录读取完成，共 " + ts.size() + " 个文件");
                        src = ts;
                    }

                    final Planner.Plan p = Planner.analyze(src, opt,
                            new Planner.Step() {
                                @Override
                                public void step(String s) {
                                    uiProgress(-1, s);
                                }
                            });
                    if (closeSrc && src != null) {
                        try {
                            src.close();
                        } catch (Exception ignore) {
                            // ignore
                        }
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive()) return;
                            plan = p;
                            setBusy(false);
                            btnAnalyze.setText("生成卡刷包");
                            // 勾选状态跟着新结果走：之前选过的分区如果还在，继续选着
                            chosen.clear();
                            for (Planner.Item it : p.items) {
                                if (it.include) chosen.add(Planner.partBase(it.partition));
                            }
                            recordHistory();
                            bar.setIndeterminate(false);
                            bar.setImmediate(0);
                            tvPct.setText("已分析");
                            tvTaskText.setText(p.includeCount() + " 个分区将写入，预计输出 "
                                    + fmtSize(p.totalPaddedBytes()));
                            statTotal.setText(String.valueOf(p.includeCount()));
                            statDone.setText("0");
                            ticker.removeCallbacks(tick);
                            renderPartList();
                            updateConvertLabel();
                            showPage(PAGE_PARTS, true);
                            if (!p.criticalProblems.isEmpty()) {
                                StringBuilder sb = new StringBuilder();
                                for (String c : p.criticalProblems) sb.append("· ").append(c).append('\n');
                                Dialog d = GlassDialog.build(MainActivity.this,
                                        "包内容有问题", sb.toString().trim(),
                                        "知道了", null, null, null);
                                GlassDialog.showAnimated(d);
                            }
                        }
                    });
                } catch (final Throwable t) {
                    if (closeSrc && src != null) {
                        try {
                            src.close();
                        } catch (Exception ignore) {
                            // ignore
                        }
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive()) return;
                            setBusy(false);
                            bar.setIndeterminate(false);
                            ticker.removeCallbacks(tick);
                            tvPct.setText("分析失败");
                            tvTaskText.setText(String.valueOf(t.getMessage()));
                            showError("分析失败：\n" + t.getMessage());
                        }
                    });
                }
            }
        }, "rom2card-analyze").start();
    }

    private void uiProgress(final int pct, final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (alive()) onProgress(pct, text);
            }
        });
    }

    private void startConvert() {
        if (plan == null) {
            Toast.makeText(this, "请先点「分析包内容」", Toast.LENGTH_SHORT).show();
            return;
        }
        if (ensureOutput() == null) {
            Toast.makeText(this, "无法创建输出文件，请手动选择保存位置", Toast.LENGTH_SHORT).show();
            return;
        }
        if (plan.includeCount() == 0) {
            Toast.makeText(this, customSel ? "一个分区都没勾选" : "没有可写入的分区",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!plan.criticalProblems.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String c : plan.criticalProblems) sb.append("· ").append(c).append('\n');
            sb.append("\n这样的包刷进去系统不会更新，可能开不了机。确定要继续生成吗？");
            Dialog d = GlassDialog.build(this, "关键分区缺失", sb.toString().trim(),
                    "仍然继续", new Runnable() {
                        @Override
                        public void run() {
                            doStartConvert();
                        }
                    }, "取消", null);
            GlassDialog.showAnimated(d);
            return;
        }
        doStartConvert();
    }

    private void doStartConvert() {
        lastPct = -1;
        setBusy(true);
        logs.clear();
        showPage(PAGE_TASK, true);
        bar.setIndeterminate(true);
        tvPct.setText("0%");
        tvTaskText.setText("准备中…");
        tvLog.setText("准备中…");
        statTotal.setText(String.valueOf(plan == null ? 0 : plan.includeCount()));
        statDone.setText("0");
        convertStart = System.currentTimeMillis();
        ticker.removeCallbacks(tick);
        ticker.post(tick);

        Intent i = new Intent(this, ConvertService.class);
        if (archiveUri != null) {
            File cached = extractedDir == null ? null : new File(extractedDir);
            if (cached != null && cached.isDirectory()) {
                i.putExtra(ConvertService.EXTRA_KIND, "dir");
                i.putExtra(ConvertService.EXTRA_INPUT, extractedDir);
            } else {
                i.putExtra(ConvertService.EXTRA_KIND, "archive");
                i.putExtra(ConvertService.EXTRA_INPUT, archiveUri.toString());
            }
        } else if (treeUri != null) {
            i.putExtra(ConvertService.EXTRA_KIND, "tree");
            i.putExtra(ConvertService.EXTRA_INPUT, treeUri.toString());
        } else {
            setBusy(false);
            return;
        }
        i.putExtra(ConvertService.EXTRA_OUTPUT, outputUri.toString());
        i.putExtra(ConvertService.EXTRA_NAME, outputName);
        i.putExtra(ConvertService.EXTRA_WIPE, options().wipeData);
        i.putExtra(ConvertService.EXTRA_RECOVERY, options().includeRecovery);
        i.putExtra(ConvertService.EXTRA_VERIFY, options().verifyAfterFlash);
        i.putExtra(ConvertService.EXTRA_FASTBOOT, options().generateFastbootScript);
        i.putExtra(ConvertService.EXTRA_FIRMWARE, options().includeFirmware);
        if (customSel) {
            i.putExtra(ConvertService.EXTRA_SELECTION, chosen.toArray(new String[0]));
        }
        if (rootPatchSource != null) i.putExtra(ConvertService.EXTRA_ROOT_PATCH, rootPatchSource);
        // 带上当前分析结果：服务端就不用再扫一遍包（历史恢复的会话尤其明显）
        byte[] snap = PlanCodec.encode(plan);
        if (snap != null) i.putExtra(ConvertService.EXTRA_PLAN, snap);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(i);
        } else {
            startService(i);
        }
    }

    private void showResult(boolean ok, String message) {
        if (message == null || !alive()) return;
        ticker.removeCallbacks(tick);
        bar.setIndeterminate(false);
        if (ok) {
            bar.setProgress(100);
            tvPct.setText("完成");
            statDone.setText(String.valueOf(plan == null ? 0 : plan.includeCount()));
            // 生成成功后刷新历史里的勾选与时间，下次恢复就是这次的配置
            recordHistory();
        } else {
            tvPct.setText("失败");
        }
        tvTaskText.setText(ok ? "卡刷包已生成" : "转换失败");
        appendLog(message);
        showPage(PAGE_TASK, true);

        // 标题已经写了"卡刷包已生成"，正文里重复的那一行去掉
        String body = message;
        if (body.startsWith("卡刷包已生成")) {
            body = body.substring("卡刷包已生成".length()).trim();
        }
        // content:// 对用户没有意义，换成中文位置描述
        body = body.replaceAll("content://media/external/downloads/\\d+", "系统「下载」目录");
        body = body.replaceAll("content://com\\.android\\.providers\\.media\\.[^\\s]+", "系统「下载」目录");
        Dialog d = GlassDialog.build(this,
                !ok ? "转换失败"
                        : (message.startsWith("转换完成，但缺少") ? "转换完成，但缺少关键分区" : "卡刷包已生成"),
                body, "确定", null, "复制报告", new Runnable() {
                    @Override
                    public void run() {
                        copy(message);
                    }
                });
        GlassDialog.showAnimated(d);
    }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("rom2card", text));
            Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
        }
    }

    private void showError(String msg) {
        if (!alive()) return;
        Dialog d = GlassDialog.build(this, "出错了", msg, "知道了", null, null, null);
        GlassDialog.showAnimated(d);
    }

    /** 版本号从 Manifest 读，发版时只改一处，不会出现界面还写着旧版本的情况。 */
    private String appVersion() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return "ROM2CardFlash v" + v + " · 转换内核沿用 v1.6";
        } catch (Exception e) {
            return "ROM2CardFlash · 转换内核沿用 v1.6";
        }
    }

    private void showHelp() {
        StringBuilder sb = new StringBuilder();
        sb.append("1. 选择线刷包：优先选解压后的文件夹（含 flash_all.bat / images 目录）；")
                .append("也可以直接选 .tgz / .zip，会先解压到应用缓存。\n\n")
                .append("2. 选择输出位置：必须是内部存储（FAT32 的 SD 卡单文件上限 4GB），文件名以 .zip 结尾。\n\n")
                .append("3. 点「分析包内容」，确认分区清单和预计大小。\n\n")
                .append("· 分区页可以自己勾选：点某一行切换勾选，「仅引导」只换 boot / init_boot / "
                        + "vendor_boot / dtbo / vbmeta，「仅系统」只刷 super，「全部」连固件分区一起。"
                        + "刷写脚本会按勾选的数量和分区名重新生成，没勾的保持手机上现有的版本。\n\n")
                .append("4. 点「生成卡刷包」。镜像按 4KB 页对齐存放，刷机脚本直接按偏移写入分区，")
                .append("不依赖 Recovery 的 unzip。\n\n")
                .append("5. 把 zip 放到手机存储，重启到 TWRP / SkyHawk(SHRP)，安装 → 选该 zip → 滑动确认。\n\n")
                .append("6. zip 内 pc_fastboot/ 附带电脑端 flash_all.bat / .sh，")
                .append("解压后可在电脑用 fastboot 刷同一套镜像（不回锁 BL）。\n\n")
                .append("注意：\n")
                .append("· 默认不刷 recovery，避免覆盖 TWRP/SHRP。\n")
                .append("· 默认不清除 Data，适合保留数据升级。\n")
                .append("· 固件分区（bootloader/xbl/abl/modem 等）默认不刷。\n")
                .append("· 动态分区机型优先用带 super.img 的包。\n")
                .append("· 若 Recovery 开了 zip 签名验证，请先关闭。\n")
                .append("· 刷入报错时看 zip 同目录的 xxx.zip.rom2cf.log。\n")
                .append("· 不支持 payload.bin 格式。\n")
                .append("· 刷机有风险，先备份；本工具不承担变砖责任。");
        Dialog d = GlassDialog.build(this, "使用说明", sb.toString(), "知道了", null, null, null);
        GlassDialog.showAnimated(d);
    }
}
