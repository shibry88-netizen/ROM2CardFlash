# 线刷卡刷助手 (ROM2CardFlash)

**双向转换**：线刷包 ⇄ 卡刷包，全程在手机上完成。

- **线刷 → 卡刷**：把 fastboot 线刷包（官方 / 官改）变成 TWRP、SkyHawk(SHRP) 可直接刷入的卡刷 zip；
- **卡刷 → 线刷**：把 recovery 卡刷包（含 MIUI 的 `system.new.dat.br`）重新打包成
  `images/ + flash_all.bat/sh` 的线刷包，救砖、降级、换机时用电脑 fastboot 刷。

> **下载**：[最新构建 v3.4](../../releases/latest) · **界面预览**：[`docs/screenshots/`](docs/screenshots/) · **详细说明**：[`docs/使用说明.md`](docs/使用说明.md)
>
> **v3.4**：新增**「卡刷包 → 线刷包」**——首页切一下方向，卡刷包里的
> `package_extract_file` 写入映射、`firmware-update/*.img|elf|mbn`、
> MIUI 的 `system.new.dat.br + transfer.list` 都会还原成 `images/*.img`，
> 同时生成不回锁 BL 的 `flash_all.bat` / `flash_all.sh`。
> 文件型卡刷包（`package_extract_dir`）和 `payload.bin` OTA 包会明确提示无法转换，不会白转一遍。
>
> **v3.3**：**界面整体重绘**——苹果官网那种克制的白卡 + 单一强调蓝，五个页签全部换成新样式，
> 分析 / 勾选 / 转换 / 历史 / 设置的功能一个不少。顺带修了几处：
> 中文包名生成的文件名不再变成一串下划线、解压进度不再一上来就 100%、历史记录源文件失效时点「生成」会直接提示重新选包、
> 官改包（带 `flash_all.bat`）里的 Root 修补镜像也能被识别成备选镜像了。
>
> **v3.2**：底部新增**「历史」**页——解析过的包落盘保存，点一下直接回到分区表和上次的勾选，不用重新解包。
>
> **v3.1**：刷写脚本新增只读分区兜底——`blockdev --setrw` 解锁重试，解不开就跳过该分区继续，
> 不再因为一个 `modem` 把排在后面的 `tz` / `qupfw` 一起带没。

---

## 一、它做了什么

线刷包的结构是 `flash_all.bat` + 一堆 `.img`（其中 system/vendor 通常是 Android sparse 格式）。
本工具在手机上完成：

1. 解析 `flash_all.bat` / `flash_all.sh`（含 `call :子例程` 写法），得到分区 → 镜像的映射和刷写顺序；
2. 把 sparse 镜像**流式展开成 raw**（不压缩、不重新打包文件系统，官改包里的改动原样保留）；
   若镜像以压缩形式给出（`super.img.zst`、`boot.img.gz`，解压后常常 4GB+），先**边解压边展开**，
   分区名自动还原（`super.img.zst` / `super.zst.img` → `super`）——压缩数据绝不会被原样写进分区；
   `xz` / `lz4` 手机端无法解压，会明确标记跳过并在日志里说明；
3. 生成一个**特殊布局的 zip**：
   - 镜像以 **STORE（不压缩）** 方式存放；
   - 每个镜像的数据起点按 **64KB 对齐**，数据大小按 **4KB 页对齐**（不是 64KB —— 小分区如 24KB 的 `soccp_dcd` 按 64KB 补齐会写溢出）；
   - 支持 **ZIP64**（单包可超过 4GB）；
4. 生成 `META-INF/com/google/android/update-binary`（POSIX sh 脚本）：
   - 运行时用 `dd` **按偏移直接从 zip 读取镜像写入分区**，完全不依赖 Recovery 自带的 unzip；
   - 自动处理 **A/B 槽位**（`system` → `system_a`）、**动态分区**（`/dev/block/mapper/`）；
   - 写入前检查 **镜像是否大于分区**，写入后可选 **MD5 校验**；
   - 全英文输出，避免 TWRP/SHRP 字体缺中文导致乱码。

> 为什么不用 `unzip -p ... | dd`？因为 Recovery 自带的 busybox unzip 对 ZIP64（>4GB）支持参差不齐，
> 而现代官改包 system 镜像展开后经常超过 4GB。按偏移 `dd` 是最稳的做法。

反方向（**卡刷包 → 线刷包**）做的是同一件事的逆过程：

1. 读 `META-INF/com/google/android/updater-script`，把 Edify 的几种写法还原成分区映射：
   `package_extract_file("boot.img", "/dev/block/.../by-name/boot")`、
   `package_extract_file(...) + write_raw_image("/tmp/x.img", "boot")`、
   `write_raw_image(package_extract_file("boot.img"), "boot")`；
2. 把 MIUI / 官改卡刷包的 `system.new.dat.br` + `system.transfer.list`
   **边解 brotli 边按块还原**成 `system.img`（只读 `transfer.list` 就能算出镜像大小，
   探测阶段不用解压 2GB 的 br）；乱序 / 重叠的增量包会明确拒绝，不会输出错位镜像；
3. 打包成普通 zip：`images/boot.img`、`images/xbl.elf`、`images/system.img`……
   ＋ `flash_all.bat` / `flash_all.sh` / `README.txt`，电脑上解压后直接跑脚本；
4. 脚本不回锁 BL，动态分区机型自动 `fastboot reboot fastboot` 进 fastbootd 刷逻辑分区。

---

## 二、界面（v3.3 全新重绘）

一句话：**白底、白卡、一根发丝线、一种蓝**。去掉渐变、极光和一切装饰，只留下信息本身。

页面切换是 iOS 那种轻推：新页从下方 10dp 浮上来，同时轻微放大到位、淡入 340ms；
开关、勾选、分段控件的滑块都带一点回弹。系统开了“动画缩放 0”时全部退化为直接切换。

| 线刷 → 卡刷 | 卡刷 → 线刷 | 分区 |
|---|---|---|
| ![首页](docs/screenshots/01-home.png) | ![反向首页](docs/screenshots/02-home-card.png) | ![分区](docs/screenshots/03-parts.png) |

| 任务 | 结果 | 历史 |
|---|---|---|
| ![任务](docs/screenshots/04-task.png) | ![结果](docs/screenshots/05-result.png) | ![历史](docs/screenshots/06-history.png) |

---

## 三、安装要求

- Android 7.0（API 24）及以上；
- 需要能在手机上选择文件（系统自带文件选择器，SAF），**不需要 root**；
- 安装时请允许“未知来源安装”；
- 输出位置必须是**内部存储**（ext4/f2fs）。**不要选 FAT32 格式的 SD 卡**，单文件上限 4GB，会失败。

APK 使用调试证书自签名，安装时系统会提示未知来源，属正常现象。

---

## 四、使用步骤

> **五个页签（v3.4）**：底部是 iOS 风格的标签栏，顶部的毛玻璃小标题条随滚动淡入。
>
> - **首页**：标题下面先选方向「线刷 → 卡刷 / 卡刷 → 线刷」（选包后会自动识别并切换），
>   然后是选包卡（压缩包 / 文件夹，也可以从文件管理器「用其他应用打开」直接进来）、
>   包信息卡（类型 / 状态 / 分区数 / 预计输出 / 脚本来源）、三段预设（默认 / 仅引导 / 全部），
>   底下是整宽的蓝色胶囊「分析包内容」——分析完自动变成「生成卡刷包」
> - **分区页**：顶部「全部 / 引导 / 系统 / 固件」筛选段；中间汇总条写「N 个写入 · X MB」并带「全选」；
>   下面是四个预设 chips 和白卡列表，勾选打钩、跳过项灰显并写明原因；固件分区默认不勾，
>   包里有 Root 修补镜像时列表底部会出现单选（不使用 / 用哪个替换 boot、init_boot）
> - **任务页**：166dp 的渐变圆环 + 大号百分比，四步进度（解析 / 展开 / 写入 / 校验）逐项打钩，
>   下面是实时日志；完成后标题变「卡刷包已生成」，按钮变「分享 / 完成」
> - **历史页**：解析过的包按时间倒排，每张卡带「可恢复 / 源已失效 / 当前」标签，点一下回到分区表，
>   长按删除单条，右上角可清空；最多留 20 条
> - **设置页**：刷写默认值（清 Data / recovery / MD5 / fastboot 脚本）、存储（解压缓存大小与清理、输出位置）、
>   危险选项（允许写固件分区，二次确认）、关于（版本、使用说明、GitHub）

1. **准备输入包**
   - 线刷 → 卡刷：官方线刷包（`.tgz` / `.zip`）在电脑上解压，得到含 `flash_all.bat`、`images/` 的文件夹；
   - 卡刷 → 线刷：recovery 卡刷包 zip（含 `META-INF/com/google/android/updater-script`）或解压后的文件夹；
   - 两种都可以直接选压缩包，应用会解压到自己的缓存目录（需要预留约 2 倍压缩包大小的内部存储空间）。

2. **打开应用，在首页选择输入**
   - 点选包卡片弹出菜单：**选择压缩包**（zip / tgz / tar.gz）或**选择文件夹**（解压后的目录）；
   - 也可以直接**从文件管理器 / 微信里「用其他应用打开」**这个 zip，应用会带着包名直接进来，省掉选择这一步。

3. **选择输出位置（可跳过）**
   - 不选也行：会自动存到系统**下载**目录，线刷→卡刷命名为 `原包名_cardflash.zip`，
     卡刷→线刷命名为 `原包名_fastboot.zip`；
   - 也可以手动选，文件名建议 `xxx_cardflash.zip`；
   - 输出大小 ≈ 所有镜像展开后的总大小（官改包通常 4～12GB），请确认手机剩余空间足够。

4. **到「设置」页按需打开开关**
   | 选项 | 说明 |
   |---|---|
   | 清除 Data | 勾选后会把包内 `userdata.img` 写入 userdata（等于清空数据）。不勾选则完全不碰 Data |
   | 包含 recovery | **危险**。默认不刷 recovery，避免把当前 TWRP/SHRP 覆盖掉。只有明确要刷回官方 recovery 时才勾选 |
   | 刷入后校验 MD5 | 每个分区写完读回比对 MD5，更安全但明显更慢（默认关闭） |
   | 同时生成电脑 fastboot 线刷脚本 | 默认勾选。在 zip 内 `pc_fastboot/` 目录附带 `flash_all.bat` / `flash_all.sh`，**不回锁 BL**（见第八节） |

5. **回首页点「分析包内容」**
   - 会列出每个分区的：来源文件、转换后大小、写入/跳过状态；
   - 固件类分区（bootloader / xbl / abl / modem 等）会**强制跳过**并标黄提示；
   - 包内若有 Root 管理器修补过的 boot / init_boot（如 `APatch.img`、`KernelSU.img`、`SukiSU.img`、`Magisk*.img`），
     会识别为 **[Root 修补] 备选镜像**而不是当作分区写入；列表下方出现单选框，
     可选一个替换包内原版（按镜像大小自动判断目标是 `init_boot` 还是 `boot`），不需要 Root 就选“不使用”。

6. **在「分区」页底部点「生成卡刷包」**
   - 会自动切到「任务」页：顶部渐变圆环 + 大号百分比 + 已用时间，中间四步进度，下方是实时日志；
   - 前台服务执行，通知栏同步显示进度；期间不要清理本应用；
   - 完成后弹窗顶部 **【本次设置】** 会明确写出：Data 是否保留、Recovery 是否保留、分区映射来源（刷机脚本 / 按文件名推断）、是否附带电脑线刷脚本；
   - 下方列出跳过的分区及原因。

7. **刷入**
   - 把生成的 zip 放到手机存储（内部存储根目录或 Download 均可）；
   - 重启到 **TWRP 或 SkyHawk(SHRP)**；
   - 安装(Install) → 选择该 zip → 滑动确认；
   - 等待出现 `Flash completed successfully`；
   - **保留数据升级**：不要清 Data，直接重启系统（前提是新旧 ROM 分区/加密方案一致，务必先备份）；
   - **跨大版本 / 作者要求清 Data**：在 Recovery 里手动 Format Data 后再重启。

> 如果 Recovery 里开启了 “Zip signature verification / zip 签名验证”，请先关闭，否则会因签名不匹配拒绝安装。

**刷入报错怎么办（例如 SHRP 提示“无法安装，退出代码 1”）？**

退出代码 1 表示刷机脚本主动中止，屏幕上会有一行 `FAILED: ...` 说明原因，常见三类：

| FAILED 行 | 含义 | 处理 |
|---|---|---|
| `xxx: image size N > partition size M` | 镜像比分区大（多见于官改包改了 system 大小，而设备是动态分区，Recovery 无法扩容） | 改用带 `super.img` 的包；或在电脑用附带的 `pc_fastboot/` 脚本刷（fastbootd 会自动扩容逻辑分区） |
| `dd failed on xxx (rc=N)` | 写入分区失败，日志里会附带 dd 的具体报错（权限 / 只读 / IO） | 把日志发我；常见是分区在 Recovery 下只读，需要换 TWRP/SHRP 版本 |
| `dd failed on modem` + `write error: Operation not permitted` | 该分区在内核里是**只读块设备**，`write()` 直接返回 EPERM，一个字节都没落盘（不是空间不足、不是镜像坏了） | **v3.1 起自动处理**：先 `blockdev --setrw` 清掉软件只读标记重试一次；仍然是只读就跳过这个分区、继续刷剩下的，结尾用 `WARNING: NOT written:` 列出没刷进去的分区，再用 `fastboot flash` 补 |
| `dd(in): dd: bad -87168` / 列表里出现 **负数大小** | 整包超过 2GB（例如含 3.6GB 的 super），旧版脚本用 shell 算术算 zip 偏移，32 位 busybox 溢出成负数 | **v1.6 已修复**（偏移改由 App 预计算成常量），重新生成包即可 |
| `dd: ... write error: No space left on device` | 写入超过分区容量 | v1.4 及更早版本把镜像补齐到 64KB 整数倍，遇到 24KB 这类小分区会溢出；**v1.5 起改为 4KB 页对齐 + 超长自动裁剪**，重新生成包即可 |
| `Card flash zip not found` | Recovery 传给脚本的 zip 路径不可读 | 把 zip 放到内部存储根目录重试 |
| 结果页写 **「转换完成，但缺少关键分区」**，或 `super 未写入` | 包里的系统镜像根本没进包：解码失败、文件名不认识、或 super 被拆成分卷 | **v1.7 起会红字告警并列出原因**；按提示把 super 解压成 `.img`（或合并分卷）后重新转换，不要刷这种残缺包 |
| 分析卡在 **「解压中… 8596 MB」** 半天不动 | v1.7 及更早会把整个 8GB 包解压到应用缓存，再从头读一遍，进度只有 MB 数没有总量，看起来像死机 | **v1.8 改为零解压直读**：直接打开压缩包读各条目头部，8GB 包分析通常 10 秒内完成；必须解压时也会显示 `43%（3.6 GB / 8.6 GB）：super.img` 这样的真实百分比 |

脚本会把全部输出写到 **zip 同目录的 `xxx.zip.rom2cf.log`**（Recovery 通过 sideload 安装、该目录只读时，自动改写到 `/sdcard/Download/rom2cf.log` 或 `/tmp/rom2cf.log`），同时 Recovery 的 `/tmp/recovery.log` 也会记录；两者任选一个发给我即可。

> **v1.8 修复的真实故障（8.6GB 包分析卡死）**：
>
> 界面停在 `解压中… 8596 MB`，进度条不动，用户只能强杀。原因有三层：
> 1. 分析前先把整个 8.6GB 的 zip **解压到 `/data` 的应用缓存**，再从头读一遍，等于 17GB 的无效 IO；
> 2. 解压进度只有「已解压多少 MB」，没有总量，无法判断是慢还是死；
> 3. 探测 `super.img.zst` 时要**完整解压 4GB** 才知道解压后多大（用于判断能否放进分区）。
>
> v1.8 的改法：
> - **零解压直读**：用 `ParcelFileDescriptor` + `/proc/self/fd/N` 把 SAF 的 Uri 变成可随机访问的 `ZipFile`，分析阶段只读每个条目的头部，不落盘、不占缓存。不支持 `seek` 的来源会自动回退到解压，行为不变。
> - **zstd 帧头直读大小**：zstd 每帧头里都写了 `Frame_Content_Size`，扫描帧头 + `skip` 跳过数据即可拿到 4GB 的真实大小，**不再解压一遍**；帧头没写大小时才回退完整解压。
> - **进度条说人话**：解压时显示 `43%（3.6 GB / 8.6 GB）：super.img`，分析时显示 `分析镜像 16/23：super.img.zst`。
>
> **v1.7 修复的两个问题**：
>
> 1. **zstd 解码在真机上必定失败**。之前内置的解码库依赖 `sun.misc.Unsafe`，而 Android 运行时既没有 `theUnsafe` 字段、也没有 `ARRAY_BYTE_BASE_OFFSET` 常量，类一初始化就抛 `NoSuchFieldError`。
>    后果是 `super.img.zst` 被整块跳过：8.3GB 的包只生成 382MB，界面上却写着“卡刷包已生成”。v1.7 换成纯 Java 数组访问的解码器（不碰 Unsafe），并用官方 `zstd` 压缩的样本（level 1/3/9/19、多帧、256MB 长距离重复）逐字节校验过。
> 2. **关键分区缺失不再“静默成功”**。super / boot / vbmeta 没进包时，结果页标题直接变成「转换完成，但缺少关键分区」，逐条列出原因，点“生成卡刷包”前还会弹确认；
>    结果里新增「内容: 包内镜像 X GB → 实际写入 Y MB」和「最大镜像」清单，跳过列表按文件大小排序，几 GB 的分卷不会再被几十个 0 KB 固件分区挤到看不见。
>
> **v1.6 修复的真实故障（8.3GB 包）**：日志里 `[16/23] super.zst (-616987 KB)`，随后 `[17/23] uefi` 报
> `dd: bad -87168`，前 16 个分区刷完就中断。根因不是镜像坏了，而是 **Recovery 的 busybox sh 在 32 位设备上做整数算术只有 32 位**：
> 脚本原本用 `skip=$((POFF / 4096))` 现算偏移，`POFF` 已经到 3.9GB，被算成 `-357040128`，`dd` 拿到负数直接拒绝。
> v1.6 把 `skip` / `count` / 块大小全部由 App 用 64 位整数预计算成十进制常量写进脚本，脚本只做 KB 级比较，彻底绕开溢出；
> 同时 `super.zst` 这类压缩镜像现在会自动解压（见下）。
>
> **v1.5 修复的真实故障**：分区 `soccp_dcd` 只有 24KB，旧版把镜像补齐到 64KB 再 dd，写到 24576 字节时 `No space left on device`，第 13 个分区中断（前 12 个已写入）。v1.5 改为 4KB 页对齐，并在「补齐长度 > 分区容量」时自动裁剪到分区末尾。
>
> **v1.4 修复的真实故障**：SHRP 把包以 `/sideload/package.zip`（只读 rootfs 上的软链接）交给脚本，旧版脚本直接往它旁边写日志，重定向失败后 ash 立刻中止，屏幕上只剩一句 `无法安装，退出代码 1`，**一个分区都没刷**。v1.4 改为逐个探测可写路径，任何一条日志路径不可写都不再影响刷写。

---

## 五、自己选分区（v2.1 起）

分区页的白卡列表就是「自己选分区」，勾哪个就只做哪个：

- **逐项勾选**：点任意一行切换勾选状态（左侧圆形勾选框）。没勾的分区不会进包，
  手机上该分区保持现状；顶部的「全部 / 引导 / 系统 / 固件」只改变显示，不影响勾选。
- **四个快捷预设**：

  | 预设 | 勾了什么 | 用途 |
  |---|---|---|
  | 默认 | 按安全规则自动选（系统 + 引导链，跳过固件与 recovery） | 正常刷整包 |
  | 仅引导 | `boot` / `init_boot` / `vendor_boot` / `dtbo` / `vbmeta*` | 换内核、修快充 / 相机 / 指纹这类小问题，包只有几百 MB |
  | 仅系统 | `super`（或 `system` / `vendor` 等逻辑分区） | 只换系统，不动引导 |
  | 全部 | 连 `xbl` / `abl` / `modem` 等固件分区一起 | 危险，会弹窗二次确认 |

- **生成入口在列表最下面**：整宽胶囊按钮，勾选变化时按钮上的分区数会跟着变
  （分区多的时候要滚到底，好处是勾选时不会误触）
- **刷写脚本会跟着变**：`update-binary` 里的 `COUNT` 和分区列表、`pc_fastboot/` 里的
  `flash_all.bat` / `flash_all.sh`，都是按勾选结果重新生成的。刷的时候 Recovery
  屏幕上会先打印 `Partitions to flash: N` 和具体分区名，可以当场核对。
- **勾了固件分区会警告**：`xbl` / `abl` 有防回滚计数，卡刷中途断电会变砖，
  非必要不要勾；真要刷固件建议用电脑 `fastboot`。
- **只勾小分区时不再报"缺 super"**：这是主动选择，不算关键分区缺失，但摘要会写
  「不含 system / vendor，刷完系统版本不变」，避免误以为刷完就是新版本。

> 典型场景：刷完系统后发现 100W 快充没了、相机打不开 —— 多半是 `boot` 新、
> `aop` / `devcfg` / `tz` 等固件还是旧版。用「全部」把固件一起补上，
> 或者只勾 `vendor_boot` + `dtbo` 做最小验证。

> **注意：有的固件分区在 Recovery 里根本写不进去。**
> 小米/红米对 `modem`（含 IMEI 校准数据）这类基带分区做了写保护，卡刷时 `dd` 会报
> `Operation not permitted`——这是内核层面的只读，不是工具的问题。
> v3.1 起遇到这种情况会先试着 `blockdev --setrw` 解锁重试，解不开就
> **跳过该分区继续刷剩下的**，并在结尾用 `WARNING: NOT written:` 列出来。
> 这些分区只能刷：
>
> ```
> fastboot flash modem images/modem.img
> ```
>
> 另外，**固件分区要和系统版本成套**。如果这些镜像是从官改包自带的固件目录里提的，
> 它们本来就和你刷的系统配套，重刷一遍不会有任何变化——快充之类的问题得往
> `boot`（内核/DTB）和 `super`（vendor 里的充电配置）上找。

### 解析历史（v3.2 起）

分析一次就记住了，下次不用重新选包、重新扫目录、重新解压：

- 每次「分析包内容」成功后自动落一条记录，存在应用私有目录（`files/history.bin`），
  **不上传、不联网**
- 历史页按时间倒序，每条显示包名、来源类型、包大小、写入 / 总分区数；
  **点一下直接回到分区页**，勾选和刷写选项都还原成当时的样子
- 压缩包当时解压出来的缓存目录也会一起记住。缓存还在就直接从目录读，
  8GB 的包也不用再解压一遍（卡片上会标「已缓存」）
- 最多保留 20 条，超出后自动删最早的；右上角「⋯」删单条，卡片里的「清空全部记录」清空
- 源被删掉、缓存被「清理解压缓存」清掉后，卡片会标红「源已失效」，
  仍可查看分区表，但生成前要重新选包

> 记录里只存分区表和选项（几 KB），**不存镜像本身**，不会占空间。
> 换手机、清应用数据、卸载重装都会丢，属于正常现象。

---

## 六、默认跳过的分区（安全设计）

| 类别 | 分区 | 处理 |
|---|---|---|
| 恢复模式 | `recovery` | 默认跳过（保护 TWRP/SHRP），可手动勾选包含 |
| 缓存 | `cache` | 跳过（刷它没有意义） |
| 用户数据 | `userdata` | 默认跳过（保护数据），勾选“清除 Data”才写入 |
| 固件 | `bootloader` `xbl` `xbl_config` `abl` `rpm` `tz` `hyp` `aop` `devcfg` `qupfw` `cmnlib` `keymaster` `kms` `pmic` `cpucp` `dsp` `modem` `radio` `splash` `logo` 等 | **强制跳过**（Recovery 下刷基带/引导有变砖风险） |
| 非镜像文件 | 非 `.img` / `.bin` / `.img.zst` / `.img.gz`（如 `crclist.txt`、`android_info.txt`） | 跳过 |

其余 `boot`、`system`、`vendor`、`product`、`system_ext`、`odm`、`cust`、`dtbo`、`vbmeta`、`vbmeta_system`、`vbmeta_vendor`、`init_boot`、`vendor_boot`、`super` 等都会写入。

**Root 修补镜像（官改包常见）**

很多官改线刷包除了 `images/` 之外，还带一个作者目录（如 `zhuimeng/`），里面是给不同 Root 管理器修补好的
`init_boot` / `boot`：`APatch.img`、`KernelSU.img`、`KernelSU_Next.img`、`SukiSU.img`、`ReSukiSU.img`、`magisk_patched-xxx.img` 等。
它们的文件名不是分区名，不能直接当分区刷。本工具的处理：

1. 识别：文件名含 apatch / kernelsu / ksu / sukisu / magisk / patched / root，或放在与原版不同的目录且大小与原版一致；
   再校验内容是 Android boot 镜像（`ANDROID!` 魔数），不是的话直接忽略；
2. 定目标：大小等于包内 `init_boot` → 替换 init_boot；等于 `boot` → 替换 boot；
3. 分析页列表里显示为 `[Root 修补] KernelSU → 替换 init_boot`（跳过），底部出现单选框；
4. 选中后自动重新分析，`init_boot` 那一行会变成 `← zhuimeng/KernelSU.img  写入：已替换为 KernelSU 修补版`；
5. 电脑线刷脚本同样使用替换后的镜像。

同一台设备只能用一种 Root 方案，五个都刷会互相覆盖 —— 所以只能单选。

---

## 七、保留数据升级怎么勾

| 选项 | 保留数据升级 | 清空数据全新刷入 |
|---|---|---|
| 清除 Data | **不勾** | 勾选（仅当包内有 `userdata.img`），或刷完后在 Recovery 里 Format Data |
| 包含 recovery | **不勾**（保住 TWRP/SHRP） | 不勾（除非明确要刷回官方 Recovery） |
| 刷入后校验 MD5 | 建议勾 | 建议勾 |
| 生成电脑线刷脚本 | 任意（默认勾） | 任意（默认勾） |

不勾“清除 Data”时：包内 `userdata.img` 被跳过，原线刷脚本中的 `fastboot erase userdata` **不会**执行，刷机日志只会提示 `Data was NOT wiped`。

---

## 八、电脑 fastboot 线刷脚本（不回锁 BL）

两个方向都会带一套能直接在电脑上跑的 fastboot 脚本：

- **线刷 → 卡刷**：脚本放在卡刷包的 `pc_fastboot/` 子目录里，卡刷走不通时可以直接改用电脑刷；
- **卡刷 → 线刷**：脚本就是线刷包本体（`images/` 同级），解压后直接运行。

生成的 zip 内 `pc_fastboot/` 目录（或线刷包根目录）包含：

| 文件 | 用途 |
|---|---|
| `flash_all.bat` | Windows：解压 zip 后双击运行 |
| `flash_all.sh` | Linux / macOS：`chmod +x flash_all.sh && ./flash_all.sh` |
| `README.txt` | 本次会刷写的分区清单与注意事项 |

特点：

- 刷写的分区与卡刷包**完全一致**（Data / recovery / 固件分区同样按你的勾选处理）；
- **不包含** `fastboot oem lock` / `fastboot flashing lock`，不会回锁 BL；回锁指令仅以注释形式存在并标注危险；
- 动态分区机型：先在 bootloader 刷物理分区，再 `fastboot reboot fastboot` 进入 fastbootd 刷 system/vendor 等逻辑分区；若包内有 `super.img` 则整刷 super 并跳过逻辑分区；
- 原脚本对 vbmeta 的 `--disable-verity` / `--disable-verification` 参数会保留；
- 自动把对齐补零的镜像截回真实大小后再刷（Windows 用 PowerShell，Linux/macOS 用 truncate）；
- 开头有 5 秒确认时间；任何一条 fastboot 命令失败立即停止，并提示不要回锁。

---

## 九、已知限制 / 注意事项

1. **动态分区（super）设备**：如果包里是 `system.img` / `vendor.img` 而设备是动态分区，脚本会写入 `/dev/block/mapper/system` 等逻辑分区。这要求**官改包没有改变分区大小**；如果改了，请使用带 `super.img` 的包。
   包里同时有 `super.img` 和 `system.img` / `vendor.img` 等时，v1.4 起**只整刷 super**，自动跳过被它覆盖的逻辑分区（否则会刷两遍，且顺序不对会被 super 覆盖回旧内容）。
2. **payload.bin 格式不支持**：Pixel 等官方 OTA 的 `payload.bin` 需要 payload dumper 解包，本工具会明确提示。
   反向转换同样不支持 payload OTA 包；文件型卡刷包（靠 `package_extract_dir` 释放文件、没有整分区镜像）
   也只能明确提示无法还原。
3. **A/B 设备双槽**：脚本写入**当前激活槽位**（`ro.boot.slot_suffix`）。如需两槽都刷，请在 Recovery 里切换槽位后再刷一次。
4. **vbmeta 的 disable-verity 标志**：如果原线刷脚本用了 `--disable-verity` / `disable-verification`，Recovery 刷写无法修改 vbmeta 标志位，脚本会给出提示；若因此无法开机，需要手动刷入修补过的 vbmeta。
5. **flash:raw boot 指令**：`fastboot flash:raw boot boot.img ...` 这类需要拼接内核的指令不会自动转换，请单独处理 boot 镜像（会提示）。
6. **卡刷 → 线刷的镜像还原**：MIUI 的 `system.new.dat.br` 会边解压边按块还原成 raw 镜像，
   需要约「解压后 system 大小」的临时空间；`transfer.list` 乱序或重叠的增量包会明确拒绝。
   卡刷包里如果是 elf / mbn 固件，线刷包里保留原后缀，fastboot 可直接刷。
6. **不会自动重启**：刷完请手动重启，便于先清除 Data 或检查日志。
7. **压缩包会先解压到应用缓存**：v1.8 的「零解压直读」靠 `/proc/self/fd` 重新打开文件，
   Android 11 起被 scoped storage 拦掉（`Permission denied`），会自动退回「解压到缓存再分析」——
   8GB 的包需要同等大小的内部空间。选择**解压后的文件夹**可以完全绕过这一步，也是最快的用法。
8. **刷机有风险**：请先备份（至少备份 EFS/基带等重要分区）。本工具不承担任何变砖、数据丢失责任。

---

## 十、常见问题

**Q：分析时提示“没有找到可写入的分区镜像”？**
确认选的是解压后的线刷包目录（根目录有 `flash_all.bat`，`images/` 下有 `.img`）。如果选的是 `payload.bin` 包，本工具不支持。

**Q：生成到一半失败/空间不足？**
输出位置换到内部存储根目录，清理空间后重试。输出包大小约等于所有镜像展开后的大小（不是线刷包压缩后的大小）。

**Q：TWRP 刷入时卡在开头或报 zip 错误？**
确认文件完整传输（对比文件大小）；确认输出位置不是 FAT32 SD 卡；关闭 zip 签名验证。

**Q：能用在小米/红米/一加/真我等官改包吗？**
只要是标准 fastboot 线刷结构（`flash_all.bat` + `images/*.img`）都可以。不同品牌分区名不同，脚本会按名字在 `/dev/block/by-name`、`/dev/block/bootdevice/by-name`、`/dev/block/platform/*/by-name`、`/dev/block/mapper` 逐级查找，找不到的分区会跳过并提示。

**Q：弹窗里“分区映射：未找到 flash_all 脚本，按镜像文件名推断”是什么意思？**
说明你选的包里没有 `flash_all.bat` / `flash_all.sh`（或不在根目录），工具改为按文件名推断分区（`boot.img` → boot，`system.img` → system）。对标准命名的官改包一般是正确的，但刷之前请在分析页核对一遍分区列表。

**Q：为什么要两遍读写？**
第一遍计算 CRC32/MD5 与精确大小（保证 zip 结构标准、任何工具都能读），第二遍写入。手机上会多花一些时间，换来的是最高的兼容性。

**Q：包里是 `super.img.zst`（或 `super.zst`），能转吗？**
能。v1.7 起内置**纯 Java** 的 zstd 解码（不依赖 Android 上不存在的 `sun.misc.Unsafe`）。
v1.8 起分析阶段**不再完整解压**：直接读 zstd 帧头里的 `Frame_Content_Size` 拿到 4GB 的真实大小，
8GB 包的分析通常在 10 秒内结束。转换阶段才真正解压写入 zip。注意三点：

- 手机需要 **额外 2 倍镜像大小的空闲存储**（输出 zip 里存的是解压后的 super）；
- `super` 是动态分区的容器，4GB 连续写入期间**绝对不能断电或强退**，否则需要重新线刷；
- 如果包里的 super 被拆成 `system.img` / `vendor.img` 等逻辑分区，则不需要 super，工具会自动按逻辑分区写（动态分区无法在 Recovery 里扩容，镜像大于分区会提示改用 `pc_fastboot/` 脚本）。

**Q：8GB 的包，生成出来只有 382MB？**
说明系统镜像（super）根本没进包，只打包了几百 MB 的小分区。看结果页这两行就能确认：

- `内容: 包内镜像 X GB → 实际写入 Y MB`——两个数差很多就是有问题；
- `最大镜像:`——正常情况下 `super` 应该是第一行且显示“已写入”。

常见原因与处理：

| 情况 | 现象 | 处理 |
|---|---|---|
| `super.img.zst` 解压失败 | v1.7 之前会静默跳过；v1.7 会写 `super 未写入（镜像无法读取或解压失败…）` | 升到 v1.7；仍失败就把 super 在电脑上 `zstd -d` 解成 `super.img` 再转 |
| super 被拆成分卷 | 跳过列表第一条是 `super.img.1 7.2 GB（文件名无法识别为分区镜像…）` | 电脑上按顺序 `cat super.img.1 super.img.2 > super.img` 合并后再转 |
| super 是 `.xz` / `.lz4` | `super 未写入（xz/lz4 压缩镜像，手机端无法解压…）` | 电脑上解压成 `super.img`（`xz -d` / `lz4 -d`） |
| 选错目录 | 列表里只有几十 MB 的镜像，且提示“未找到刷机脚本” | 选包含 `images/` 的上一级目录，或直接选官方 zip/tgz |

> **v1.9 起**分析结果会直接把证据摆出来：
> - 摘要行写 `⚠ 包内未使用 7.94 GB：super.img.zst 7.94 GB（镜像无法读取或解压失败…）`，名字、体积、原因一次给全；
> - 列表底部有 **「分享完整清单（排查用）」**，把每个条目的名字 / 包内大小 / 展开大小 / 是否写入 / 原因一次导出，可直接发出来；
> - 系统分区缺失时，未使用内容超过 **128 MB** 就报严重问题（以前只有 super 这一项会报）。
>
> 另外：追梦这类**一键刷机工具（`ZhuiMengFlash.exe`）** 的命令表是加密嵌在 exe 里的，读不出来；它本身就是按文件名刷分区，所以工具会照常按文件名推断，并在摘要里注明「包里自带官方工具」。

> 少于原包一半体积的卡刷包**不要刷**：boot 刷了新、super 还是旧的，开机会 AVB 校验失败或卡开机动画。

**Q：分析阶段卡住很久？**
v1.8 起分析阶段是**零解压直读**：直接打开 zip 读每个镜像的头部，8GB 包一般 10 秒内出结果。
只有两种情况会走较慢的完整解压：来源不支持随机读（个别网盘/第三方文件管理器）
或 zstd 帧头没写大小（流式压缩）。这时界面会显示真实百分比
（如 `43%（3.6 GB / 8.6 GB）：super.img`），说明在动，等着就行。
**如果数字长时间不动**：先看把手机连着充电（省电模式会限速），再确认内部存储剩余空间
大于「包大小 × 2」——空间不足时写入会变得极慢。仍然不动就截图发我。

**Q：为什么解压/转换时手机发热、耗电快？**
8GB 包要完整读一遍、解压 4GB 的 super、再写 8.6GB 的 zip，CPU 和闪存都是满负荷，
属正常。建议插着充电器、别切到其他大型应用；应用已持有唤醒锁，锁屏也会继续。

---

## 十一、构建（开发者）

项目为纯 Java + 平台 API，无 AndroidX 依赖，手工构建：

```bash
# 需要 Android SDK (platforms;android-34, build-tools;34.0.0) 与 JDK
git clone https://github.com/shibry88-netizen/ROM2CardFlash.git
cd ROM2CardFlash
export ANDROID_HOME=/opt/android-sdk
./build.sh
# 输出 build/ROM2CardFlash.apk
```

仓库内已带 `keystore/release.keystore`（自签名调试证书，口令 `android`），
保证任何人 clone 后构建出的 APK 签名一致，可以直接覆盖升级安装，不会因签名不同而提示「应用未安装」。

核心逻辑在 `app/src/main/java/com/rom2card/core/`，可在 PC 上用 JDK 直接跑测试：

| 测试 | 覆盖内容 |
|---|---|
| `tests/CoreTest.java` | 端到端：构造 sparse 线刷包 → 转换 → 校验 zip → 用 sh 模拟 Recovery 刷入假分区并校验 MD5 → 用假 fastboot 执行生成的线刷脚本 |
| `tests/ZstdTest.java` | `super.img.zst` / `super.zst.img` 解压与分区名还原、损坏压缩包必须跳过 |
| `tests/BigOffsetTest.java` | 8GB 包（super 3.6GB）的分区表：skip/count 必须是常量且 >2GB 偏移正确 |
| `tests/SmallPartTest.java` | loop 设备复现 24KB 小分区，验证不再 ENOSPC |
| `tests/SuperTest.java` | super 与逻辑分区互斥 |
| `tests/AltTest.java` | Root 修补镜像识别与替换 |
| `tests/CriticalTest.java` | 关键分区缺失检测：无 super / super 解压失败 / super 正常 / 分卷大文件 |
| `tests/ZipSourceTest.java` | 零解压直读：ZipSource 与解压后按文件读的分析/转换结果必须完全等价，输出镜像逐字节一致 |
| `tests/ParserTest.java` | flash_all 脚本解析 |
| `tests/ReadOnlyTest.java` | 只读分区兜底：loop 设备 `BLKROSET` 复现真机 EPERM → `blockdev --setrw` 后重试成功；硬锁时跳过并继续；关键分区失败仍中止 |

`libs/aircompressor-zstd.jar` 是从 [aircompressor](https://github.com/airlift/aircompressor)（Apache-2.0）裁剪并改造的**纯 Java** zstd 解码器，只保留 `zstd` 与基础类，并把原版依赖的 `sun.misc.Unsafe` 换成数组访问（Android 上没有 `theUnsafe` 字段与 `ARRAY_BYTE_BASE_OFFSET` 常量，原版在手机上必崩）。

---

## 十二、免责声明

本工具仅用于对**自己拥有**的设备进行刷机操作。刷写分区存在变砖风险，使用前请务必备份。
继续使用即表示你已理解并自行承担全部风险。
