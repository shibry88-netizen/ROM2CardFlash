package com.rom2card.core;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 把卡刷包里的 {@code system.new.dat.br} + {@code system.transfer.list} 折叠成
 * 一个虚拟的 {@code system.img} 条目，让分区列表、探测和转换都按普通 raw 镜像处理。
 *
 * <p>原始 dat / transfer.list / patch.dat 从文件列表里隐藏，避免被当成
 * 「没用上的大文件」反复提示。
 */
public final class RecoveryImages implements InputSource {

    private final InputSource base;
    private final Map<String, SdatImage.Spec> virtuals;
    private final Set<String> hidden;

    private RecoveryImages(InputSource base, Map<String, SdatImage.Spec> virtuals,
                           Set<String> hidden) {
        this.base = base;
        this.virtuals = virtuals;
        this.hidden = hidden;
    }

    /** 没有 sdat 组时原样返回，不增加任何开销。 */
    public static InputSource wrap(InputSource base) {
        if (base == null) return null;
        try {
            List<String> files = base.listFiles();
            Map<String, String> lower = new LinkedHashMap<>();
            for (String f : files) {
                lower.put(f.toLowerCase(Locale.ROOT), f);
            }
            Map<String, SdatImage.Spec> map = new LinkedHashMap<>();
            Set<String> hidden = new LinkedHashSet<>();
            for (String f : files) {
                String lf = f.toLowerCase(Locale.ROOT);
                if (!lf.endsWith(".transfer.list")) continue;
                String prefix = f.substring(0, f.length() - ".transfer.list".length());
                String dat = null;
                for (String cand : new String[]{prefix + ".new.dat.br", prefix + ".new.dat"}) {
                    String real = lower.get(cand.toLowerCase(Locale.ROOT));
                    if (real != null) {
                        dat = real;
                        break;
                    }
                }
                if (dat == null) continue;
                String img = prefix + ".img";
                if (lower.containsKey(img.toLowerCase(Locale.ROOT))) continue;   // 已有真镜像，不覆盖
                SdatImage.Spec spec;
                try {
                    spec = SdatImage.readSpec(base, dat, f, img);
                } catch (Throwable t) {
                    continue;
                }
                if (spec.rawSize <= 0) continue;
                map.put(img.toLowerCase(Locale.ROOT), spec);
                hidden.add(lf);
                hidden.add(dat.toLowerCase(Locale.ROOT));
                String patch = (prefix + ".patch.dat").toLowerCase(Locale.ROOT);
                hidden.add(patch);
            }
            if (map.isEmpty()) return base;
            return new RecoveryImages(base, map, hidden);
        } catch (Throwable t) {
            return base;
        }
    }

    /** 找到的块映像组数（用于给用户一句说明）。 */
    public int size() {
        return virtuals.size();
    }

    @Override
    public List<String> listFiles() throws IOException {
        List<String> out = new ArrayList<>();
        for (String f : base.listFiles()) {
            if (hidden.contains(f.toLowerCase(Locale.ROOT))) continue;
            out.add(f);
        }
        out.addAll(virtuals.keySet());
        return out;
    }

    @Override
    public boolean exists(String path) {
        if (virtuals.containsKey(path.toLowerCase(Locale.ROOT))) return true;
        return base.exists(path);
    }

    @Override
    public long size(String path) throws IOException {
        SdatImage.Spec spec = virtuals.get(path.toLowerCase(Locale.ROOT));
        if (spec != null) return spec.rawSize;
        return base.size(path);
    }

    @Override
    public InputStream open(String path) throws IOException {
        SdatImage.Spec spec = virtuals.get(path.toLowerCase(Locale.ROOT));
        if (spec != null) return SdatImage.open(base, spec);
        return base.open(path);
    }

    @Override
    public void close() throws IOException {
        base.close();
    }
}
