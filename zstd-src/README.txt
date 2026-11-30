aircompressor 0.27 的 zstd 解码器（Apache-2.0），做了两处改造以便在 Android 上运行：

1. 新增 ArrayUnsafe.java：用普通 byte[] 访问替代 sun.misc.Unsafe；
2. 重写 UnsafeUtil.java：不再反射 theUnsafe，ARRAY_BYTE_BASE_OFFSET 定为 0。

另外去掉了 hadoop / lz4 / snappy / bzip2 / lzo / gzip / deflate 包，只保留 zstd 与基础类。

重新编译（JDK 8+）：
  javac -encoding UTF-8 -source 8 -target 8 -d out $(find io -name '*.java')
  jar cf ../libs/aircompressor-zstd.jar -C out .
