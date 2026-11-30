package com.rom2card.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 解析 fastboot 线刷脚本（flash_all.bat / flash_all.sh），提取 flash / erase 指令。
 */
public final class FlashScriptParser {

    public enum Type { FLASH, ERASE }

    public static final class Action {
        public final Type type;
        public final String partition;
        public final String image;      // 仅 FLASH
        public final String rawLine;

        Action(Type type, String partition, String image, String rawLine) {
            this.type = type;
            this.partition = partition;
            this.image = image;
            this.rawLine = rawLine;
        }

        @Override
        public String toString() {
            return type == Type.FLASH
                    ? "flash " + partition + " " + image
                    : "erase " + partition;
        }
    }

    /** 脚本中引用但无法解析的镜像（例如变量路径） */
    public static final class Unresolved {
        public final String partition;
        public final String image;
        public final String line;

        Unresolved(String partition, String image, String line) {
            this.partition = partition;
            this.image = image;
            this.line = line;
        }
    }

    public static final class Result {
        public final List<Action> actions = new ArrayList<>();
        public final List<Action> callActions = new ArrayList<>();
        public final List<Unresolved> unresolved = new ArrayList<>();
        public boolean rawBootSeen;
        public boolean disableVeritySeen;
        public boolean disableVerificationSeen;
    }

    private FlashScriptParser() {
    }

    public static Result parse(List<String> lines) {
        Result r = new Result();
        for (String raw : lines) {
            String line = raw == null ? "" : raw.trim();
            if (line.isEmpty()) continue;
            char c0 = line.charAt(0);
            if (c0 == '#' || c0 == '@' || c0 == ':' || c0 == ';') continue;
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith("rem ") || lower.equals("rem")) continue;
            boolean hasFastboot = lower.contains("fastboot");
            boolean hasCall = lower.startsWith("call ") || lower.startsWith("call\t")
                    || lower.contains(" call ");
            if (!hasFastboot && !hasCall) continue;
            if (lower.contains("--disable-verity")) r.disableVeritySeen = true;
            if (lower.contains("--disable-verification")) r.disableVerificationSeen = true;

            List<String> toks = tokenize(line);
            int idx = findFastboot(toks);
            if (idx < 0) {
                // call :label partition image  形式的批处理子例程
                int ci = findToken(toks, "call");
                if (ci >= 0 && ci + 2 < toks.size()) {
                    String label = toks.get(ci + 1);
                    if (label.startsWith(":")) {
                        String part = stripQuotes(toks.get(ci + 2));
                        String img = ci + 3 < toks.size() ? stripQuotes(toks.get(ci + 3)) : "";
                        if (!part.isEmpty() && !part.startsWith("%")) {
                            r.callActions.add(new Action(Type.FLASH, part, img, line));
                        }
                    }
                }
                continue;
            }

            for (int j = idx + 1; j < toks.size(); j++) {
                String t = toks.get(j).toLowerCase(Locale.ROOT);
                if (t.startsWith("-") || t.startsWith("%")) continue;
                if (t.equals("flash")) {
                    String part = j + 1 < toks.size() ? toks.get(j + 1) : null;
                    String img = j + 2 < toks.size() ? toks.get(j + 2) : null;
                    if (part != null && img != null) {
                        r.actions.add(new Action(Type.FLASH, part, img, line));
                    } else if (part != null) {
                        r.unresolved.add(new Unresolved(part, "", line));
                    }
                    break;
                }
                if (t.equals("erase") || t.equals("format")) {
                    String part = j + 1 < toks.size() ? toks.get(j + 1) : null;
                    if (part != null) {
                        r.actions.add(new Action(Type.ERASE, part, null, line));
                    }
                    break;
                }
                if (t.equals("flash:raw")) {
                    String part = j + 1 < toks.size() ? toks.get(j + 1) : null;
                    r.rawBootSeen = true;
                    if (part != null) {
                        r.unresolved.add(new Unresolved(part, "(flash:raw)", line));
                    }
                    break;
                }
                if (t.equals("oem") || t.equals("reboot") || t.equals("boot")
                        || t.equals("getvar") || t.equals("devices") || t.equals("continue")) {
                    break;
                }
            }
        }
        return r;
    }

    /** 按空白切分，支持引号包裹的路径 */
    static List<String> tokenize(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuote = false;
        char quoteChar = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuote) {
                if (ch == quoteChar) {
                    inQuote = false;
                } else {
                    sb.append(ch);
                }
            } else if (ch == '"' || ch == '\'') {
                inQuote = true;
                quoteChar = ch;
            } else if (Character.isWhitespace(ch)) {
                if (sb.length() > 0) {
                    out.add(sb.toString());
                    sb.setLength(0);
                }
            } else {
                sb.append(ch);
            }
        }
        if (sb.length() > 0) out.add(sb.toString());
        return out;
    }

    private static String stripQuotes(String s) {
        String t = s.trim();
        if (t.length() >= 2 && ((t.startsWith("\"") && t.endsWith("\""))
                || (t.startsWith("'") && t.endsWith("'")))) {
            t = t.substring(1, t.length() - 1);
        }
        return t;
    }

    private static int findToken(List<String> toks, String name) {
        for (int i = 0; i < toks.size(); i++) {
            if (toks.get(i).equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    private static int findFastboot(List<String> toks) {
        for (int i = 0; i < toks.size(); i++) {
            String t = toks.get(i).toLowerCase(Locale.ROOT);
            String base = t;
            int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
            if (slash >= 0) base = base.substring(slash + 1);
            if (base.equals("fastboot") || base.equals("fastboot.exe") || base.endsWith("fastboot")
                    || base.endsWith("fastboot.exe")) {
                return i;
            }
        }
        return -1;
    }
}
