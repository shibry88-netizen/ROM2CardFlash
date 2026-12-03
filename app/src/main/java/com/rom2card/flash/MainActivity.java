package com.rom2card.flash;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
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

import com.rom2card.core.HistoryStore;
import com.rom2card.core.Options;
import com.rom2card.core.PlanCodec;
import com.rom2card.core.Planner;
import com.rom2card.flash.ui.As;
import com.rom2card.flash.ui.AsButton;
import com.rom2card.flash.ui.AsCard;
import com.rom2card.flash.ui.AsCheck;
import com.rom2card.flash.ui.AsNavBar;
import com.rom2card.flash.ui.AsRing;
import com.rom2card.flash.ui.AsSegmented;
import com.rom2card.flash.ui.AsSheet;
import com.rom2card.flash.ui.AsStepDot;
import com.rom2card.flash.ui.AsSwitch;
import com.rom2card.flash.ui.AsTabBar;
import com.rom2card.flash.ui.AsToast;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 主界面：Apple 官网风格。
 *
 * <p>大标题 + 白卡 + 胶囊按钮 + 底部毛玻璃标签栏；页面用 10dp 上移淡入切换，
 * 滚动后大标题收进 36dp 的小标题条。转换链路、历史快照与 v3.2 完全一致，
 * 这里只负责把视图层换成新皮。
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

    private static final String[] PAGE_TITLES = {"刷写", "分区", "任务", "历史", "设置"};

    private static final String GITHUB_URL = "https://github.com/shibry88-netizen/ROM2CardFlash";

    /** 转换方向：线刷包 → 卡刷包（v3.x 原有功能）。 */
    private static final int DIR_CARD = 0;
    /** 转换方向：卡刷包 → 线刷包（v3.3 新增）。 */
    private static final int DIR_FASTBOOT = 1;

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
    /** 输出位置是不是用户自己选的；否则就是按包名自动建在「下载」里的。 */
    private boolean outputPicked;
    private long inputBytes = -1;
    private Planner.Plan plan;
    private String rootPatchSource;
    private int seenSeq = -1;
    private boolean busy;

    // 页面骨架
    private FrameLayout pageHost;
    private final View[] pages = new View[5];
    private final ScrollView[] pageScrolls = new ScrollView[5];
    private AsTabBar tabs;
    private AsNavBar nav;
    private int currentPage = PAGE_HOME;
    private int navHeight;
    private int tabHeight;

    // 首页
    private int direction = DIR_CARD;
    private AsSegmented dirSeg;
    private TextView ledeText;
    private TextView partsLede;
    private View pickerCard;
    private TextView pickerTitle;
    private TextView pickerSub;
    private AsCard packageCard;
    private TextView pkgKind;
    private TextView pkgState;
    private TextView pkgSize;
    private TextView pkgName;
    private TextView pkgPath;
    private TextView statParts;
    private TextView statOut;
    private TextView statScript;
    private AsSegmented scopeSeg;
    private TextView scopeHint;
    private AsButton btnAnalyze;
    private TextView homeFoot;

    // 分区页
    private TextView partsEyebrow;
    private AsSegmented filterSeg;
    private TextView selCountText;
    private TextView selBytesText;
    private TextView selectAllLink;
    private LinearLayout listLayout;
    private LinearLayout altLayout;
    private TextView altTitle;
    private TextView partsNote;
    private TextView partsFoot;
    private LinearLayout presetRow;
    private final TextView[] presetChips = new TextView[4];
    private AsButton btnConvert;
    private int filter;
    /** 勾选后重画列表时不要重新播入场动画，否则每点一下整页都在闪 */
    private boolean suppressAnim;
    /** 勾选的分区名（小写、无 _a/_b 后缀） */
    private final LinkedHashSet<String> chosen = new LinkedHashSet<>();
    /** 用户是否动过勾选；没动过就走默认规则 */
    private boolean customSel;
    /** 分析前先点的预设：-1 无、0 默认、1 仅引导、2 全部、3 仅系统 */
    private int pendingPreset = -1;

    // 任务页
    private AsRing ring;
    private TextView pctNum;
    private TextView pctUnit;
    private TextView ringLabel;
    private TextView taskTitle;
    private TextView taskSub;
    private TextView tvLog;
    private final AsStepDot[] stepDots = new AsStepDot[4];
    private final TextView[] stepVals = new TextView[4];
    private final TextView[] stepNameViews = new TextView[4];
    private AsButton taskPrimary;
    private AsButton taskSecondary;
    private final List<String> logs = new ArrayList<>();
    private long convertStart;
    private String lastResultMessage;
    /** 最近一次确定进度；-1 表示还没有拿到百分比 */
    private int lastPct = -1;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!busy) return;
            long sec = Math.max(0, (System.currentTimeMillis() - convertStart) / 1000);
            if (taskSub != null) {
                String head = plan == null ? "正在读取" : plan.includeCount() + " 个分区";
                taskSub.setText(head + " · 已用 " + fmtDur(sec));
            }
            ticker.postDelayed(this, 1000);
        }
    };

    // 设置页
    private AsSwitch swWipe;
    private AsSwitch swRecovery;
    private AsSwitch swVerify;
    private AsSwitch swFastboot;
    private AsSwitch swFirmware;
    private TextView cacheValue;
    private TextView outputValue;

    // 历史页
    private HistoryStore history;
    private File historyFile;
    private LinearLayout historyList;
    private TextView historyEyebrow;
    private TextView clearHistoryBtn;
    private View historyEmpty;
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
            inputBytes = savedInstanceState.getLong("inputBytes", -1);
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
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) return;
        setIntent(intent);
        // 正在打包时切包会把任务和界面对不上，等这一轮结束再说
        if (busy) {
            toast("正在打包，完成后再换包");
            return;
        }
        handleIntent(intent);
        refreshInputText();
        refreshOutputText();
        if (btnAnalyze != null) btnAnalyze.setText("分析包内容");
        setDirection(direction, false);
        showPage(PAGE_HOME, true);
        toast("已载入 " + (inputName == null ? "新包" : inputName));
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
    public void onBackPressed() {
        if (currentPage != PAGE_HOME) {
            showPage(PAGE_HOME, true);
            return;
        }
        super.onBackPressed();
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
        outState.putLong("inputBytes", inputBytes);
        outState.putInt("seenSeq", seenSeq);
    }

    private boolean alive() {
        if (isFinishing()) return false;
        return Build.VERSION.SDK_INT < 17 || !isDestroyed();
    }

    private int dp(int v) {
        return As.dp(this, v);
    }

    private static String fmtSize(long bytes) {
        if (bytes <= 0) return "—";
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1024L * 1024) return (bytes / 1048576) + " MB";
        return ((bytes + 1023) / 1024) + " KB";
    }

    private static String fmtDur(long sec) {
        if (sec < 60) return sec + " 秒";
        return (sec / 60) + " 分 " + (sec % 60) + " 秒";
    }

    private void toast(String s) {
        AsToast.show(this, s);
    }

    // ---------------------------------------------------------------- 窗口

    private void applyWindow() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(0x00000000);
        w.setNavigationBarColor(As.BG);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (Build.VERSION.SDK_INT >= 23) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
    }

    // ---------------------------------------------------------------- 骨架

    private void buildUi() {
        int status = As.statusBar(this);
        navHeight = status + dp(36);
        tabHeight = dp(56);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(As.BG);

        pageHost = new FrameLayout(this);
        root.addView(pageHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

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

        nav = new AsNavBar(this, status);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, navHeight);
        nlp.gravity = Gravity.TOP;
        root.addView(nav, nlp);

        String[] labels = {"首页", "分区", "任务", "历史", "设置"};
        int[] icons = {R.drawable.as_import, R.drawable.as_parts,
                R.drawable.as_task, R.drawable.as_history, R.drawable.as_gear};
        tabs = new AsTabBar(this, labels, icons);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, tabHeight);
        tlp.gravity = Gravity.BOTTOM;
        root.addView(tabs, tlp);
        tabs.setOnTab(new AsTabBar.OnTab() {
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
        sv.setFillViewport(true);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setPadding(dp(20), navHeight + dp(8), dp(20), tabHeight + dp(28));
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int sx, int sy, int ox, int oy) {
                if (v == pages[currentPage] && nav != null) {
                    nav.setFade(As.clamp((sy - dp(2)) / (float) dp(34), 0f, 1f));
                }
            }
        });
        return sv;
    }

    private LinearLayout column(ScrollView sv) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);
        return col;
    }

    private void showPage(int idx, boolean animate) {
        if (idx == currentPage && pages[idx].getVisibility() == View.VISIBLE) return;
        if (idx == PAGE_HISTORY) renderHistory();   // 每次进来重新探测源是否还在
        View in = pages[idx];
        View out = pages[currentPage];
        currentPage = idx;
        if (tabs != null && tabs.selected() != idx) tabs.setSelected(idx, animate);

        if (nav != null) {
            nav.setTitle(PAGE_TITLES[idx]);
            ScrollView sv = pageScrolls[idx];
            int y = sv == null ? 0 : sv.getScrollY();
            nav.setFade(As.clamp((y - dp(2)) / (float) dp(34), 0f, 1f));
        }

        if (!animate || !com.rom2card.flash.ui.Ui.animationsEnabled(this)) {
            out.setVisibility(View.GONE);
            out.setAlpha(1f);
            out.setTranslationY(0f);
            out.setScaleX(1f);
            out.setScaleY(1f);
            in.setVisibility(View.VISIBLE);
            in.setAlpha(1f);
            in.setTranslationY(0f);
            in.setScaleX(1f);
            in.setScaleY(1f);
            return;
        }

        // 官网原型：旧页淡出，新页从下方 10dp 处浮起
        in.animate().cancel();
        out.animate().cancel();
        in.setVisibility(View.VISIBLE);
        in.setAlpha(0f);
        in.setTranslationY(dp(10));
        in.setScaleX(0.994f);
        in.setScaleY(0.994f);
        in.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(340).setInterpolator(As.EASE).start();

        out.animate().alpha(0f).setDuration(170).setInterpolator(As.EASE)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        out.setVisibility(View.GONE);
                        out.setAlpha(1f);
                    }
                }).start();
    }

    // ---------------------------------------------------------------- 排版零件

    private LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        if (top != 0) p.topMargin = dp(top);
        return p;
    }

    private LinearLayout.LayoutParams lpH(int w, int h, int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        if (left != 0) p.leftMargin = dp(left);
        return p;
    }

    private TextView eyebrow(LinearLayout col, String text, int dotColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 0, 0, dp(9));

        FrameLayout wrap = new FrameLayout(this);
        if (dotColor != 0) {
            View halo = new View(this);
            halo.setBackground(dotOval(0x2434C759));
            FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(dp(12), dp(12));
            hlp.gravity = Gravity.CENTER;
            wrap.addView(halo, hlp);

            View dot = new View(this);
            dot.setBackground(dotOval(dotColor));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(6), dp(6));
            dlp.gravity = Gravity.CENTER;
            wrap.addView(dot, dlp);
        } else {
            View dot = new View(this);
            dot.setBackground(dotOval(0xFFC7C7CC));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(6), dp(6));
            dlp.gravity = Gravity.CENTER;
            wrap.addView(dot, dlp);
        }
        row.addView(wrap, lpH(dp(13), dp(12), 0));

        TextView tv = As.text(this, text, 12.5f, As.INK3, true);
        tv.setLetterSpacing(0.005f);
        tv.setPadding(dp(1), 0, 0, 0);
        row.addView(tv);
        col.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    private GradientDrawable dotOval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private TextView titleText(LinearLayout col, String text) {
        TextView t = As.text(this, text, 34f, As.INK, true);
        t.setLetterSpacing(-0.03f);
        t.setLineSpacing(0, 1.06f);
        col.addView(t);
        return t;
    }

    private TextView lede(LinearLayout col, String text) {
        TextView t = As.text(this, text, 14.5f, As.INK2, false);
        t.setLineSpacing(dp(4), 1f);
        t.setPadding(0, dp(8), 0, 0);
        col.addView(t);
        return t;
    }

    private void sectionLabel(LinearLayout col, String text) {
        TextView t = As.text(this, text, 13f, As.INK3, true);
        t.setLetterSpacing(0.005f);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(4);
        p.topMargin = dp(28);
        p.bottomMargin = dp(9);
        col.addView(t, p);
    }

    private View hline(int leftInset) {
        View v = new View(this);
        v.setBackgroundColor(0x12000000);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, As.dp(this, 0.5f)));
        p.leftMargin = dp(leftInset);
        v.setLayoutParams(p);
        return v;
    }

    private TextView tag(String text, boolean warn) {
        TextView t = As.text(this, text, 10f, warn ? 0xFFA86400 : As.INK2, true);
        t.setPadding(dp(6), dp(2), dp(6), dp(2));
        t.setBackground(As.fill(this, warn ? 0x24FF9F0A : 0xFFF2F2F4, 5));
        t.setLetterSpacing(0.01f);
        return t;
    }

    private void setPill(TextView v, String text, int bg, int fg) {
        v.setText(text);
        v.setTextColor(fg);
        v.setBackground(As.fill(this, bg, 7));
    }

    // ---------------------------------------------------------------- 首页

    private View buildHome() {
        ScrollView sv = page();
        pageScrolls[PAGE_HOME] = sv;
        LinearLayout col = column(sv);

        String model = Build.MODEL == null ? "" : Build.MODEL.toUpperCase(Locale.ROOT);
        if (model.length() > 18) model = "本机";
        eyebrow(col, (model.isEmpty() ? "本机" : model) + " · 全离线转换", As.GREEN);
        titleText(col, "刷写");
        ledeText = lede(col, "线刷包 → TWRP / SHRP 卡刷包，全程在手机上完成。");

        // ② 方向：默认线刷转卡刷，切到卡刷转线刷后全界面文案跟着变
        dirSeg = new AsSegmented(this, new String[]{"线刷 → 卡刷", "卡刷 → 线刷"});
        dirSeg.setIndex(0, false);
        dirSeg.setOnSeg(new AsSegmented.OnSeg() {
            @Override
            public void onSeg(int index) {
                setDirection(index == 1 ? DIR_FASTBOOT : DIR_CARD, true);
            }
        });
        col.addView(dirSeg, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(34), 20));

        // ① 选包：整块可点，弹出 iOS 风格的选择表
        pickerCard = new AsCard(this);
        ((AsCard) pickerCard).padding(18, 18, 18, 18);
        ((LinearLayout) pickerCard).setOrientation(LinearLayout.HORIZONTAL);
        ((LinearLayout) pickerCard).setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconBox = new FrameLayout(this);
        iconBox.setBackground(As.vertical(this, 0xFFEAF4FF, 0xFFDFEEFF, 14));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(As.icon(this, R.drawable.as_import, As.BLUE));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(23), dp(23));
        ilp.gravity = Gravity.CENTER;
        iconBox.addView(icon, ilp);
        ((LinearLayout) pickerCard).addView(iconBox, lpH(dp(46), dp(46), 0));

        LinearLayout pickText = new LinearLayout(this);
        pickText.setOrientation(LinearLayout.VERTICAL);
        pickerTitle = As.text(this, "选择线刷包", 16f, As.INK, true);
        pickerTitle.setSingleLine(true);
        pickerTitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        pickerSub = As.text(this, "压缩包，或包含 images 的文件夹", 13f, As.INK2, false);
        pickerSub.setPadding(0, dp(3), 0, 0);
        pickerSub.setSingleLine(true);
        pickerSub.setEllipsize(TextUtils.TruncateAt.END);
        pickText.addView(pickerTitle);
        pickText.addView(pickerSub);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ptlp.leftMargin = dp(14);
        ((LinearLayout) pickerCard).addView(pickText, ptlp);

        ImageView chev = new ImageView(this);
        chev.setImageDrawable(As.icon(this, R.drawable.as_chevron, As.CHEVRON));
        ((LinearLayout) pickerCard).addView(chev, lpH(dp(18), dp(18), 8));

        pickerCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy) return;
                showPickSheet();
            }
        });
        As.press(pickerCard);
        col.addView(pickerCard, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 26));

        // ② 当前包信息
        packageCard = new AsCard(this);
        packageCard.padding(18, 18, 18, 4);
        packageCard.setVisibility(View.GONE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        pkgKind = As.pill(this, "压缩包", As.BLUE_SOFT, 0xFF0064C8);
        pkgState = As.pill(this, "待分析", 0xFFF0F0F2, As.INK2);
        head.addView(pkgKind);
        head.addView(pkgState, lpH(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        View headSpace = new View(this);
        head.addView(headSpace, new LinearLayout.LayoutParams(0, 1, 1f));
        pkgSize = As.text(this, "", 12.5f, As.INK3, false);
        head.addView(pkgSize);
        packageCard.addView(head);

        pkgName = As.text(this, "", 19f, As.INK, true);
        pkgName.setLetterSpacing(-0.015f);
        pkgName.setMaxLines(2);
        pkgName.setEllipsize(TextUtils.TruncateAt.END);
        pkgName.setLineSpacing(dp(3), 1f);
        pkgName.setPadding(0, dp(11), 0, 0);
        packageCard.addView(pkgName);

        pkgPath = As.text(this, "", 12.5f, As.INK3, false);
        pkgPath.setTypeface(As.mono(this));
        pkgPath.setSingleLine(true);
        pkgPath.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        pkgPath.setPadding(0, dp(5), 0, 0);
        packageCard.addView(pkgPath);

        View split = new View(this);
        split.setBackgroundColor(0x12000000);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, As.dp(this, 0.5f)));
        slp.topMargin = dp(16);
        packageCard.addView(split, slp);

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        stats.setPadding(0, dp(12), 0, dp(14));
        statParts = pkgStat(stats, "分区");
        stats.addView(vline());
        statOut = pkgStat(stats, "输出");
        stats.addView(vline());
        statScript = pkgStat(stats, "脚本");
        packageCard.addView(stats);
        col.addView(packageCard, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 14));

        // ③ 刷写范围（分析前先记住，分析完自动应用）
        scopeSeg = new AsSegmented(this, new String[]{"默认", "仅引导", "全部"});
        scopeSeg.setIndex(0, false);
        scopeSeg.setOnSeg(new AsSegmented.OnSeg() {
            @Override
            public void onSeg(int index) {
                onScope(index);
            }
        });
        col.addView(scopeSeg, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(34), 24));

        scopeHint = As.text(this, "", 12f, As.INK3, false);
        scopeHint.setLineSpacing(dp(4), 1f);
        scopeHint.setPadding(dp(5), dp(10), dp(5), 0);
        col.addView(scopeHint);
        updateScopeHint();

        btnAnalyze = new AsButton(this, "分析包内容", AsButton.PRIMARY);
        col.addView(btnAnalyze, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 22));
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

        homeFoot = As.text(this, footText(), 12.5f, As.INK3, false);
        homeFoot.setGravity(Gravity.CENTER);
        homeFoot.setLineSpacing(dp(3), 1f);
        homeFoot.setPadding(0, dp(14), 0, 0);
        col.addView(homeFoot);

        return sv;
    }

    // ---------------------------------------------------------------- 方向

    private String srcName() {
        return direction == DIR_FASTBOOT ? "卡刷包" : "线刷包";
    }

    private String footText() {
        return direction == DIR_FASTBOOT
                ? "images/ + flash_all 脚本 · 不回锁 BL · 固件照常写入"
                : "不写入 Recovery · 不自动重启 · 包内固件默认跳过";
    }

    /**
     * 切换转换方向。
     *
     * <p>方向变了，当前选中的包就不再适用（线刷包没法再转一次线刷），
     * 所以手动切换时直接把会话清空，省得用户拿着旧分析结果点了生成才发现不对。
     */
    private void setDirection(int dir, boolean byUser) {
        if (dir != DIR_CARD && dir != DIR_FASTBOOT) dir = DIR_CARD;
        boolean changed = dir != direction;
        direction = dir;
        if (dirSeg != null && dirSeg.index() != dir) dirSeg.setIndex(dir, false);
        if (changed && byUser && (treeUri != null || archiveUri != null)) {
            treeUri = null;
            archiveUri = null;
            extractedDir = null;
            inputName = null;
            plan = null;
            inputBytes = -1;
            rootPatchSource = null;
            resetAutoOutput();
            resetSel();
            if (btnAnalyze != null) btnAnalyze.setText("分析包内容");
            toast("已切换为" + (dir == DIR_FASTBOOT ? "卡刷 → 线刷" : "线刷 → 卡刷")
                    + "，请重新选包");
        }
        applyDirectionText();
    }

    private void applyDirectionText() {
        if (ledeText != null) {
            ledeText.setText(direction == DIR_FASTBOOT
                    ? "卡刷包 → 电脑 fastboot 线刷包，手机上直接重打包。"
                    : "线刷包 → TWRP / SHRP 卡刷包，全程在手机上完成。");
        }
        if (pickerTitle != null) {
            boolean has = treeUri != null || archiveUri != null;
            pickerTitle.setText(has
                    ? (TextUtils.isEmpty(inputName) ? "已选择" + srcName() : inputName)
                    : "选择" + srcName());
            pickerSub.setText(has ? "点按更换" + srcName()
                    : (direction == DIR_FASTBOOT
                    ? "recovery 卡刷包 zip，或解压后的文件夹"
                    : "压缩包，或包含 images 的文件夹"));
        }
        if (homeFoot != null && plan == null) homeFoot.setText(footText());
        if (partsLede != null) {
            partsLede.setText(direction == DIR_FASTBOOT
                    ? "勾选要写进线刷包的镜像，没勾的不会出现在 images/ 里。"
                    : "勾选要写进卡刷包的镜像，没勾的保持手机上现有版本。");
        }
        refreshStepNames();
        if (taskTitle != null && !busy && plan == null) {
            taskTitle.setText(direction == DIR_FASTBOOT
                    ? "选择卡刷包 → 分析 → 生成线刷包" : "选择线刷包 → 分析 → 生成卡刷包");
        }
        updateScopeHint();
        updateConvertLabel();
    }

    private TextView pkgStat(LinearLayout parent, String label) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        TextView l = As.text(this, label, 11.5f, As.INK3, false);
        TextView v = As.text(this, "—", 16.5f, As.INK, true);
        v.setLetterSpacing(-0.02f);
        v.setPadding(0, dp(3), 0, 0);
        cell.addView(l);
        cell.addView(v);
        parent.addView(cell, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return v;
    }

    private View vline() {
        View v = new View(this);
        v.setBackgroundColor(0x1F000000);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                Math.max(1, As.dp(this, 0.5f)), dp(26));
        p.leftMargin = dp(14);
        p.rightMargin = dp(14);
        p.topMargin = dp(2);
        v.setLayoutParams(p);
        return v;
    }

    private void showPickSheet() {
        AsSheet.sheet(this, "选择" + srcName() + "来源",
                new String[]{direction == DIR_FASTBOOT
                        ? "选择卡刷包 zip" : "选择压缩包（.zip / .tgz）",
                        direction == DIR_FASTBOOT
                                ? "选择文件夹（解压后的卡刷包）" : "选择文件夹（images 的上一级）"},
                new AsSheet.Run[]{
                        new AsSheet.Run() {
                            @Override
                            public void run() {
                                pickArchive();
                            }
                        },
                        new AsSheet.Run() {
                            @Override
                            public void run() {
                                pickTree();
                            }
                        }
                }, null);
    }

    private void updateScopeHint() {
        if (scopeHint == null) return;
        int mode;
        if (plan == null) {
            mode = pendingPreset == 1 ? 1 : (pendingPreset == 2 ? 2 : 0);
        } else if (scopeSeg != null && scopeSeg.index() >= 0) {
            mode = scopeSeg.index();
        } else if (customSel) {
            scopeHint.setText("已自定义勾选：" + plan.includeCount()
                    + " 个分区将写入，点分区页的「默认」可恢复。");
            return;
        } else {
            mode = 0;
        }
        String s;
        if (mode == 1) {
            s = "只换 boot / init_boot / vendor_boot / dtbo / vbmeta，适合修快充、相机、指纹。";
        } else if (mode == 2) {
            s = direction == DIR_FASTBOOT
                    ? "全部写入，包含固件；线刷刷固件是常规操作，但刷错 bootloader 仍会变砖。"
                    : "连固件分区一起写，风险最高；刷错 bootloader 会变砖。";
        } else {
            s = direction == DIR_FASTBOOT
                    ? "系统 + 引导链 + 固件，跳过 recovery；完整的线刷包用这个。"
                    : "系统 + 引导链，跳过固件与 recovery；保留数据升级用这个。";
        }
        if (plan == null && pendingPreset > 0) s = s + "（分析后生效）";
        scopeHint.setText(s);
    }

    private void onScope(int index) {
        if (index == 0) {
            pendingPreset = plan == null ? 0 : -1;
            customSel = false;
            chosen.clear();
            if (plan != null) {
                applySelection();
            } else {
                syncScopeSeg(true);
                syncPresetChips();
                updateScopeHint();
                toast("将按默认规则生成：系统 + 引导链");
            }
        } else if (index == 1) {
            if (plan == null) {
                pendingPreset = 1;
                syncScopeSeg(true);
                syncPresetChips();
                updateScopeHint();
                toast("分析后只写引导链");
            } else {
                pickOnly(BOOT_PART_LIST);
            }
        } else {
            confirmSelectAll();
        }
    }

    // ---------------------------------------------------------------- 分区页

    private View buildParts() {
        ScrollView sv = page();
        pageScrolls[PAGE_PARTS] = sv;
        LinearLayout col = column(sv);

        partsEyebrow = eyebrow(col, "尚未分析", 0);
        titleText(col, "分区");
        partsLede = lede(col, direction == DIR_FASTBOOT
                ? "勾选要写进线刷包的镜像，没勾的不会出现在 images/ 里。"
                : "勾选要写进卡刷包的镜像，没勾的保持手机上现有版本。");

        filterSeg = new AsSegmented(this, new String[]{"全部", "引导", "系统", "固件"});
        filterSeg.setIndex(0, false);
        filterSeg.setOnSeg(new AsSegmented.OnSeg() {
            @Override
            public void onSeg(int index) {
                filterSeg.setIndex(index, true);
                filter = index;
                renderPartList();
            }
        });
        col.addView(filterSeg, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(34), 20));

        // 汇总条：数字先说话
        AsCard summary = new AsCard(this);
        summary.padding(16, 13, 16, 13);
        LinearLayout srow = new LinearLayout(this);
        srow.setOrientation(LinearLayout.HORIZONTAL);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        selCountText = As.text(this, "0", 26f, As.INK, true);
        selCountText.setLetterSpacing(-0.04f);
        srow.addView(selCountText);
        TextView unit = As.text(this, "个写入", 13f, As.INK3, false);
        srow.addView(unit, lpH(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 6));

        View div = new View(this);
        div.setBackgroundColor(0x1F000000);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                Math.max(1, As.dp(this, 0.5f)), dp(24));
        dlp.leftMargin = dp(12);
        dlp.rightMargin = dp(12);
        srow.addView(div, dlp);

        selBytesText = As.text(this, "0 MB", 13f, As.INK2, false);
        srow.addView(selBytesText);

        View space = new View(this);
        srow.addView(space, new LinearLayout.LayoutParams(0, 1, 1f));

        selectAllLink = As.text(this, "全选", 13.5f, As.BLUE, true);
        selectAllLink.setPadding(dp(8), dp(6), dp(2), dp(6));
        selectAllLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmSelectAll();
            }
        });
        As.press(selectAllLink, 0.94f);
        srow.addView(selectAllLink);
        summary.addView(srow);
        col.addView(summary, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        // 快捷预设：默认 / 仅引导 / 仅系统 / 全部
        presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] presets = {"默认", "仅引导", "仅系统", "全部"};
        for (int i = 0; i < presets.length; i++) {
            final int at = i;
            TextView chip = As.text(this, presets[i], 12f, As.INK2, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(11), dp(7), dp(11), dp(7));
            chip.setClickable(true);
            As.press(chip, 0.94f);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onPreset(at);
                }
            });
            presetChips[i] = chip;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) p.leftMargin = dp(6);
            presetRow.addView(chip, p);
        }
        col.addView(presetRow, lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 10));

        listLayout = new LinearLayout(this);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        col.addView(listLayout, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        altTitle = As.text(this, "Root 修补镜像（可选）", 13f, As.INK3, true);
        altTitle.setPadding(dp(4), dp(24), 0, dp(8));
        altTitle.setVisibility(View.GONE);
        col.addView(altTitle);

        altLayout = new LinearLayout(this);
        altLayout.setOrientation(LinearLayout.VERTICAL);
        col.addView(altLayout, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        partsNote = As.text(this, "", 11.5f, As.INK3, false);
        partsNote.setLineSpacing(dp(4), 1f);
        partsNote.setPadding(dp(4), dp(10), dp(4), 0);
        col.addView(partsNote);

        btnConvert = new AsButton(this, "生成卡刷包", AsButton.PRIMARY);
        updateConvertLabel();
        col.addView(btnConvert, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 18));
        btnConvert.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startConvert();
            }
        });

        partsFoot = As.text(this, "", 12.5f, As.INK3, false);
        partsFoot.setGravity(Gravity.CENTER);
        partsFoot.setPadding(0, dp(14), 0, 0);
        col.addView(partsFoot);

        renderPartList();
        return sv;
    }

    private void onPreset(int at) {
        if (plan == null) {
            if (at == 0) {
                pendingPreset = 0;
                customSel = false;
                chosen.clear();
                toast("将按默认规则生成");
            } else if (at == 1) {
                pendingPreset = 1;
                toast("分析后只写引导链");
            } else if (at == 2) {
                pendingPreset = 3;
                toast("分析后只写系统分区");
            } else {
                confirmSelectAll();
                return;
            }
            syncPresetChips();
            syncScopeSeg(true);
            updateScopeHint();
            return;
        }
        if (at == 0) {
            customSel = false;
            chosen.clear();
            applySelection();
        } else if (at == 1) {
            pickOnly(BOOT_PART_LIST);
        } else if (at == 2) {
            pickOnly(SYSTEM_PART_LIST);
        } else {
            confirmSelectAll();
        }
    }

    private String groupOf(Planner.Item it) {
        if (it == null) return "fw";
        if (it.alternative) return "alt";
        String bp = Planner.partBase(it.partition);
        for (String s : BOOT_PART_LIST) if (s.equals(bp)) return "boot";
        for (String s : SYSTEM_PART_LIST) if (s.equals(bp)) return "sys";
        return "fw";
    }

    private boolean matchesFilter(Planner.Item it) {
        if (filter == 0) return true;
        String g = groupOf(it);
        if (filter == 1) return "boot".equals(g);
        if (filter == 2) return "sys".equals(g);
        return "fw".equals(g);
    }

    private int partitionCount() {
        if (plan == null) return 0;
        int n = 0;
        for (Planner.Item it : plan.items) if (!it.alternative) n++;
        return n;
    }

    private String scriptShort(Planner.Plan p) {
        if (p == null) return "—";
        if (p.recoveryScriptPath != null) return "updater";   // 卡刷包的 Edify 脚本，全名太长会把三列撑开
        if (p.scriptPath != null) {
            int slash = p.scriptPath.lastIndexOf('/');
            String name = slash >= 0 ? p.scriptPath.substring(slash + 1) : p.scriptPath;
            int dot = name.lastIndexOf('.');
            return dot > 0 ? name.substring(0, dot) : name;
        }
        return p.guessedFromNames ? "按文件名" : "—";
    }

    private void renderPartList() {
        if (listLayout == null) return;
        listLayout.removeAllViews();
        altLayout.removeAllViews();

        if (plan == null) {
            partsEyebrow.setText("尚未分析");
            selCountText.setText("0");
            selBytesText.setText("0 MB");
            btnConvert.setEnabled(false);
            partsNote.setText("");
            partsFoot.setText("先在首页选好" + srcName() + "并分析");
            altTitle.setVisibility(View.GONE);

            AsCard empty = new AsCard(this);
            empty.padding(16, 26, 16, 26);
            TextView a = As.text(this, "还没有分区清单", 15f, As.INK, true);
            a.setGravity(Gravity.CENTER);
            TextView b = As.text(this, "回到首页选择" + srcName() + "，点「分析包内容」。",
                    12.5f, As.INK2, false);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, dp(8), 0, 0);
            empty.addView(a);
            empty.addView(b);
            listLayout.addView(empty);
            syncPresetChips();
            syncScopeSeg(false);
            updateScopeHint();
            updateConvertLabel();
            return;
        }

        int total = partitionCount();
        partsEyebrow.setText("已分析 · " + total + " 个分区");
        selCountText.setText(String.valueOf(plan.includeCount()));
        selBytesText.setText(fmtSize(plan.totalPaddedBytes()));
        btnConvert.setEnabled(!busy && plan.includeCount() > 0);

        boolean hasAlt = false;
        for (Planner.Item it : plan.items) if (it.alternative) hasAlt = true;
        altTitle.setVisibility(hasAlt ? View.VISIBLE : View.GONE);

        List<Planner.Item> items = new ArrayList<>();
        for (Planner.Item it : plan.items) {
            if (it.alternative) continue;
            if (!matchesFilter(it)) continue;
            items.add(it);
        }

        AsCard card = new AsCard(this);
        card.setClipToOutline(true);
        listLayout.addView(card);

        int shown = 0;
        for (final Planner.Item it : items) {
            View row = partRow(it);
            if (shown > 0) {
                View line = new View(this);
                line.setBackgroundColor(0x12000000);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, As.dp(this, 0.5f)));
                llp.leftMargin = dp(44);
                card.addView(line, llp);
            }
            card.addView(row);
            if (shown < 12 && com.rom2card.flash.ui.Ui.animationsEnabled(this) && !suppressAnim) {
                row.setAlpha(0f);
                row.setTranslationY(dp(8));
                row.animate().alpha(1f).translationY(0f)
                        .setStartDelay(Math.min(240, shown * 20))
                        .setDuration(300).setInterpolator(As.EASE).start();
            }
            shown++;
        }

        if (shown == 0) {
            // 整个包一个分区都没解析出来时，把原因直接写在列表里：
            // "没有可显示的分区"这种话对文件型卡刷包 / payload 包毫无帮助
            String msg;
            if (plan.items.isEmpty() && !plan.warnings.isEmpty()) {
                msg = plan.warnings.get(0);
            } else {
                msg = filter == 1 ? "这个包里没有引导分区"
                        : filter == 2 ? "这个包里没有系统分区"
                        : filter == 3 ? "这个包里没有固件分区" : "没有可显示的分区";
            }
            TextView empty = As.text(this, msg, 13f, As.INK3, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(4), 1f);
            empty.setPadding(dp(16), dp(30), dp(16), dp(30));
            card.addView(empty);
        } else {
            View line = new View(this);
            line.setBackgroundColor(0x12000000);
            card.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, As.dp(this, 0.5f))));
            TextView foot = As.text(this, direction == DIR_FASTBOOT
                            ? "线刷固件是常规操作，固件分区默认一起写入；xbl / abl 刷错仍会变砖。"
                            : "固件分区刷错会变砖，且卡刷写固件风险高于 fastboot，仅在明确需要时勾选。",
                    11.5f, As.INK3, false);
            foot.setLineSpacing(dp(3), 1f);
            foot.setPadding(dp(16), dp(12), dp(16), dp(12));
            card.addView(foot);
        }

        buildAlternatives();
        updateSelInfo();
        updateConvertLabel();
        updatePartsFoot();
    }

    private View partRow(final Planner.Item it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(58));
        row.setPadding(dp(16), dp(9), dp(16), dp(9));

        boolean can = selectable(it);
        AsCheck check = new AsCheck(this);
        check.setChecked(it.include);
        if (!can) check.setAlpha(0.35f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(23), dp(23));
        clp.rightMargin = dp(13);
        row.addView(check, clp);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);

        String nameText = it.partition == null || it.partition.isEmpty() ? "?" : it.partition;
        TextView name = As.text(this, nameText, 14f, it.include ? As.INK : As.INK2, false);
        name.setTypeface(As.mono(this));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        line1.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String g = groupOf(it);
        if (it.blocked) {
            line1.addView(tag("不可用", true));
        } else if (it.unparsed) {
            line1.addView(tag("未识别", true));
        } else if ("sys".equals(g)) {
            line1.addView(tag("系统", false));
        } else if ("fw".equals(g)) {
            line1.addView(tag("固件", true));
        }
        main.addView(line1);

        String subText;
        if (!it.include && !TextUtils.isEmpty(it.reason)) {
            subText = it.reason;
        } else if (!TextUtils.isEmpty(it.note)) {
            subText = it.note;
        } else {
            subText = it.srcPath == null ? "（镜像缺失）" : it.srcPath;
        }
        TextView sub = As.text(this, subText, 11.5f, As.INK3, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        sub.setPadding(0, dp(2), 0, 0);
        main.addView(sub);

        row.addView(main, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView size = As.text(this, fmtSize(Math.max(it.rawSize, it.srcSize)),
                12.5f, As.INK3, false);
        row.addView(size, lpH(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 10));

        if (can) {
            row.setClickable(true);
            As.press(row, 0.995f);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (busy) return;
                    togglePart(it);
                }
            });
        }
        return row;
    }

    private void buildAlternatives() {
        if (plan == null) return;
        final List<Planner.Item> alts = plan.alternatives();
        if (alts.isEmpty()) return;

        AsCard card = new AsCard(this);
        altLayout.addView(card);

        addAltRow(card, null, "不使用（刷包内原版）", "");
        for (Planner.Item it : alts) {
            if (it.altTarget.isEmpty()) continue;
            addAltRow(card, it, it.altLabel + " → " + it.altTarget,
                    String.format(Locale.ROOT, "%.1f MB", it.paddedSize() / 1048576.0));
        }
    }

    private void addAltRow(AsCard parent, final Planner.Item item, String label, String meta) {
        final String src = item == null ? null : item.srcPath;
        boolean on = src == null ? rootPatchSource == null : src.equals(rootPatchSource);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setClickable(true);

        AsCheck radio = new AsCheck(this);
        radio.setRadio(true);
        radio.setChecked(on);
        row.addView(radio, new LinearLayout.LayoutParams(dp(23), dp(23)));

        TextView tv = As.text(this, label, 13.5f, As.INK, false);
        tv.setPadding(dp(12), 0, 0, 0);
        row.addView(tv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(meta)) {
            TextView m = As.text(this, meta, 11.5f, As.INK3, false);
            row.addView(m);
        }
        parent.addView(row);
        As.press(row, 0.995f);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy) return;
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

    // ---------------------------------------------------------------- 选择逻辑

    private boolean selectable(Planner.Item it) {
        return it != null && !it.alternative && !it.unparsed && !it.blocked
                && it.srcPath != null && it.srcSize > 0;
    }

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

    private boolean applyPreset(String[] names) {
        if (plan == null) return false;
        Set<String> want = new LinkedHashSet<>(java.util.Arrays.asList(names));
        chosen.clear();
        for (Planner.Item it : plan.items) {
            if (!selectable(it)) continue;
            String bp = Planner.partBase(it.partition);
            if (want.contains(bp)) chosen.add(bp);
        }
        if (chosen.isEmpty()) return false;
        customSel = true;
        applySelection();
        return true;
    }

    private void pickOnly(String[] names) {
        if (plan == null) {
            toast("请先点「分析包内容」");
            return;
        }
        if (!applyPreset(names)) toast("这个包里没有对应的分区");
    }

    private void selectAllNow() {
        if (plan == null) return;
        chosen.clear();
        for (Planner.Item it : plan.items) {
            if (selectable(it)) chosen.add(Planner.partBase(it.partition));
        }
        customSel = true;
        applySelection();
    }

    private void confirmSelectAll() {
        String msg = direction == DIR_FASTBOOT
                ? "全选会把包里所有分区（含固件）写进线刷包。\n\n"
                + "线刷刷固件是常规操作，但 xbl / abl 刷错仍会变砖；"
                + "刷前请确认包与机型严格匹配。"
                : "全选会把固件分区（xbl / abl / modem / tz 等）一起写进卡刷包。\n\n"
                + "卡刷写 bootloader 中途断电会直接变砖，只有明确需要时才这么做；"
                + "只想修快充、换内核，用「仅引导」就够。";
        Dialog d = AsSheet.sheet(this, msg, new String[]{"仍然全选"},
                new AsSheet.Run[]{
                        new AsSheet.Run() {
                            @Override
                            public void run() {
                                if (plan == null) {
                                    pendingPreset = 2;
                                    syncPresetChips();
                                    syncScopeSeg(true);
                                    updateScopeHint();
                                    toast("分析后全选");
                                } else {
                                    selectAllNow();
                                }
                            }
                        }
                }, new boolean[]{true});
        d.setCanceledOnTouchOutside(true);
    }

    private void applySelection() {
        if (plan == null) return;
        Planner.replan(plan, options());
        suppressAnim = true;
        renderPartList();
        suppressAnim = false;
        updateConvertLabel();
        updateTaskSummary();
    }

    private void updateSelInfo() {
        if (plan == null) {
            syncPresetChips();
            syncScopeSeg(false);
            updateScopeHint();
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (customSel) {
            if (!TextUtils.isEmpty(plan.customNote)) {
                sb.append(plan.customNote);
            } else {
                sb.append("将写入 ").append(plan.includeCount()).append(" 个分区");
            }
        } else {
            sb.append(direction == DIR_FASTBOOT
                    ? "默认规则：系统 + 引导链 + 固件，跳过 recovery"
                    : "默认规则：系统 + 引导链，跳过固件与 recovery");
        }
        if (plan.guessedFromNames) {
            sb.append("\n未找到刷机脚本，按文件名推断分区");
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
        if (plan.customSelection) {
            for (String w : plan.warnings) {
                if (w.contains("固件分区")) {
                    sb.append("\n⚠ ").append(w);
                    break;
                }
            }
        }
        partsNote.setText(sb.toString());
        partsNote.setTextColor(plan.criticalProblems.isEmpty() ? As.INK3 : As.RED);
        syncPresetChips();
        syncScopeSeg(true);
        updateScopeHint();
    }

    private void syncPresetChips() {
        if (presetChips[0] == null) return;
        boolean d = plan == null ? pendingPreset <= 0 : !customSel;
        boolean b = plan == null ? pendingPreset == 1 : chosenMatches(BOOT_PART_LIST);
        boolean s = plan == null ? pendingPreset == 3 : chosenMatches(SYSTEM_PART_LIST);
        boolean a = plan == null ? pendingPreset == 2
                : (customSel && plan.includeCount() == selectableCount());
        boolean[] on = {d, b, s, a};
        for (int i = 0; i < presetChips.length; i++) {
            TextView c = presetChips[i];
            c.setTextColor(on[i] ? As.BLUE : As.INK2);
            c.setTypeface(on[i] ? As.medium(this) : As.regular(this));
            c.setBackground(on[i] ? As.fill(this, As.BLUE_SOFT, 8) : null);
        }
    }

    private void syncScopeSeg(boolean animate) {
        if (scopeSeg == null) return;
        int idx;
        if (plan == null) {
            idx = pendingPreset == 1 ? 1 : (pendingPreset == 2 ? 2 : 0);
        } else if (!customSel) {
            idx = 0;
        } else if (chosenMatches(BOOT_PART_LIST)) {
            idx = 1;
        } else if (plan.includeCount() == selectableCount()) {
            idx = 2;
        } else {
            idx = -1;
        }
        scopeSeg.setIndex(idx, animate);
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
        // 预设里有、但这个包里没有的分区不能算进"应选集合"，否则永远匹配不上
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
        String verb = direction == DIR_FASTBOOT ? "生成线刷包" : "生成卡刷包";
        if (plan != null && plan.includeCount() > 0) {
            btnConvert.setText(verb + " · " + plan.includeCount() + " 个");
        } else {
            btnConvert.setText(verb);
        }
        // 首页大按钮分析后也是「生成…」：自动识别包类型把方向切过来时，
        // 这句赋值发生在 setDirection 之前，必须在这里按新方向补一次
        if (btnAnalyze != null && plan != null) btnAnalyze.setText(verb);
    }

    private void updatePartsFoot() {
        if (partsFoot == null) return;
        if (plan == null) {
            partsFoot.setText("先在首页选好" + srcName() + "并分析");
            return;
        }
        partsFoot.setText("预计输出 " + fmtSize(plan.totalPaddedBytes())
                + " · 存放于" + outputDesc());
    }

    private void updateTaskSummary() {
        if (taskTitle == null || taskSub == null || plan == null) return;
        if (!busy) {
            taskTitle.setText("已分析，可以开始生成");
            taskSub.setText(plan.includeCount() + " 个分区 · "
                    + (direction == DIR_FASTBOOT ? "输出 " : "预计输出 ")
                    + fmtSize(plan.totalPaddedBytes()));
        }
    }

    // ---------------------------------------------------------------- 任务页

    private View buildTask() {
        ScrollView sv = page();
        pageScrolls[PAGE_TASK] = sv;
        LinearLayout col = column(sv);

        eyebrow(col, "转换内核 v1.6", As.GREEN);
        titleText(col, "任务");

        FrameLayout hero = new FrameLayout(this);
        ring = new AsRing(this);
        hero.addView(ring, new FrameLayout.LayoutParams(dp(166), dp(166)));

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout pctRow = new LinearLayout(this);
        pctRow.setOrientation(LinearLayout.HORIZONTAL);
        pctRow.setGravity(Gravity.BOTTOM);
        pctNum = As.text(this, "0", 40f, As.INK, true);
        pctNum.setLetterSpacing(-0.05f);
        pctUnit = As.text(this, "%", 20f, As.INK, true);
        pctUnit.setPadding(0, 0, 0, dp(4));
        pctRow.addView(pctNum);
        pctRow.addView(pctUnit);
        center.addView(pctRow);

        ringLabel = As.text(this, "准备中", 12f, As.INK3, false);
        ringLabel.setPadding(0, dp(5), 0, 0);
        center.addView(ringLabel);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER;
        hero.addView(center, clp);

        FrameLayout heroWrap = new FrameLayout(this);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(dp(166), dp(166));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        heroWrap.addView(hero, hlp);
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(174));
        wrapLp.topMargin = dp(8);
        col.addView(heroWrap, wrapLp);

        taskTitle = As.text(this, direction == DIR_FASTBOOT
                ? "选择卡刷包 → 分析 → 生成线刷包" : "选择线刷包 → 分析 → 生成卡刷包", 17f, As.INK, true);
        taskTitle.setGravity(Gravity.CENTER);
        taskTitle.setLetterSpacing(-0.01f);
        col.addView(taskTitle, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 6));

        taskSub = As.text(this, "等待开始", 13f, As.INK2, false);
        taskSub.setGravity(Gravity.CENTER);
        taskSub.setPadding(0, dp(5), 0, 0);
        col.addView(taskSub);

        AsCard steps = new AsCard(this);
        steps.padding(16, 2, 16, 2);
        steps.setClipToOutline(true);
        String[] names = stepNames();
        for (int i = 0; i < names.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(42));

            AsStepDot dot = new AsStepDot(this);
            stepDots[i] = dot;
            row.addView(dot, new LinearLayout.LayoutParams(dp(21), dp(21)));

            TextView n = As.text(this, names[i], 14.5f, As.INK2, false);
            n.setPadding(dp(12), 0, 0, 0);
            stepNameViews[i] = n;
            row.addView(n, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView val = As.text(this, "待开始", 12f, As.INK3, false);
            stepVals[i] = val;
            row.addView(val);

            steps.addView(row);
        }
        col.addView(steps, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 16));

        AsCard logCard = new AsCard(this, 16);
        logCard.padding(15, 12, 15, 12);
        tvLog = As.text(this, "等待开始…", 11f, 0xFF8A8A90, false);
        tvLog.setTypeface(As.mono(this));
        tvLog.setLineSpacing(dp(4), 1f);
        tvLog.setMaxLines(4);
        tvLog.setMinLines(3);
        tvLog.setEllipsize(null);
        logCard.addView(tvLog);
        col.addView(logCard, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        taskSecondary = new AsButton(this, "后台运行", AsButton.WHITE);
        actions.addView(taskSecondary, new LinearLayout.LayoutParams(dp(100), dp(52)));
        taskPrimary = new AsButton(this, "查看分区", AsButton.PRIMARY);
        actions.addView(taskPrimary, lpH(0, dp(52), 10));
        ((LinearLayout.LayoutParams) taskPrimary.getLayoutParams()).width = 0;
        ((LinearLayout.LayoutParams) taskPrimary.getLayoutParams()).weight = 1f;
        col.addView(actions, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 12));

        taskPrimary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPage(PAGE_PARTS, true);
            }
        });
        taskSecondary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy) {
                    showPage(PAGE_HOME, true);
                    return;
                }
                CharSequence t = taskSecondary.getText();
                if ("分享".equals(t)) {
                    shareOutput();
                } else if ("复制报告".equals(t)) {
                    copy(lastResultMessage == null ? "" : lastResultMessage);
                } else {
                    showPage(PAGE_HOME, true);
                }
            }
        });

        return sv;
    }

    private void setStep(int index, int state, String value) {
        if (index < 0 || index >= stepDots.length) return;
        stepDots[index].setState(state);
        stepVals[index].setText(value);
    }

    private String[] stepNames() {
        return direction == DIR_FASTBOOT
                ? new String[]{"解析卡刷包", "提取镜像", "重新打包", "生成脚本"}
                : new String[]{"解析包结构", "展开 sparse 镜像", "按偏移写入分区", "MD5 校验"};
    }

    private void refreshStepNames() {
        String[] names = stepNames();
        for (int i = 0; i < names.length; i++) {
            if (stepNameViews[i] != null) stepNameViews[i].setText(names[i]);
        }
    }

    private void resetSteps() {
        for (int i = 0; i < stepDots.length; i++) {
            setStep(i, AsStepDot.TODO, "待开始");
        }
    }

    private void setPct(String text, boolean number) {
        if (pctNum == null) return;
        pctNum.setText(text);
        pctNum.setTextSize(TypedValue.COMPLEX_UNIT_SP, number ? 40f : 26f);
        pctUnit.setVisibility(number ? View.VISIBLE : View.GONE);
    }

    private void updateStepsForProgress(int pct) {
        if (pct >= 100) {
            for (int i = 0; i < 4; i++) setStep(i, AsStepDot.DONE,
                    i == 3 ? "已完成" : stepVals[i].getText().toString());
            return;
        }
        setStep(0, AsStepDot.DONE, "0.4 s");
        setStep(1, AsStepDot.DONE, "完成");
        if (pct >= 0) {
            setStep(2, AsStepDot.NOW, pct + "%");
            setStep(3, AsStepDot.TODO, "待开始");
        }
    }

    // ---------------------------------------------------------------- 历史页

    private View buildHistory() {
        ScrollView sv = page();
        pageScrolls[PAGE_HISTORY] = sv;
        LinearLayout col = column(sv);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.BOTTOM);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        historyEyebrow = eyebrow(left, "保存 0 条 · 最多 20 条", 0);
        titleText(left, "历史");
        head.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clearHistoryBtn = As.text(this, "清空", 13.5f, As.BLUE, true);
        clearHistoryBtn.setPadding(dp(10), dp(8), dp(2), dp(8));
        clearHistoryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearHistory();
            }
        });
        As.press(clearHistoryBtn, 0.94f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(3);
        head.addView(clearHistoryBtn, clp);
        col.addView(head);

        lede(col, "解析过的一次就记住了，点一下直接回到分区表。");

        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        col.addView(historyList, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 4));

        AsCard emptyCard = new AsCard(this);
        emptyCard.padding(16, 30, 16, 30);
        LinearLayout emptyInner = new LinearLayout(this);
        emptyInner.setOrientation(LinearLayout.VERTICAL);
        emptyInner.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView emptyIc = new ImageView(this);
        emptyIc.setImageDrawable(As.icon(this, R.drawable.as_history, 0xFFC7C7CC));
        emptyInner.addView(emptyIc, lpH(dp(30), dp(30), 0));
        TextView emptyTitle = As.text(this, "还没有解析记录", 15f, As.INK, true);
        emptyTitle.setGravity(Gravity.CENTER);
        emptyTitle.setPadding(0, dp(12), 0, 0);
        emptyInner.addView(emptyTitle);
        TextView emptySub = As.text(this, "分析一个线刷包，之后点一下就能回到分区表",
                12.5f, As.INK2, false);
        emptySub.setGravity(Gravity.CENTER);
        emptySub.setPadding(0, dp(7), 0, 0);
        emptyInner.addView(emptySub);
        emptyCard.addView(emptyInner);
        historyEmpty = emptyCard;

        TextView foot = As.text(this,
                "最多保留 " + HistoryStore.MAX + " 条，再多了自动删最早的。长按记录可删除单条。"
                        + "记录只存分区表和选项，不存镜像本身。",
                11.5f, As.INK3, false);
        foot.setLineSpacing(dp(3), 1f);
        foot.setPadding(dp(2), dp(16), dp(2), 0);
        col.addView(foot);

        renderHistory();
        return sv;
    }

    private void renderHistory() {
        if (historyList == null) return;
        if (history == null) history = new HistoryStore();
        historyList.removeAllViews();

        int n = history.size();
        if (historyEyebrow != null) {
            historyEyebrow.setText("保存 " + n + " 条 · 最多 " + HistoryStore.MAX + " 条");
        }
        if (clearHistoryBtn != null) {
            clearHistoryBtn.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        }

        if (n == 0) {
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = dp(12);
            historyList.addView(historyEmpty, elp);
            return;
        }

        for (int i = 0; i < n; i++) {
            HistoryStore.Entry e = history.list().get(i);
            e.alive = historyAlive(e);
            View card = historyCard(e);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(12);
            historyList.addView(card, lp);
        }
    }

    private View historyCard(final HistoryStore.Entry e) {
        boolean live = e.id == activeHistoryId;
        AsCard card = new AsCard(this);
        card.padding(15, 15, 16, 15);
        card.setClickable(true);
        As.press(card);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconBox = new FrameLayout(this);
        iconBox.setBackground(As.fill(this, live ? As.BLUE_SOFT : 0xFFF4F4F6, 12));
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(As.icon(this, R.drawable.as_file,
                live ? As.BLUE : 0xFF8E8E93));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(20), dp(20));
        ilp.gravity = Gravity.CENTER;
        iconBox.addView(ic, ilp);
        row.addView(iconBox, lpH(dp(40), dp(40), 0));

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        TextView name = As.text(this,
                e.name == null || e.name.isEmpty() ? "未命名刷机包" : e.name,
                14.5f, As.INK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        main.addView(name);

        TextView meta = As.text(this, historyMeta(e), 11.5f, As.INK3, false);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        meta.setPadding(0, dp(4), 0, 0);
        main.addView(meta);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = dp(13);
        row.addView(main, mlp);

        String stText;
        int bg;
        int fg;
        if (!e.alive) {
            stText = "源已失效";
            bg = 0xFFF0F0F2;
            fg = As.INK2;
        } else if (live) {
            stText = "当前";
            bg = As.BLUE_SOFT;
            fg = 0xFF0064C8;
        } else {
            stText = "可恢复";
            bg = 0x1F34C759;
            fg = 0xFF1F9C43;
        }
        TextView pill = As.pill(this, stText, bg, fg);
        row.addView(pill, lpH(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        ImageView chev = new ImageView(this);
        chev.setImageDrawable(As.icon(this, R.drawable.as_chevron, As.CHEVRON));
        row.addView(chev, lpH(dp(15), dp(15), 6));

        card.addView(row);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreHistory(e);
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                confirmDeleteHistory(e);
                return true;
            }
        });
        return card;
    }

    private String historyMeta(HistoryStore.Entry e) {
        // 一行只放识别信息：方向 · 类型 · 体积 · 时间
        boolean reverse = e.plan != null && e.plan.sourceKind == Planner.Plan.KIND_RECOVERY;
        StringBuilder sb = new StringBuilder(reverse ? "卡刷 → 线刷" : "线刷 → 卡刷");
        sb.append(" · ").append("tree".equals(e.kind) ? "文件夹" : "压缩包");
        if (e.totalBytes > 0) sb.append(" · ").append(fmtSize(e.totalBytes));
        sb.append(" · ").append(relTime(e.time));
        return sb.toString();
    }

    private String relTime(long t) {
        long d = System.currentTimeMillis() - t;
        if (d < 0) d = 0;
        if (d < 60_000L) return "刚刚";
        if (d < 3600_000L) return (d / 60_000L) + " 分钟前";
        if (d < 86400_000L) return (d / 3600_000L) + " 小时前";
        if (d < 7 * 86400_000L) return (d / 86400_000L) + " 天前";
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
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
        AssetFileDescriptor fd = null;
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
            toast("正在转换，等这次结束再切换");
            return;
        }
        if (e == null || e.plan == null) {
            toast("这条记录的数据不完整，请重新解析");
            return;
        }
        if (!e.alive) {
            toast("源文件已不在了，只能查看分区表；生成前需要重新选包");
        }

        plan = copyPlan(e.plan);
        if (plan == null) {
            toast("这条记录的数据不完整，请重新解析");
            return;
        }
        activeHistoryId = e.id;
        pendingPreset = -1;
        // 历史记录带着当时的转换方向，恢复后按钮和文案要跟着回去
        int wantDir = plan.sourceKind == Planner.Plan.KIND_RECOVERY ? DIR_FASTBOOT : DIR_CARD;
        if (direction != wantDir) setDirection(wantDir, false);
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
        inputBytes = -1;
        rootPatchSource = null;

        swWipe.setChecked(e.optWipe, false);
        swRecovery.setChecked(e.optRecovery, false);
        swVerify.setChecked(e.optVerify, false);
        swFastboot.setChecked(e.optFastboot, false);
        swFirmware.setChecked(e.optFirmware, false);

        customSel = e.useSelection;
        chosen.clear();
        chosen.addAll(e.selected);
        Planner.replan(plan, options());

        refreshInputText();
        refreshOutputText();
        btnAnalyze.setText(direction == DIR_FASTBOOT ? "生成线刷包" : "生成卡刷包");
        ring.setIndeterminate(false);
        ring.setImmediate(0);
        setPct("0", true);
        ringLabel.setText("已恢复");
        taskTitle.setText(plan.includeCount() + " 个分区将写入");
        taskSub.setText("预计输出 " + fmtSize(plan.totalPaddedBytes()));
        resetSteps();
        filter = 0;
        filterSeg.setIndex(0, false);
        renderPartList();
        updateSelInfo();
        updateConvertLabel();
        renderHistory();
        showPage(PAGE_PARTS, true);
        ScrollView sv = pageScrolls[PAGE_PARTS];
        if (sv != null) sv.scrollTo(0, 0);
    }

    private void confirmDeleteHistory(final HistoryStore.Entry e) {
        Dialog d = AsSheet.sheet(this, "删除「" + (e.name == null ? "未命名" : e.name) + "」？",
                new String[]{"删除记录"},
                new AsSheet.Run[]{
                        new AsSheet.Run() {
                            @Override
                            public void run() {
                                history.remove(e.id);
                                if (activeHistoryId == e.id) activeHistoryId = 0;
                                saveHistory();
                                renderHistory();
                            }
                        }
                }, new boolean[]{true});
        d.setCanceledOnTouchOutside(true);
    }

    private void confirmClearHistory() {
        if (history == null || history.isEmpty()) return;
        Dialog d = AsSheet.sheet(this, "清空全部 " + history.size() + " 条记录？\n"
                        + "线刷包本身不受影响，但需要重新分析才能回到分区表。",
                new String[]{"清空全部"},
                new AsSheet.Run[]{
                        new AsSheet.Run() {
                            @Override
                            public void run() {
                                history.clear();
                                activeHistoryId = 0;
                                saveHistory();
                                renderHistory();
                            }
                        }
                }, new boolean[]{true});
        d.setCanceledOnTouchOutside(true);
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
        e.itemCount = partitionCount();
        e.includeCount = plan.includeCount();
        e.totalBytes = plan.totalPaddedBytes();
        e.plan = copyPlan(plan);
        if (e.plan == null) return;

        HistoryStore.Entry old = history.find(kind, source);
        if (old != null) e.id = old.id;   // 同一来源沿用 id，列表里的「当前」标记不会跳
        history.put(e);
        activeHistoryId = e.id;
        saveHistory();
        renderHistory();
    }

    private Planner.Plan copyPlan(Planner.Plan p) {
        if (p == null) return null;
        try {
            return PlanCodec.decode(PlanCodec.encode(p));
        } catch (Exception e) {
            return null;
        }
    }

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
        LinearLayout col = column(sv);

        eyebrow(col, "ROM2CardFlash", 0);
        titleText(col, "设置");

        sectionLabel(col, "刷写默认值");
        AsCard normal = new AsCard(this);
        col.addView(normal);

        swWipe = new AsSwitch(this);
        addSwitchRow(normal, true, "清除 Data",
                "默认保留；只有写入包内 userdata.img 才需要打开", swWipe);

        swRecovery = new AsSwitch(this);
        addSwitchRow(normal, false, "包含 recovery",
                "默认不刷，避免覆盖当前 TWRP / SHRP", swRecovery);

        swVerify = new AsSwitch(this);
        addSwitchRow(normal, false, "写入后校验 MD5",
                "更安全，约多花 30% 时间", swVerify);

        swFastboot = new AsSwitch(this);
        swFastboot.setChecked(true, false);
        addSwitchRow(normal, false, "附带电脑端 fastboot 脚本",
                "在 zip 内生成 pc_fastboot/，可回刷同一套镜像", swFastboot);

        sectionLabel(col, "存储");
        AsCard storage = new AsCard(this);
        col.addView(storage);

        LinearLayout cacheRow = actionRow(storage, true, "解压缓存",
                "大包解压后可复用，不用重复展开");
        cacheValue = As.text(this, "计算中…", 13.5f, As.INK3, false);
        cacheRow.addView(cacheValue, lpH(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        ImageView cacheChev = new ImageView(this);
        cacheChev.setImageDrawable(As.icon(this, R.drawable.as_chevron, As.CHEVRON));
        cacheRow.addView(cacheChev, lpH(dp(15), dp(15), 6));
        cacheRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmCleanCache();
            }
        });
        As.press(cacheRow, 0.995f);

        LinearLayout outputRow = actionRow(storage, false, "输出位置",
                "默认系统「下载」目录，可另选");
        outputValue = As.text(this, "系统「下载」目录", 13.5f, As.INK3, false);
        outputRow.addView(outputValue, lpH(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        ImageView outChev = new ImageView(this);
        outChev.setImageDrawable(As.icon(this, R.drawable.as_chevron, As.CHEVRON));
        outputRow.addView(outChev, lpH(dp(15), dp(15), 6));
        outputRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!busy) pickOutput();
            }
        });
        As.press(outputRow, 0.995f);

        sectionLabel(col, "危险选项");
        AsCard danger = new AsCard(this);
        col.addView(danger);
        swFirmware = new AsSwitch(this);
        LinearLayout fwRow = addSwitchRow(danger, true, "允许写入固件分区",
                "bootloader / xbl / modem 刷错会直接变砖", swFirmware);
        TextView fwName = (TextView) ((LinearLayout) fwRow.getChildAt(0)).getChildAt(0);
        fwName.setTextColor(As.RED);
        swFirmware.setOnChecked(new AsSwitch.OnChecked() {
            @Override
            public void onChecked(boolean checked) {
                if (!checked) return;
                Dialog d = AsSheet.alert(MainActivity.this, "确定要包含固件分区？",
                        "bootloader、xbl、modem 这些分区刷错会直接变砖，且卡刷写固件本身风险很高。\n\n"
                                + "只有在你明确知道自己在做什么、并且已经有线刷救砖方案时才打开。",
                        new String[]{"仍然打开", "取消"},
                        new AsSheet.Run[]{
                                new AsSheet.Run() {
                                    @Override
                                    public void run() {
                                        swFirmware.setChecked(true);
                                    }
                                },
                                new AsSheet.Run() {
                                    @Override
                                    public void run() {
                                        swFirmware.setChecked(false);
                                    }
                                }
                        }, new boolean[]{true, false});
                d.setCanceledOnTouchOutside(false);
            }
        });

        sectionLabel(col, "关于");
        AsCard about = new AsCard(this);
        col.addView(about);

        LinearLayout verRow = actionRow(about, true, "版本", null);
        TextView ver = As.text(this, versionText(), 13.5f, As.INK3, false);
        verRow.addView(ver);

        LinearLayout helpRow = actionRow(about, false, "使用说明", null);
        ImageView helpChev = new ImageView(this);
        helpChev.setImageDrawable(As.icon(this, R.drawable.as_chevron, As.CHEVRON));
        helpRow.addView(helpChev, new LinearLayout.LayoutParams(dp(15), dp(15)));
        helpRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHelp();
            }
        });
        As.press(helpRow, 0.995f);

        LinearLayout gitRow = actionRow(about, false, "开源地址", null);
        TextView git = As.text(this, "GitHub", 13.5f, As.INK3, false);
        gitRow.addView(git, lpH(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        ImageView gitChev = new ImageView(this);
        gitChev.setImageDrawable(As.icon(this, R.drawable.as_chevron, As.CHEVRON));
        gitRow.addView(gitChev, lpH(dp(15), dp(15), 6));
        gitRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openGitHub();
            }
        });
        As.press(gitRow, 0.995f);

        TextView foot = As.text(this,
                "转换内核沿用 v1.6 · 不联网 · 不上传任何镜像",
                11.5f, As.INK3, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(20), 0, dp(8));
        col.addView(foot);

        refreshCacheSize();
        return sv;
    }

    private LinearLayout addSwitchRow(AsCard card, boolean first, String name, String sub,
                                      AsSwitch sw) {
        LinearLayout row = actionRow(card, first, name, sub);
        row.addView(sw, lpH(dp(51), dp(31), 10));
        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 整行可点，和 iOS 设置页一致
                View s = ((LinearLayout) v).getChildAt(((LinearLayout) v).getChildCount() - 1);
                if (s instanceof AsSwitch) ((AsSwitch) s).performClick();
            }
        });
        return row;
    }

    private LinearLayout actionRow(AsCard card, boolean first, String name, String sub) {
        if (!first) card.addView(hline(16));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(54));
        row.setPadding(dp(16), dp(11), dp(16), dp(11));

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        TextView n = As.text(this, name, 15f, As.INK, false);
        main.addView(n);
        if (!TextUtils.isEmpty(sub)) {
            TextView s = As.text(this, sub, 11.5f, As.INK3, false);
            s.setLineSpacing(dp(2), 1f);
            s.setPadding(0, dp(3), 0, 0);
            main.addView(s);
        }
        row.addView(main, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row);
        return row;
    }

    private void refreshCacheSize() {
        if (cacheValue == null) return;
        final File dir = ArchiveExtractor.cacheDir(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final long size = dirSize(dir, 0);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive() || cacheValue == null) return;
                        cacheValue.setText(size > 0 ? fmtSize(size) : "空");
                    }
                });
            }
        }, "rom2card-cache").start();
    }

    private long dirSize(File f, int depth) {
        if (f == null || depth > 6) return 0;
        if (f.isFile()) return f.length();
        File[] kids = f.listFiles();
        if (kids == null) return 0;
        long sum = 0;
        for (File k : kids) sum += dirSize(k, depth + 1);
        return sum;
    }

    private void confirmCleanCache() {
        Dialog d = AsSheet.sheet(this, "清理解压缓存？下次生成会重新解压一次，线刷包与卡刷包都不受影响。",
                new String[]{"清理缓存"},
                new AsSheet.Run[]{
                        new AsSheet.Run() {
                            @Override
                            public void run() {
                                ArchiveExtractor.clean(MainActivity.this);
                                extractedDir = null;
                                toast("缓存已清理");
                                refreshCacheSize();
                            }
                        }
                }, new boolean[]{true});
        d.setCanceledOnTouchOutside(true);
    }

    private String versionText() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception e) {
            return "—";
        }
    }

    private void openGitHub() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)));
        } catch (Exception e) {
            copy(GITHUB_URL);
        }
    }

    // ---------------------------------------------------------------- 业务

    /** 换了输入包：勾选、历史标记、主按钮文案都回到初始状态。 */
    private void resetSel() {
        customSel = false;
        chosen.clear();
        pendingPreset = -1;
        activeHistoryId = 0;
        if (btnAnalyze != null) btnAnalyze.setText("分析包内容");
        syncScopeSeg(false);
    }

    private Options options() {
        Options o = new Options();
        o.wipeData = swWipe != null && swWipe.isChecked();
        o.includeRecovery = swRecovery != null && swRecovery.isChecked();
        o.verifyAfterFlash = swVerify != null && swVerify.isChecked();
        o.generateFastbootScript = swFastboot == null || swFastboot.isChecked();
        o.includeFirmware = swFirmware != null && swFirmware.isChecked();
        o.rootPatchSource = rootPatchSource;
        o.toFastboot = direction == DIR_FASTBOOT;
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
        inputBytes = -1;
        resetAutoOutput();
        resetSel();
        try {
            getContentResolver().takePersistableUriPermission(u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignore) {
            // 临时授权也能读
        }
        inputName = displayName(u);
        captureInputSize(u);
    }

    /** 文件名只去掉真正不能用的字符：中文包名保留，别全变成下划线。 */
    private String sanitizeName(String n) {
        if (n == null) return "rom";
        String t = n.replaceAll("[\\\\/:*?\"<>|\\s]", "_");
        t = t.replaceAll("_+", "_").replaceAll("^_|_$", "");
        return t.isEmpty() ? "rom" : t;
    }

    /** 换了输入包：自动建在「下载」里的输出项要按新包名重来，免得把上一份悄悄覆盖。 */
    private void resetAutoOutput() {
        if (outputPicked) return;
        outputUri = null;
        outputName = null;
    }

    /** 没选输出位置时自动落到系统「下载」目录，省一步 SAF。 */
    private Uri ensureOutput() {
        if (outputUri != null) return outputUri;
        String base = "rom";
        if (inputName != null) {
            String n = inputName;
            int dot = n.lastIndexOf('.');
            if (dot > 0) n = n.substring(0, dot);
            n = sanitizeName(n);
            if (n.length() > 0) base = n;
        }
        String name = base + (direction == DIR_FASTBOOT ? "_fastboot.zip" : "_cardflash.zip");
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
                    outputPicked = false;
                    refreshOutputText();
                    return u;
                }
            }
            File dir = getExternalFilesDir(null);
            if (dir != null) {
                outputUri = Uri.fromFile(new File(dir, name));
                outputName = name;
                outputPicked = false;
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
            n = sanitizeName(n);
            if (n.length() > 0) base = n;
        }
        i.putExtra(Intent.EXTRA_TITLE, base + (direction == DIR_FASTBOOT ? "_fastboot.zip" : "_cardflash.zip"));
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
            inputBytes = -1;
            resetAutoOutput();
            resetSel();
            try {
                cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignore) {
                // ignore
            }
            inputName = displayName(uri);
            refreshInputText();
            if (btnAnalyze != null) btnAnalyze.setText("分析包内容");
            toast("已选择文件夹，点「分析包内容」");
        } else if (requestCode == REQ_ARCHIVE) {
            archiveUri = uri;
            treeUri = null;
            extractedDir = null;
            plan = null;
            inputBytes = -1;
            resetAutoOutput();
            resetSel();
            try {
                cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignore) {
                // ignore
            }
            inputName = displayName(uri);
            captureInputSize(uri);
            refreshInputText();
            if (btnAnalyze != null) btnAnalyze.setText("分析包内容");
            toast("已选择压缩包，点「分析包内容」");
        } else if (requestCode == REQ_OUT) {
            outputUri = uri;
            outputName = displayName(uri);
            outputPicked = true;
            try {
                cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignore) {
                // ignore
            }
            refreshOutputText();
            toast("保存位置已更新");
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

    private void captureInputSize(final Uri u) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                long len = -1;
                AssetFileDescriptor fd = null;
                try {
                    if ("file".equals(u.getScheme()) && u.getPath() != null) {
                        File f = new File(u.getPath());
                        if (f.isFile()) len = f.length();
                    }
                    if (len <= 0) {
                        fd = getContentResolver().openAssetFileDescriptor(u, "r");
                        if (fd != null) len = fd.getLength();
                    }
                } catch (Exception ignore) {
                    // 未知大小
                } finally {
                    if (fd != null) {
                        try {
                            fd.close();
                        } catch (Exception ignore) {
                            // ignore
                        }
                    }
                }
                final long size = len;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive()) return;
                        inputBytes = size;
                        refreshInputText();
                    }
                });
            }
        }, "rom2card-size").start();
    }

    private void refreshInputText() {
        if (pickerTitle == null) return;
        boolean has = treeUri != null || archiveUri != null;
        if (!has) {
            pickerTitle.setText("选择" + srcName());
            pickerSub.setText(direction == DIR_FASTBOOT
                    ? "recovery 卡刷包 zip，或解压后的文件夹"
                    : "压缩包，或包含 images 的文件夹");
            packageCard.setVisibility(View.GONE);
            homeFoot.setText(footText());
            return;
        }
        pickerTitle.setText(TextUtils.isEmpty(inputName) ? "已选择" + srcName() : inputName);
        pickerSub.setText("点按更换" + srcName());
        packageCard.setVisibility(View.VISIBLE);

        setPill(pkgKind, treeUri != null ? "文件夹" : "压缩包", As.BLUE_SOFT, 0xFF0064C8);
        if (plan != null) {
            setPill(pkgState, "已分析", 0x1F34C759, 0xFF1F9C43);
        } else {
            setPill(pkgState, "待分析", 0xFFF0F0F2, As.INK2);
        }

        pkgSize.setText(inputBytes > 0 ? fmtSize(inputBytes) : "");

        pkgName.setText(TextUtils.isEmpty(inputName) ? srcName() : inputName);
        if (plan != null && plan.scriptPath != null) {
            pkgPath.setText(plan.scriptPath);
        } else if (treeUri != null) {
            pkgPath.setText("文件夹 · 直接读取，不复制");
        } else {
            pkgPath.setText(inputName == null ? "" : "压缩包 · 直读，必要时解压到缓存");
        }
        statParts.setText(plan == null ? "—" : String.valueOf(partitionCount()));
        statOut.setText(plan == null ? "—" : fmtSize(plan.totalPaddedBytes()));
        statScript.setText(plan == null ? "—" : scriptShort(plan));
        homeFoot.setText(plan == null ? footText()
                : (direction == DIR_FASTBOOT ? "输出 " : "预计输出 ")
                + fmtSize(plan.totalPaddedBytes()) + " · 存放于" + outputDesc());
    }

    private String outputDesc() {
        if (outputUri == null) return "系统「下载」目录";
        if (outputName != null) return "「" + outputName + "」";
        return "已选位置";
    }

    private void refreshOutputText() {
        if (outputValue != null) {
            outputValue.setText(outputUri == null || !outputPicked ? "系统「下载」目录"
                    : (outputName != null ? outputName : "已选位置"));
        }
        updatePartsFoot();
        if (nameReady()) refreshInputText();
    }

    private boolean nameReady() {
        return pickerTitle != null;
    }

    private void setBusy(boolean b) {
        busy = b;
        if (pickerCard != null) pickerCard.setEnabled(!b);
        if (btnAnalyze != null) btnAnalyze.setEnabled(!b);
        if (btnConvert != null) {
            btnConvert.setEnabled(!b && plan != null && plan.includeCount() > 0);
        }
        if (scopeSeg != null) scopeSeg.setEnabled(!b);
        if (filterSeg != null) filterSeg.setEnabled(!b);
        if (selectAllLink != null) selectAllLink.setEnabled(!b);
        if (b) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void onProgress(int pct, String text) {
        if (text != null) {
            appendLog(text);
            // "转换中… 78%" 这类纯进度行不复述，大数字已经在显示百分比
            boolean pctOnly = text.startsWith("转换中")
                    || text.matches(".*\\s\\d+%$");
            if (!pctOnly) taskTitle.setText(text);
        }
        if (pct >= 0) {
            lastPct = pct;
            ring.setIndeterminate(false);
            ring.setProgress(pct);
            setPct(String.valueOf(pct), true);
            ringLabel.setText(pct >= 100 ? "完成" : "进行中");
            updateStepsForProgress(pct);
        } else if (lastPct < 0) {
            ring.setIndeterminate(true);
            setPct("0", true);
            if ("准备中".equals(ringLabel.getText().toString())) ringLabel.setText("分析中");
        }
    }

    private void appendLog(String line) {
        if (tvLog == null || line == null) return;
        if (!logs.isEmpty() && logs.get(logs.size() - 1).equals(line)) return;
        logs.add(line);
        while (logs.size() > 4) logs.remove(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < logs.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(logs.get(i));
        }
        tvLog.setText(sb.toString());
    }

    private void analyze() {
        if (treeUri == null && archiveUri == null) {
            toast("请先选择" + srcName() + "文件夹或压缩包");
            return;
        }
        final Options opt = options();
        lastPct = -1;
        setBusy(true);
        logs.clear();
        showPage(PAGE_TASK, true);
        ring.setIndeterminate(true);
        setPct("0", true);
        ringLabel.setText("分析中");
        taskPrimary.setText("查看分区");
        taskSecondary.setText("后台运行");
        taskTitle.setText("读取文件列表…");
        taskSub.setText("正在扫描包结构");
        tvLog.setText("读取文件列表…");
        resetSteps();
        setStep(0, AsStepDot.NOW, "进行中");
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
                                setStepOnUi(1, AsStepDot.NOW, "解压中");
                                File dir = ArchiveExtractor.extract(MainActivity.this, archiveUri,
                                        inputName, new ArchiveExtractor.Progress() {
                                            long last = 0;

                                            @Override
                                            public void progress(long bytes, long sum, String current) {
                                                long now = System.currentTimeMillis();
                                                if (now - last > 400) {
                                                    last = now;
                                                    boolean percent = sum > 0 && bytes <= sum + (sum / 50);
                                                    String p = percent
                                                            ? (bytes * 100 / sum) + "%（"
                                                            + fmtSize(bytes) + " / " + fmtSize(sum) + "）"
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
                            btnAnalyze.setText(direction == DIR_FASTBOOT ? "生成线刷包" : "生成卡刷包");
                            applyPendingPreset();
                            ring.setIndeterminate(false);
                            ring.setImmediate(0);
                            setPct("0", true);
                            ringLabel.setText("已分析");
                            taskTitle.setText("已分析，可以开始生成");
                            taskSub.setText(p.includeCount() + " 个分区 · 预计输出 "
                                    + fmtSize(p.totalPaddedBytes()));
                            ticker.removeCallbacks(tick);
                            resetSteps();
                            setStep(0, AsStepDot.DONE, "完成");
                            setStep(1, AsStepDot.DONE, "完成");
                            setStep(2, AsStepDot.TODO, "生成时写入");
                            setStep(3, AsStepDot.TODO, "生成时校验");
                            // 包类型和方向不符就自动切：选了卡刷包却停在「线刷 → 卡刷」，
                            // 生成出来还是卡刷包，用户拿到手才发现白转一遍。
                            int wantDir = p.sourceKind == Planner.Plan.KIND_RECOVERY
                                    ? DIR_FASTBOOT : DIR_CARD;
                            if (direction != wantDir) {
                                setDirection(wantDir, false);
                                // 分析时用的还是旧方向的选项（固件默认跳过等），
                                // 方向一变必须按新规则重算勾选，否则界面上固件分区全被划掉
                                Planner.replan(p, options());
                                toast("检测到" + (wantDir == DIR_FASTBOOT ? "卡刷包" : "线刷包")
                                        + "，已切换为「" + (wantDir == DIR_FASTBOOT
                                        ? "卡刷 → 线刷" : "线刷 → 卡刷") + "」");
                            }
                            // 落历史要放在方向纠正之后：按旧方向记下来的勾选数、体积
                            // 和恢复出来的对不上（卡刷包被记成 8 MB 而不是 15 MB）
                            recordHistory();
                            renderPartList();
                            updateConvertLabel();
                            refreshInputText();
                            refreshOutputText();
                            showPage(PAGE_PARTS, true);
                            if (!p.criticalProblems.isEmpty()) {
                                StringBuilder sb = new StringBuilder();
                                for (String c : p.criticalProblems) sb.append("· ").append(c).append('\n');
                                Dialog d = AsSheet.alert(MainActivity.this,
                                        "包内容有问题", sb.toString().trim(),
                                        new String[]{"知道了"}, null, null);
                                d.setCanceledOnTouchOutside(false);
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
                            ring.setIndeterminate(false);
                            ring.setImmediate(0);
                            ticker.removeCallbacks(tick);
                            setPct("0", true);
                            ringLabel.setText("分析失败");
                            taskTitle.setText("分析失败");
                            taskSub.setText(String.valueOf(t.getMessage()));
                            showError("分析失败：\n" + t.getMessage());
                        }
                    });
                }
            }
        }, "rom2card-analyze").start();
    }

    private void setStepOnUi(final int i, final int state, final String val) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (alive()) setStep(i, state, val);
            }
        });
    }

    private void uiProgress(final int pct, final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (alive()) onProgress(pct, text);
            }
        });
    }

    private void applyPendingPreset() {
        int p = pendingPreset;
        pendingPreset = -1;
        customSel = false;
        chosen.clear();
        if (p == 1) {
            fillPreset(BOOT_PART_LIST);
            customSel = !chosen.isEmpty();
        } else if (p == 3) {
            fillPreset(SYSTEM_PART_LIST);
            customSel = !chosen.isEmpty();
        } else if (p == 2) {
            for (Planner.Item it : plan.items) {
                if (selectable(it)) chosen.add(Planner.partBase(it.partition));
            }
            customSel = !chosen.isEmpty();
        }
        if (!customSel) {
            for (Planner.Item it : plan.items) {
                if (it.include) chosen.add(Planner.partBase(it.partition));
            }
        }
        Planner.replan(plan, options());
    }

    private void fillPreset(String[] names) {
        Set<String> want = new LinkedHashSet<>(java.util.Arrays.asList(names));
        for (Planner.Item it : plan.items) {
            if (!selectable(it)) continue;
            if (want.contains(Planner.partBase(it.partition))) {
                chosen.add(Planner.partBase(it.partition));
            }
        }
    }

    private void startConvert() {
        if (plan == null) {
            toast("请先点「分析包内容」");
            return;
        }
        if (!sourceAvailable()) {
            // 历史恢复出来的会话可能早就不在原路径了：直接清干净回首页，别留半截状态
            toast("源文件已不在了，请重新选择线刷包");
            plan = null;
            archiveUri = null;
            treeUri = null;
            extractedDir = null;
            inputName = null;
            inputBytes = -1;
            rootPatchSource = null;
            resetAutoOutput();
            resetSel();
            refreshInputText();
            refreshOutputText();
            renderPartList();
            updateConvertLabel();
            renderHistory();
            showPage(PAGE_HOME, true);
            return;
        }
        if (ensureOutput() == null) {
            toast("无法创建输出文件，请手动选择保存位置");
            return;
        }
        if (plan.includeCount() == 0) {
            toast(customSel ? "一个分区都没勾选" : "没有可写入的分区");
            return;
        }
        if (!plan.criticalProblems.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String c : plan.criticalProblems) sb.append("· ").append(c).append('\n');
            sb.append("\n这样的包刷进去系统不会更新，可能开不了机。确定要继续生成吗？");
            Dialog d = AsSheet.alert(this, "关键分区缺失", sb.toString().trim(),
                    new String[]{"仍然继续", "取消"},
                    new AsSheet.Run[]{
                            new AsSheet.Run() {
                                @Override
                                public void run() {
                                    doStartConvert();
                                }
                            }
                    }, new boolean[]{true, false});
            d.setCanceledOnTouchOutside(false);
            return;
        }
        doStartConvert();
    }

    /** 生成前先确认源还能读，别让恢复出来的历史对着失效路径白跑一次。 */
    private boolean sourceAvailable() {
        if (extractedDir != null && new File(extractedDir).isDirectory()) return true;
        if (archiveUri != null) {
            AssetFileDescriptor fd = null;
            try {
                fd = getContentResolver().openAssetFileDescriptor(archiveUri, "r");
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
        if (treeUri != null) {
            Cursor c = null;
            try {
                c = getContentResolver().query(treeUri,
                        new String[]{"document_id"}, null, null, null);
                return c != null && c.moveToFirst();
            } catch (Throwable t) {
                return false;
            } finally {
                if (c != null) c.close();
            }
        }
        return false;
    }

    private void doStartConvert() {
        lastPct = -1;
        setBusy(true);
        logs.clear();
        showPage(PAGE_TASK, true);
        ring.setIndeterminate(false);
        ring.setImmediate(0);
        setPct("0", true);
        ringLabel.setText("准备中");
        taskPrimary.setText("查看分区");
        taskSecondary.setText("后台运行");
        taskTitle.setText("准备中…");
        taskSub.setText((plan == null ? 0 : plan.includeCount()) + " 个分区 · 已用 0 秒");
        tvLog.setText("准备中…");
        resetSteps();
        setStep(0, AsStepDot.DONE, "完成");
        setStep(1, AsStepDot.DONE, "完成");
        setStep(2, AsStepDot.NOW, "进行中");
        setStep(3, AsStepDot.TODO, "待开始");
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
        i.putExtra(ConvertService.EXTRA_DIRECTION, direction == DIR_FASTBOOT);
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
        ring.setIndeterminate(false);
        if (ok) {
            ring.setProgress(100);
            setPct("100", true);
            ringLabel.setText("完成");
            taskPrimary.setText("完成");
            taskSecondary.setText("分享");
            for (int i = 0; i < 4; i++) setStep(i, AsStepDot.DONE, i == 3 ? "已完成" : "完成");
            // 生成成功后刷新历史里的勾选与时间，下次恢复就是这次的配置
            recordHistory();
        } else {
            ring.setImmediate(0);
            setPct("0", true);
            ringLabel.setText("失败");
            taskPrimary.setText("返回");
            taskSecondary.setText("复制报告");
        }
        lastResultMessage = message;
        taskTitle.setText(ok ? (direction == DIR_FASTBOOT ? "线刷包已生成" : "卡刷包已生成")
                : (direction == DIR_FASTBOOT ? "打包失败" : "转换失败"));
        taskSub.setText(ok ? "已保存，可分享或去下载目录查看" : "查看日志后重试");
        appendLog(message);
        showPage(PAGE_TASK, true);

        // 标题已经写了"卡刷包已生成"，正文里重复的那一行去掉
        String body = message;
        String head = direction == DIR_FASTBOOT ? "线刷包已生成" : "卡刷包已生成";
        if (body.startsWith(head)) {
            body = body.substring(head.length()).trim();
        }
        // content:// 对用户没有意义，换成中文位置描述
        body = body.replaceAll("content://media/external/downloads/\\d+", "系统「下载」目录");
        body = body.replaceAll("content://com\\.android\\.providers\\.media\\.[^\\s]+", "系统「下载」目录");
        String title = !ok ? "转换失败"
                : (message.startsWith("转换完成，但缺少") ? "转换完成，但缺少关键分区"
                : (direction == DIR_FASTBOOT ? "线刷包已生成" : "卡刷包已生成"));
        Dialog d = AsSheet.alert(this, title, body,
                new String[]{"复制报告", "确定"},
                new AsSheet.Run[]{
                        new AsSheet.Run() {
                            @Override
                            public void run() {
                                copy(message);
                            }
                        }
                }, null);
        d.setCanceledOnTouchOutside(false);
    }

    private void shareOutput() {
        if (outputUri == null) {
            toast(direction == DIR_FASTBOOT ? "还没有生成线刷包" : "还没有生成卡刷包");
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("application/zip");
        i.putExtra(Intent.EXTRA_STREAM, outputUri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i,
                    direction == DIR_FASTBOOT ? "分享线刷包" : "分享卡刷包"));
        } catch (Exception e) {
            toast("无法分享，请到下载目录查看");
        }
    }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("rom2card", text));
            toast("已复制到剪贴板");
        }
    }

    private void showError(String msg) {
        if (!alive()) return;
        Dialog d = AsSheet.alert(this, "出错了", msg,
                new String[]{"知道了"}, null, null);
        d.setCanceledOnTouchOutside(false);
    }

    private void showHelp() {
        StringBuilder sb = new StringBuilder();
        sb.append("首页标题下面先选方向（选包后也会自动识别）：\n")
                .append("· 线刷 → 卡刷：把 fastboot 线刷包变成 TWRP / SHRP 卡刷 zip；\n")
                .append("· 卡刷 → 线刷：把 recovery 卡刷包变成 images/ + flash_all 的线刷包。\n\n");
        sb.append("1. 选择输入包：线刷方向优先选解压后的文件夹（含 flash_all.bat / images 目录）；")
                .append("卡刷方向选 recovery zip 或解压后的文件夹；")
                .append("也可以直接选 .zip，会先解压到应用缓存。\n\n")
                .append("2. 选择输出位置：必须是内部存储（FAT32 的 SD 卡单文件上限 4GB），文件名以 .zip 结尾。\n\n")
                .append("3. 点「分析包内容」，确认分区清单和预计大小。\n\n")
                .append("· 分区页可以自己勾选：点某一行切换勾选，「仅引导」只换 boot / init_boot / "
                        + "vendor_boot / dtbo / vbmeta，「仅系统」只刷 super，「全部」连固件分区一起。"
                        + "刷写脚本会按勾选的数量和分区名重新生成，没勾的保持手机上现有的版本。\n\n")
                .append("4. 点「生成卡刷包」/「生成线刷包」。卡刷包按 4KB 页对齐存放，刷机脚本直接按偏移写入分区；")
                .append("线刷包是 images/ + flash_all 脚本，不做对齐补齐。\n\n")
                .append("5. 卡刷：把 zip 放到手机存储，重启到 TWRP / SkyHawk(SHRP)，安装 → 选该 zip → 滑动确认。\n\n")
                .append("6. 线刷：把 zip 解压到电脑，手机进 fastboot，Windows 双击 flash_all.bat，")
                .append("Linux / macOS 运行 ./flash_all.sh（脚本不回锁 BL）。\n\n")
                .append("注意：\n")
                .append("· 默认不刷 recovery，避免覆盖 TWRP/SHRP。\n")
                .append("· 默认不清除 Data，适合保留数据升级。\n")
                .append("· 卡刷方向：固件分区（bootloader/xbl/abl/modem 等）默认不刷。\n")
                .append("· 线刷方向：固件分区默认一起写入，刷错 xbl / abl 仍会变砖。\n")
                .append("· 动态分区机型优先用带 super.img 的包。\n")
                .append("· 若 Recovery 开了 zip 签名验证，请先关闭。\n")
                .append("· 刷入报错时看 zip 同目录的 xxx.zip.rom2cf.log。\n")
                .append("· 不支持 payload.bin 格式；文件型卡刷包（没有整分区镜像）无法转线刷。\n")
                .append("· 刷机有风险，先备份；本工具不承担变砖责任。");
        Dialog d = AsSheet.doc(this, "使用说明", sb.toString());
        d.setCanceledOnTouchOutside(true);
    }
}
