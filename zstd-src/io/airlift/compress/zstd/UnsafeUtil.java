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

import java.nio.Buffer;

/**
 * 原版依赖 sun.misc.Unsafe（Android 上不可用），这里改为纯 Java 数组访问实现。
 */
final class UnsafeUtil
{
    public static final ArrayUnsafe UNSAFE = new ArrayUnsafe();
    static final int ARRAY_BYTE_BASE_OFFSET = ArrayUnsafe.ARRAY_BYTE_BASE_OFFSET;

    private UnsafeUtil()
    {
    }

    public static long getAddress(Buffer buffer)
    {
        // 只用于 ByteBuffer 重载；流式路径全部走 byte[]，不涉及直接内存
        throw new UnsupportedOperationException("direct buffer access is not supported on this build");
    }
}
