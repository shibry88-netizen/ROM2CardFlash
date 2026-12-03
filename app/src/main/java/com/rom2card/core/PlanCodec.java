package com.rom2card.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * {@link Planner.Plan} 的二进制快照，供历史记录使用。
 *
 * <p>分析一个 8GB 级线刷包要列几千个目录项、逐个读镜像头，慢的时候几十秒；
 * 把分析结果原样存下来，下次点历史记录就能直接回到分区表。
 *
 * <p>不存 {@link FlashScriptParser.Action}——生成阶段只按 partition / srcPath /
 * rawSize / sparse 这几个字段取数据，action 属于分析过程的中间产物。
 * 字段一旦增删必须同时升 {@link #VERSION}，旧记录会被判为不可读而丢弃，
 * 不会读出串位的脏数据。
 */
public final class PlanCodec {

    private static final int MAGIC = 0x52324350;   // 'R' '2' 'C' 'P'
    private static final int VERSION = 2;

    private PlanCodec() {
    }

    public static byte[] encode(Planner.Plan p) {
        if (p == null) return null;
        ByteArrayOutputStream bo = new ByteArrayOutputStream(4096);
        DataOutputStream out = new DataOutputStream(bo);
        try {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            write(out, p);
            out.flush();
        } catch (IOException e) {
            // ByteArrayOutputStream 不会真的抛 IO，兜底返回 null 让调用方走重新分析
            return null;
        }
        return bo.toByteArray();
    }

    public static Planner.Plan decode(byte[] data) throws IOException {
        if (data == null || data.length < 8) throw new IOException("快照为空");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != MAGIC) throw new IOException("快照格式不匹配");
        int ver = in.readInt();
        if (ver != VERSION && ver != 1) throw new IOException("快照版本 " + ver + " 不受支持");
        return read(in, ver);
    }

    // ------------------------------------------------------------------ 写

    private static void write(DataOutputStream o, Planner.Plan p) throws IOException {
        str(o, p.scriptPath);
        o.writeInt(p.sourceKind);
        str(o, p.recoveryScriptPath);
        str(o, p.device);
        o.writeBoolean(p.fileTypeRecovery);
        o.writeInt(p.sdatGroups);
        o.writeBoolean(p.guessedFromNames);
        o.writeBoolean(p.rawBootSeen);
        o.writeBoolean(p.disableVeritySeen);
        o.writeBoolean(p.disableVerificationSeen);
        o.writeBoolean(p.payloadSeen);
        o.writeBoolean(p.customSelection);
        str(o, p.customNote);
        str(o, p.officialTool);
        o.writeLong(p.unusedBigBytes);

        o.writeInt(p.items.size());
        for (Planner.Item it : p.items) writeItem(o, it);
        strList(o, p.warnings);
        strList(o, p.criticalProblems);
        strList(o, p.erasePartitions);
        strList(o, p.unresolvedImages);
        strList(o, p.unusedBigFiles);
    }

    private static void writeItem(DataOutputStream o, Planner.Item it) throws IOException {
        str(o, it.partition);
        str(o, it.srcPath);
        o.writeLong(it.srcSize);
        o.writeLong(it.rawSize);
        o.writeBoolean(it.sparse);
        o.writeBoolean(it.compressed);
        o.writeBoolean(it.unparsed);
        o.writeBoolean(it.blocked);
        o.writeBoolean(it.include);
        str(o, it.reason);
        o.writeBoolean(it.referencedByScript);
        str(o, it.dupOf);
        o.writeBoolean(it.alternative);
        str(o, it.altTarget);
        str(o, it.altLabel);
        str(o, it.note);
        o.writeBoolean(it.defaultInclude);
        str(o, it.defaultReason);
    }

    // ------------------------------------------------------------------ 读

    private static Planner.Plan read(DataInputStream in, int ver) throws IOException {
        Planner.Plan p = new Planner.Plan();
        p.scriptPath = str(in);
        if (ver >= 2) {
            p.sourceKind = in.readInt();
            p.recoveryScriptPath = str(in);
            p.device = str(in);
            p.fileTypeRecovery = in.readBoolean();
            p.sdatGroups = in.readInt();
        }
        p.guessedFromNames = in.readBoolean();
        p.rawBootSeen = in.readBoolean();
        p.disableVeritySeen = in.readBoolean();
        p.disableVerificationSeen = in.readBoolean();
        p.payloadSeen = in.readBoolean();
        p.customSelection = in.readBoolean();
        p.customNote = str(in);
        p.officialTool = str(in);
        p.unusedBigBytes = in.readLong();

        int n = in.readInt();
        if (n < 0 || n > 2000) throw new IOException("条目数异常: " + n);
        for (int i = 0; i < n; i++) p.items.add(readItem(in));
        readList(in, p.warnings);
        readList(in, p.criticalProblems);
        readList(in, p.erasePartitions);
        readList(in, p.unresolvedImages);
        readList(in, p.unusedBigFiles);
        return p;
    }

    private static Planner.Item readItem(DataInputStream in) throws IOException {
        Planner.Item it = new Planner.Item();
        it.partition = str(in);
        it.srcPath = str(in);
        it.srcSize = in.readLong();
        it.rawSize = in.readLong();
        it.sparse = in.readBoolean();
        it.compressed = in.readBoolean();
        it.unparsed = in.readBoolean();
        it.blocked = in.readBoolean();
        it.include = in.readBoolean();
        it.reason = str(in);
        it.referencedByScript = in.readBoolean();
        it.dupOf = str(in);
        it.alternative = in.readBoolean();
        it.altTarget = str(in);
        it.altLabel = str(in);
        it.note = str(in);
        it.defaultInclude = in.readBoolean();
        it.defaultReason = str(in);
        if (it.reason == null) it.reason = "";
        if (it.defaultReason == null) it.defaultReason = "";
        if (it.altTarget == null) it.altTarget = "";
        if (it.altLabel == null) it.altLabel = "";
        if (it.note == null) it.note = "";
        return it;
    }

    // ------------------------------------------------------------------ 基础类型

    private static void str(DataOutputStream o, String s) throws IOException {
        if (s == null) {
            o.writeBoolean(false);
            return;
        }
        o.writeBoolean(true);
        o.writeUTF(s);
    }

    private static String str(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }

    private static void strList(DataOutputStream o, List<String> list) throws IOException {
        o.writeInt(list.size());
        for (String s : list) str(o, s);
    }

    private static void readList(DataInputStream in, List<String> into) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 5000) throw new IOException("列表长度异常: " + n);
        for (int i = 0; i < n; i++) {
            String s = str(in);
            if (s != null) into.add(s);
        }
    }
}
