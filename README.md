# 对传 duichuan

对传（duichuan）是一个 **32 KB** 的 Android 局域网互传 App，Kotlin 原生开发，零第三方依赖。
一个页面：看本机 IP、启动接收、选内容发给对方，支持文件 / 媒体 / 文本 / 剪贴板。

它不是 LocalSend，也不是任何现有项目的分支——协议、界面、构建脚本都是单独写的，
整个 APK 比一张缩略图还小。

下载：<https://github.com/Janus-eng/lanfile/releases/latest>

## 约束

- Kotlin，Android 原生框架，**零第三方依赖**
- 不用 Jetpack Compose / Material / Glide / OkHttp / Retrofit
- 全部是 `android.app.Activity` + 传统 XML 布局 + 系统 View
- 网络只用 `java.net.ServerSocket` / `Socket`
- minSdk 30（Android 11），targetSdk 34

## 功能

| 动作 | 实现 |
|---|---|
| 显示本机 IP | `NetworkInterface` 枚举，优先 192.168 网段 |
| 文件 / 媒体 | 「文件」用 `ACTION_OPEN_DOCUMENT` 支持多选；Android 13+ 的「媒体」把图片/视频交给系统照片选择器，音频走文档选择器 |
| 文本 | `AlertDialog` 里输一段文字，作为文本条目发出 |
| 剪贴板 | 读 `ClipboardManager` 当前内容，作为文本条目发出 |
| 发送 | TCP 连对方 IP:端口，一次可发多个条目；连接前按实际读到的字节数校准大小 |
| 接收 | `ServerSocket` 监听，逐个条目存到系统 Download 目录；不够大小的条目会删掉并报错 |
| 进度 | 发送和接收时显示「已传 / 总量」与实时速度（每 150 ms 刷新） |

## 自定义协议

```
int32   魔数 0x4C465433（"LFT3"）
int32   条目数 n
重复 n 次：
  int8    类型（0=文件，1=文本）
  int32   文件名长度（UTF-8 字节数）
  bytes   文件名
  int64   文件大小
  bytes   文件内容
```

文本和剪贴板是 `类型=1` 的条目，内容是 UTF-8 文字。接收端**不落盘**，
直接显示在界面的「收到的文本」区域，点「复制文本」写进剪贴板。
文件条目照旧存进 Download。

大小必须准确（多条目没法靠 EOF 判断边界）。发送前优先用 `openFileDescriptor` 的实际大小，取不到时读流计数，不直接信任 MediaStore 查询的大小；查询不到大小的文件也能按实际字节发送。

端口默认 8080，发送端和接收端填一致即可。

## 存储

接收的文件走 `MediaStore.Downloads` 写入，落在 `/sdcard/Download/`，
不需要 `WRITE_EXTERNAL_STORAGE`（Android 10 起该方式已废弃）。

## 体积

- 无 AndroidX、无任何 AAR 依赖，DEX 里只有本项目和一个类
- release 开 R8（`minifyEnabled` + `shrinkResources`）
- 资源只有一个 layout 和一张 144px 的图标

## 构建

两条路，产物一样。

**A. 电脑上用 Gradle**

```bash
./gradlew :app:assembleRelease
# app/build/outputs/apk/release/
```

**B. 不用 Gradle，命令行直出**（本机就是这么编的）

```bash
./build.sh
# build_manual/final.apk
```

脚本依次跑：`aapt2` → `javac`(R.java) → `kotlinc` → `R8` → `zip` → `zipalign` → `apksigner`。

依赖：

- JDK 17+、`aapt2`、`zipalign`、`keytool`（Debian 的 `android-sdk-build-tools` 就带）
- `android.jar`（API 35，用来编代码）
- `build-tools/35.0.0/lib/d8.jar`（D8 和 R8 都在里面）
- `kotlinc`（Kotlin 编译器）

**踩到的坑**：Debian 自带的 `aapt2` 是 2.19（Android 9 时代），读不了 API 35 的
`android.jar`（`RES_TABLE_TYPE_TYPE entry offsets overlap`）。所以资源链接那一步
用 API 23 的 `android.jar`，编代码时仍用 API 35 的。布局和主题都是 API 21 就有的
东西，链接用老 jar 不影响产物。

## 实际体积

```
classes.dex        36 KB 左右
final.apk          32.4 KB   ← 含签名和图标，可直装（v1.5）
```

v1.0 只有单文件收发，20.5 KB；v1.1 加了媒体/文本/剪贴板；v1.4 加了传输进度和速度；v1.5 的图片/视频多选改用系统照片选择器、发送前校准实际大小、接收端校验完整性。

签名用的是 `debug.keystore`（首次运行 `build.sh` 自动生成），
正式分发请换自己的 keystore。

## License

MIT

## 已知限制

- 接收时需要 App 在前台（页面保持常亮，已设 `keepScreenOn`）。
  没有做前台 Service，因为那要多一个 `<service>` 和一个通知渠道，且需要 `POST_NOTIFICATIONS`。
- 只支持同一局域网，不做设备发现，IP 手动填。
- 传输不加密，也不做断点续传。
