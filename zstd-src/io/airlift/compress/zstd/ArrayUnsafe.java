/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.airlift.compress.zstd;

/**
 * 纯 Java 的 sun.misc.Unsafe 替身。
 *
 * Android 运行时虽然有 sun.misc.Unsafe 类，但没有 {@code theUnsafe} 字段、
 * 也没有 {@code ARRAY_BYTE_BASE_OFFSET} 常量，原版 aircompressor 一加载就
 * 抛 NoSuchFieldError / ExceptionInInitializerError，导致 zstd 镜像根本无法解压。
 *
 * 这里用普通字节数组访问实现同样的语义（小端），忽略数组基址（恒为 0）。
 */
final class ArrayUnsafe
{
    static final int ARRAY_BYTE_BASE_OFFSET = 0;

    private static byte[] bytes(Object base)
    {
        return (byte[]) base;
    }

    /** 越界读取时按可用字节组装（小端），缺失字节补 0。 */
    private static long tail(byte[] b, int i, int count)
    {
        long v = 0;
        for (int k = 0; k < count; k++) {
            int idx = i + k;
            if (idx < 0 || idx >= b.length) {
                continue;
            }
            v |= (b[idx] & 0xFFL) << (8 * k);
        }
        return v;
    }

    byte getByte(Object base, long address)
    {
        return bytes(base)[(int) address];
    }

    void putByte(Object base, long address, byte value)
    {
        bytes(base)[(int) address] = value;
    }

    short getShort(Object base, long address)
    {
        byte[] b = bytes(base);
        int i = (int) address;
        if (i + 2 <= b.length) {
            return (short) ((b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8));
        }
        // 原版 Unsafe 允许读数组尾部之外（读到相邻内存），这里补 0 保持一致语义
        return (short) tail(b, i, 2);
    }

    void putShort(Object base, long address, short value)
    {
        byte[] b = bytes(base);
        int i = (int) address;
        b[i] = (byte) value;
        b[i + 1] = (byte) (value >>> 8);
    }

    int getInt(Object base, long address)
    {
        byte[] b = bytes(base);
        int i = (int) address;
        if (i + 4 <= b.length) {
            return (b[i] & 0xFF)
                    | ((b[i + 1] & 0xFF) << 8)
                    | ((b[i + 2] & 0xFF) << 16)
                    | ((b[i + 3] & 0xFF) << 24);
        }
        return (int) tail(b, i, 4);
    }

    void putInt(Object base, long address, int value)
    {
        byte[] b = bytes(base);
        int i = (int) address;
        b[i] = (byte) value;
        b[i + 1] = (byte) (value >>> 8);
        b[i + 2] = (byte) (value >>> 16);
        b[i + 3] = (byte) (value >>> 24);
    }

    long getLong(Object base, long address)
    {
        byte[] b = bytes(base);
        int i = (int) address;
        if (i + 8 > b.length) {
            return tail(b, i, 8);
        }
        return (b[i] & 0xFFL)
                | ((b[i + 1] & 0xFFL) << 8)
                | ((b[i + 2] & 0xFFL) << 16)
                | ((b[i + 3] & 0xFFL) << 24)
                | ((b[i + 4] & 0xFFL) << 32)
                | ((b[i + 5] & 0xFFL) << 40)
                | ((b[i + 6] & 0xFFL) << 48)
                | ((b[i + 7] & 0xFFL) << 56);
    }

    void putLong(Object base, long address, long value)
    {
        byte[] b = bytes(base);
        int i = (int) address;
        b[i] = (byte) value;
        b[i + 1] = (byte) (value >>> 8);
        b[i + 2] = (byte) (value >>> 16);
        b[i + 3] = (byte) (value >>> 24);
        b[i + 4] = (byte) (value >>> 32);
        b[i + 5] = (byte) (value >>> 40);
        b[i + 6] = (byte) (value >>> 48);
        b[i + 7] = (byte) (value >>> 56);
    }

    void copyMemory(Object srcBase, long srcAddress, Object destBase, long destAddress, long bytes)
    {
        byte[] s = bytes(srcBase);
        byte[] d = bytes(destBase);
        if (s == d && srcAddress > destAddress) {
            // 前向重叠时逐字节向前拷贝
            for (long i = 0; i < bytes; i++) {
                d[(int) (destAddress + i)] = s[(int) (srcAddress + i)];
            }
            return;
        }
        System.arraycopy(s, (int) srcAddress, d, (int) destAddress, (int) bytes);
    }
}
