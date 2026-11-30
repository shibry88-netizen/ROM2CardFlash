package com.rom2card.core;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** 输入源抽象：Android 上由 SAF 实现，桌面上由 File 实现，便于测试。 */
public interface InputSource {
    /** 列出所有文件（相对路径，使用 '/'）。 */
    List<String> listFiles() throws IOException;

    boolean exists(String path);

    long size(String path) throws IOException;

    InputStream open(String path) throws IOException;

    void close() throws IOException;
}
