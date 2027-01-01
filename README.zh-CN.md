<div align="center">

<img src="docs/assets/logo.png" width="104" alt="XFiles logo">

# XFiles

**一款离线、开源的 Android 文件管理器，沿用 X-plore 的操作方式** —— 双栏树形浏览、
压缩包当文件夹逛、应用管理、APK/AAB/XAPK 安装、root 与 Shizuku 访问 ——
跑在最新的 Android 技术栈上，界面采用 Material 3 Expressive。

[![Release](https://img.shields.io/github/v/release/Local1stDotApp/XFiles?include_prereleases&sort=semver&label=release)](https://github.com/Local1stDotApp/XFiles/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](#构建与运行)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](#技术栈)
[![No network](https://img.shields.io/badge/network-none-success)](#权限与隐私)

[English](README.md) · 简体中文

<img src="docs/assets/demo.gif" width="300" alt="一台 OnePlus 7 Pro 上的一条完整演示：复制文件、查看已安装应用的组件和 APK 拆分包，再浏览 /data 下只有 root 才能访问的目录">

<sub>真机录制（OnePlus 7 Pro，Android 16），已加速。一条连起来：<b>文件复制</b> → <b>应用管理</b>（应用的组件与 APK 拆分包）→ <b>Root</b>（真实文件系统，<code>/data</code> 一览无余）。</sub>

</div>

---

## 缘起

- 过去半年 **X-plore 在 [Waydroid](https://waydro.id) 上用不了了**，得找个替代品。
- **现在是 LLM 时代** —— 工具不趁手，那就自己写一个。
- **能动 root 的软件，就该开源、彻底离线、什么都不收集。**
  XFiles 没有 `INTERNET` 权限，也没有任何统计埋点。

## 下载

到 [**Releases**](https://github.com/Local1stDotApp/XFiles/releases) 拿 APK：

- **`vX.Y`** —— 稳定版，每次手动提升 `versionName` 时发布。
- **`nightly`** —— 一个滚动更新的预发布，`main` 每次推送都会刷新它。

需要 **Android 8.0（API 26）** 及以上。首次启动请授予"所有文件访问权限"
（App 会直接跳转到系统设置页）。也可以[自己编译](#构建与运行)。

**其他版本。** 本应用可以[通过伴侣 App](#存储与网络位置) 访问网络位置。
[iPhone 和 iPad 版 XFiles](https://apps.apple.com/app/id6796674895)（免费下载，含 App 内购买）和
[Android 版 XFiles Pro](https://play.google.com/store/apps/details?id=app.local1st.files.pro)（免费，实验版）是另外两款 App，
内置了 SFTP、SMB、WebDAV 和网盘支持。它们和本项目不同，不开源。
详见 [xfiles.local1st.app](https://xfiles.local1st.app)。

## 功能

### 双栏树形浏览

X-plore 的招牌：两栏互不干扰 —— 宽屏左右并排，手机上是可滑动切换的分页。
文件夹**原地展开**成树，显示子项数量，并沿当前聚焦文件夹的分支绘制缩进引导线；
每一栏各自有一个悬浮的面包屑胶囊。手机顶部还会一直显示隐藏栏的目标目录，点一下就能切换过去。

压缩包在树里跟普通文件夹没两样 —— 面包屑会直接钻进 `project.zip` 里去。

### 树内缩略图与应用图标

图片和视频首帧就地渲染。视频帧只按缩略图尺寸抽取一次并落盘缓存，重启后立即可见；
加载过程中会先显示图标占位，视频还会叠一个播放角标。`.apk` 和拆分包（`.apks` /
`.apkm` / `.xapk`）直接显示包内应用的真实图标（同样落盘缓存），`Android/data`
下的应用目录也会带上对应应用的图标。

### 文件操作

通过右侧边缘的勾选圈多选。**另一栏就是复制、移动、压缩和解压的目的地**：
先在另一栏打开目标目录，再回来源栏直接执行。长按菜单也是如此。

在内置存储、SD 卡和 U 盘上删除文件会先移入**回收站**，随时可以还原；清空回收站，
或在 Root、网络位置下删除，则会彻底移除。此外还支持重命名、新建文件夹和新建文本文件。

这些都跑在后台引擎上，带进度（Expressive 的波浪进度条）、可取消，冲突时可选
跳过 / 覆盖 / 两个都留。耗时的复制、移动、压缩和解压在 App 退到后台后会由**前台服务**
继续执行，常驻通知里带取消按钮并持有 wake lock，空闲时服务自行停止。

### 平板、鼠标与键盘

两栏并排时，长按会在那一行旁边弹出菜单；手指不松开继续移动，就能把它拖到另一栏。鼠标右键在指针处弹出菜单
（窗口多窄都一样），按住一动就开始拖。

放到某个文件夹的行上，就进那个文件夹；放到其他位置，进那一栏当前打开的文件夹，指针旁的标签会写明是哪个。
拖动是复制，按住 **Shift** 是移动；拖的那行如果在选中项里，会带上全部选中项。

打开的文件显示在另一栏上，原来那棵树仍然看得到。窗口宽度达到约 1200dp 时，文件会单独占第三列，两棵树都不会被盖住。

在平板上（Android 12L+）、分屏时或桌面模式下，文件长按或右键菜单里的「在新窗口中打开」会让文本、PDF、图片或视频单独占一个窗口，位置和大小由系统管理。

| 按键 | |
|---|---|
| Ctrl + 单击 | 选中或取消选中一行 |
| Shift + 单击 | 连续选到这一行（Ctrl + Shift + 单击则保留原有选择） |
| Ctrl + A | 全选当前文件夹 |
| Delete、F2 | 删除选中项、重命名选中的文件 |
| Esc | 返回：取消选择，关闭菜单、文件或页面 |

### 详情：大小、元数据与校验和

长按菜单里的**详情**会统计文件夹：总大小，以及各层加起来有多少文件和文件夹，数字边算边涨。
统计时同时读取几个文件夹：本机存储会一直算到底；网络位置满 10 秒先停下来，要不要继续由你决定 ——
只是看一眼详情，不会变成把整台服务器翻一遍。

图片、视频和音乐的详情还会列出文件自带的信息。照片：尺寸、色彩空间、拍摄时间和地点（点一下在地图应用里
打开）、相机与镜头、曝光、焦距、闪光灯、白平衡；视频：时长、帧率、编码、HDR、码率，以及音轨和字幕的语言；
音乐：标签（老的 GBK、Shift_JIS 标签会按设备语言识别）、码率和采样率。获取这些信息只需读取文件的一小部分，
在网络位置上也很快。

对任何文件，在这里点一下就能算出 **MD5、SHA-1 和 SHA-256**：可以复制，也可以把下载页上给的
校验和粘贴进来（SHA-512 也行），直接看是否一致。

### 存储与网络位置

系统已挂载的 USB OTG（U 盘、移动硬盘、读卡器）会作为栏根出现在内置存储和 SD 卡旁边，
插拔后自动更新。Android 8–10 上，对 SD 卡、USB 等第二存储卷的写入通过一次性的 SAF 授权自动完成。

**添加位置**（每栏底部或设置页）可以把其他应用提供的文档树变成栏根 —— RSAF（rclone）、
CIFS Documents Provider、Nextcloud，或任何 `DocumentsProvider`。复制和移动走系统 IPC；
XFiles 仍然没有 `INTERNET` 权限，联网的是对方应用。如果选中的是本机已有的存储路径，
会改成收藏，避免出现重复的根。逐步说明：
[把网络位置加进 XFiles](https://xfiles.local1st.app/zh/add-location)
（[文稿](docs/add-location.zh-CN.md)）。

### 压缩包当文件夹

只读浏览，一遍解压：zip 及其同类（jar、apk、zipx、分包 APK）、7z、rar、iso、cpio、ar/deb，
压缩或未压缩的 tar（gz、bz2、xz、zst、lz4、lz、lzma、Z），以及这些格式的单文件压缩包。
全部由原生库读取；zip 条目支持存储、deflate、Deflate64、bzip2、LZMA、XZ、zstd、PPMd，
以及 PKZIP 早期的 shrink、implode。不支持加密条目。F-Droid 版打不开 RAR 1.x
（上世纪 90 年代中期）做的压缩包，见 [docs/fdroid.md](docs/fdroid.md)。
能装的东西在树里点一下就能装 —— 见下文。

### 高性能 zip

打包时用所有 CPU 核心并行压缩条目；已压缩过的媒体文件直接 STORE，从源文件直接写进 zip，
不经过任何临时文件。解压时只解析一次中央目录，然后每个 worker 一个原生条目流，从共享队列里取活，
各自按偏移读自己的条目。每个条目都校验 CRC。已防 Zip-Slip；打包时临时空间不够会自动退回单线程流式处理。

### 应用管理

已安装和系统应用分成两大类，带真实图标、版本号/包名标签和详细信息。
支持安装、启动、卸载，或者把 APK 复制出来当文件分享。

展开一个应用，属于它的东西就都在这儿了：一个 **Components** 节点，
按 activity / provider / receiver / service 分好类；外加 `base.apk` 和每个
`split_config.*` APK —— 每个都能继续展开，毕竟 APK 本来就是个 zip。

再往下点开某一类，每个组件都会显示类名和它在 manifest 里的真实状态 ——
`exported` / `not exported`、`enabled` / `disabled`。
可以启动 activity、创建快捷方式，系统允许的话还能启用/禁用组件。

### 软件包安装器

APK 点一下就能装 —— 长得像 APK 的也一样：拆分包（`.apks` / `.apkm` / `.xapk`，
XAPK 附带的 **OBB** 扩展文件会放到游戏期望的位置），甚至原始的 **`.aab`**。
App 自己转换 bundle，直接写进安装会话：只取适合本机的模块、原生库和纹理，保留全部语言，
并用自己生成的密钥签名。150 MB 的 bundle 大约两秒 —— 不需要电脑，也不需要 Play 商店。
安装跑在前台服务里，装到一半退出 App 也不会断。

### Root 与 Shizuku

默认打开。存储根列表里会有一个 **Root**（`/`）入口 —— 设置里关掉「Root 访问」即可隐藏。
旁边还有个独立的「只读」开关（同样默认打开），会挡掉所有需要特权的写操作，
让你能进去看，但没法把系统搞坏。

背后有两种可互换的通道，设置里可以自选（也可以留在自动）：

- **`su`** —— 有 root 的设备上的完整超级用户身份。`/data` 展开后是 `adb`、`anr`、
  `app`、`app-private`、`dalvik-cache` —— 这些目录普通应用连列出来都做不到 ——
  在 `/data`、`/system` 等目录下 list/read/write/mkdir/rename/delete。
- **[Shizuku](https://shizuku.rikka.app/)** —— 不需要 root：XFiles 绑定一个以
  shell（ADB）权限运行的 Shizuku 用户服务，拿到的是真实的文件描述符。设置页会一步步引导安装和授权。
  没有 `su` 时，Shizuku 仍然可以列出 `/`，并进入 adb shell 能看见的地方
  （`/system`、`/proc`、`/storage`、`Android/data`），而 `/data` 和 `/data/data`
  仍需超级用户权限才能进入。

只要有通道可用，普通文件访问被拒的地方它就会悄悄顶上 —— 最典型的是
**`Android/data`** 和 **`Android/obb`**，打开跟普通文件夹没两样。
缩略图、查看器、甚至视频播放在特权路径上都照常工作。
Android 11 上 Shizuku 不一定读得了这两个目录，XFiles 还可以通过系统的文件夹选择器
授权打开，不需要 Shizuku 或 root。

### 查看器

内置 **PDF 查看器**（长按可选字、复制；Android 15+，以及系统更新较新的 Android 12–14）、**图片查看器**（左右翻页 + 双指缩放）、按需分页的**十六进制查看器**、
**音频播放器**、支持大文件按需分段加载编辑的**文本查看与编辑器**（含撤销/重做、自动换行与 GBK
编码识别），以及支持**逐帧精确定位**的**视频播放器**（Media3/ExoPlayer）。

每个查看器的**更多**菜单里都可以用其他应用打开、看详情或删除（有回收站的地方都能撤销）。
删掉一张图片、一个视频或一首歌，会接着切到文件夹里的下一个。

在视频播放器里，点一下时间读数就会变成帧计数器 —— 当前帧、总帧数和真实帧率 —— 然后可以 ±1 帧步进；
在画面上滑动可按时间或按帧拖动并实时预览；那张紧凑的控制卡片可以随时拖走；也能全屏沉浸播放。

### 搜索

流式实时递归搜索，支持 `*` / `?` 通配符。会钻进压缩包和网络文件夹里找，点结果会跳到树中对应位置并高亮显示。
搜得久时每 10 秒停一下，问你继续搜还是搜完为止。可从当前文件夹切到「所有存储」，搜遍每个存储卷；
Android 11+ 上直接读系统的文件索引，不必逐个文件夹遍历，几乎即时出结果。

### 用其他应用打开

文件菜单里的「打开方式…」会列出能打开它的应用，XFiles 有对应的查看器时也在其中。勾选「始终用所选应用打开
… 文件」再选应用，以后点这种扩展名的文件就直接用它打开：比如 `.mkv` 用你的播放器，`.mp4` 仍用 XFiles。
想改回来，在设置的「已记住的打开方式」里删除，或用同样的方法选 XFiles。

### 从其他应用打开

默认关闭，XFiles 不会抢任何默认打开方式。设置里有五个按需开启的开关，分别把
XFiles 注册进系统的**压缩包**、**图片**、**视频**、**PDF** 和**文本文件**打开方式列表 —— 开了之后，
在别的应用里「用 XFiles 打开」，压缩包直接进树形浏览，其余文件直接进对应查看器。

### 从其他应用保存

系统分享面板里有 XFiles。在任意应用里把文件、链接或文字分享给它，在目录树里打开想存的文件夹，
点**保存到 …** 即可。链接和文字会存成 `.txt` 文件。

### Material 3 Expressive

`MaterialExpressiveTheme` + expressive 动效、动态取色（Android 12+）、
浅色/深色/跟随系统、悬浮底栏、`LoadingIndicator` / `LinearWavyProgressIndicator`，
以及 Activity 级预测性返回动画（`Navigation 3`）。真正的边到边：没有顶部 app bar ——
内容从状态栏底下滚过去，上面盖一层渐进式模糊（Android 13 以前是渐变蒙版），只留悬浮的面包屑胶囊。设置页还提供显示隐藏文件、
文件夹优先、排序字段和升降序等偏好项。

### 18 种语言

界面跟随系统语言：英语之外还有简体中文、繁体中文、阿拉伯语、荷兰语、法语、德语、
印地语、印尼语、意大利语、日语、韩语、波兰语、葡萄牙语（巴西）、俄语、西班牙语、
土耳其语和越南语。

## 权限与隐私

没有网络权限，没有埋点，没有账号，没有广告。App 声明的每一个权限及其用途：

| 权限 | 用途 |
|---|---|
| `MANAGE_EXTERNAL_STORAGE` | 浏览和修改整个共享存储 —— X-plore 这类管理器的立身之本 |
| `READ_EXTERNAL_STORAGE`（≤ API 32） | 老版本 Android 上的读取路径 |
| `WRITE_EXTERNAL_STORAGE`（≤ API 29） | 老版本 Android 上的写入路径 |
| `QUERY_ALL_PACKAGES` | 应用管理要列出已安装的应用 |
| `REQUEST_DELETE_PACKAGES` | 在应用管理里卸载 |
| `REQUEST_INSTALL_PACKAGES` | 软件包安装器：APK、拆分包（`.apks`/`.apkm`/`.xapk`）、AAB |
| `POST_NOTIFICATIONS` | 长任务的进度通知 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC` | 退到后台后让复制/移动或安装继续跑 |
| `WAKE_LOCK` | 任务进行中别休眠 |
| **`INTERNET`** | **没有申请。** App 根本没法访问网络 |

最后一行是操作系统层面的强制约束，不是口头承诺 —— 你可以自己去看
[`app-common/src/main/AndroidManifest.xml`](app-common/src/main/AndroidManifest.xml)（上面这些权限都在这里声明）
和 [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml)（就算依赖库带进来，`INTERNET` 和 `ACCESS_NETWORK_STATE` 也会在这里被去掉），
或者对 APK 跑一下 `aapt dump permissions` 验证。

## 技术栈

| 层 | 选型 |
|---|---|
| 语言 / UI | Kotlin、Jetpack Compose（BOM 2026.12.00）、material3 1.5.0（Expressive API）、Navigation 3（预测性返回） |
| 构建 | AGP 9.5.2（内置 Kotlin，不用 KGP）、Gradle 9.9.2、compileSdk 37.2 / target 37 / min 26、Baseline Profile（`:baselineprofile` + `ProfileInstaller`） |
| 架构 | MVVM + StateFlow，手写 DI 组合根（`di/Graph`）；核心库（`:app-common`）+ 应用模块（`:app`） |
| 持久化 | DataStore Preferences |
| 媒体 / 图片 | Coil 3（GIF，自定义 fetcher：应用图标、APK/拆分包图标、落盘缓存的视频缩略图）、Media3 ExoPlayer |
| 压缩包 | libxfarchive（`app-common/src/main/cpp`，NDK）：libarchive 3.8 的只读子集，配 zstd、liblzma、bzip2、lz4 解码器，加上我们自己的随机访问 zip 读取器；写 zip 用系统 zlib。RAR 1.x 的压缩包用 junrar（`full` 变体） |
| 特权访问 | Shizuku 13.1.5（用户服务、真实文件描述符）· `su` shell |
| 软件包安装 | PackageInstaller 会话 · 自写的 app bundle 转换器（protobuf 资源转二进制、APK 签名方案 v2），以 aapt2 和 bundletool 1.18.3 为对照做测试 |

## 项目结构

```
app-common/src/main/java/app/local1st/files/
├── core/
│   ├── aab/       app bundle → APK：模块与设备匹配、resources.arsc 与二进制 XML、APK 签名
│   ├── fs/        XEntry 模型、XId id 方案、XFileSystem + FsRegistry、
│   │   │          Local/Archive/Apps/Root/Saf/Trash 文件系统、存储根、旧版 SAF 写入
│   │   └── priv/  特权通道 —— su shell 与 Shizuku 用户服务（真实文件描述符）
│   ├── ops/       OperationEngine（复制/移动/删除/压缩 + 冲突处理）、OpsService
│   ├── search/    递归 SearchEngine
│   ├── prefs/     DataStore 设置
│   ├── thumb/     Coil fetcher：应用与 APK/拆分包图标、落盘缓存的视频缩略图
│   └── util/      格式化、mime/类别映射、intent；软件包安装 ——
│                  PackageInstaller 会话、AAB、XAPK/OBB、自签名证书
├── di/            Graph（组合根）+ GraphInit 装配
└── ui/
    ├── browser/   PaneController（树状态机）、PaneView、EntryRow、FolderMotion
    ├── components/ 共享 Compose 组件（tooltip、预测性返回）
    ├── main/      MainViewModel、MainScreen（双栏 + 悬浮工具栏）、PermissionGate
    ├── dialogs/   重命名/新建文件夹/新建文件/删除/压缩/详情、操作进度 + 冲突
    ├── viewer/    PDF / 图片 / 文本 / 十六进制查看器、音频播放器、逐帧视频播放器
    ├── window/    单文件独立窗口
    ├── search/    搜索浮层
    ├── settings/  设置页
    ├── appinfo/   应用详情浮层
    └── theme/     MaterialExpressiveTheme 配置

app-common/src/main/cpp/    libxfarchive：CMake 工程、JNI、zip 读取器；third_party/ 放内置的
                            libarchive、zstd、xz、bzip2、lz4 源码（见其中的 README）
app-common/src/full/        RarArchives：RAR 1.x 的压缩包交给 junrar：full 变体（GitHub、Play）
app-common/src/fdroid/      RarArchives：没有兜底：fdroid 变体（docs/fdroid.md）
app/                        应用模块：变体、签名配置，以及去掉 INTERNET 和 ACCESS_NETWORK_STATE 的 manifest
baselineprofile/            Baseline Profile 生成模块（:baselineprofile），用于 AOT 预编译
```

条目 id 是类 URI 的字符串：`file:///abs/path`、
`zip:///abs/archive.zip!/inner/path`、`apps://package.name`、`root:///abs/path`、
`saf://{locationId}/…`、`trash://{volumeId}/…`。

## 构建与运行

```bash
./gradlew :app:assembleFullDebug
adb install -r app/build/outputs/apk/full/debug/app-full-debug.apk
```

需要 JDK 17+ 和装了 platform 37 的 Android SDK。第一次构建会往 SDK 里装 NDK 29.0.14206865
和 CMake 3.31.6，用来编原生压缩库；JVM 单元测试会把同一个库编成电脑端版本，需要 C 编译器。
首次启动请授予"所有文件访问权限"（App 会直接跳到系统设置页）。

GitHub Releases 和 Google Play 发的是 `full` 变体。F-Droid 构建的是 `fdroid`
（`:app:assembleFdroidDebug`）：同一个应用，只是不带 junrar，所以读不了 RAR 1.x 做的压缩包
（[原因](docs/fdroid.md)）。

## 发布

GitHub Actions 工作流（[`.github/workflows/release.yml`](.github/workflows/release.yml)）
在每次推送到 `main` 时，用 GitHub 托管的 Ubuntu runner 构建签名 APK：

- `versionName` 和 `versionCode` 都写在 `version.properties` 里。只要 `versionName` 没变，
  每次推送就只刷新那个滚动的 **`nightly`** 预发布，它的 `versionCode` 是这个数加上自上个
  正式版以来的提交数。
- 要切新的稳定版 `vX.Y`：提升 `versionName`，并在同一个提交里把 `versionCode` 调到比
  nightly 的构建号更大（更小的话 CI 会拒绝）。之后构建这个 tag 得到的就是这个
  `versionCode`，F-Droid 正是靠它发现新版本。
- 签名密钥和口令来自仓库 secrets：`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、
  `KEY_ALIAS`、`KEY_PASSWORD`。

## 许可证

[GPL-3.0-only](LICENSE)。一个能被交到 root 手里的文件管理器，
理应用一个能让后续所有副本都保持开放的许可证 —— 你要是发布改过的 XFiles，请连源码一起发。

---

*这是一个受 X-plore File Manager 启发的学习/仿写项目，不含原作的任何代码或素材。*
