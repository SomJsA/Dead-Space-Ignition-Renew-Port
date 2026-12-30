# Dead Space Ignition Port · Xbox B5 · Windows W1 / Android v69

这里收录 R0.8 公开测试版相对 B4 新增或改动的源码，包括 Windows 启动器、Android 应用、原生模块和测试。Godot 版另附 iOS 补件。两种前端分别维护，请使用各自的 B4 基线。

## 校验与还原

1. 使用 Python 3.10 或更高版本，在解压后的 B5 目录运行 `python -B verify.py` 校验源码。若程序包保存在同一个目录，可运行 `python -B verify.py --packages <程序目录>` 核对程序哈希与压缩包结构。
2. 检出 BASELINE.json 记录的提交，找到包含 windows、native、peer 和 android 的 B4 源码根目录。
3. 执行 `python -B apply.py <B4 源码目录> <新工作目录>` 。脚本核验原件，在新目录还原源码并逐件回读。B5.json 记录程序身份和摘要。sources.sha256 只覆盖本次增量。

内含源码和必要的开源字体许可。完整构建需自行准备匹配的开发工具、SDK、原生运行时、生成的工程和已授权素材。游戏数据、存档、账号凭据、程序二进制及签名密钥都独立保存。

## Windows

使用 Windows 上的 PowerShell 7 和 .NET Framework 4.x 编译器。在还原目录执行 `.\windows\build-windows-launcher.ps1 -Online -Output .\out\HLEIG-Online.exe` 。沿用 B4 图标和联机组件。native/projects/ds_ignition 对应原生标题工程，native/xam 对应 ReXGlue 的 XAM 模块。Godot 版在 native/atlas 提供 Windows Null 渲染器变更。Xbox 版把 WindowsStoryStart.h 和 XboxHistory.h 与原生 src 文件放在一起，Android 版的两个历史相关编译单元单列在 native/android/xbox。

手柄振动默认开启。启动器独立保存振动设置，字幕、语言和账号资料可继续使用。F7 或同时按下两根摇杆可展开和收起助手。先观看剧情、抵达分支或进入小游戏，再从剧情树选择已解锁节点。跳转使用独立检查点。

## Android

Android 0.4.0-rc.2（69）使用 org.somjs.hleig.xbox360。下载包沿用 v46 的开发证书，Release 构建关闭了应用调试。使用 JDK 21、Gradle 8.12、Android SDK 35、NDK 29.0.14206865、Chaquopy 17.2.0 和 Python 3.13。按照 android-build.json 核对 arm64-v8a 运行库。XAM 模块需与此应用 ID 匹配。Xbox 版需要含剧情记录的 libmain，Godot 版另需宿主运行时、Godot 扩展和 android-paths.example.json 列出的外部构建输入。

将配置示例复制到独立目录，填入本机获准使用的资源路径。执行 `python -B build_android.py <还原目录> <配置文件> --gradle <Gradle> --jdk <JDK> --sdk <SDK> --runtime <运行库目录> --readonly-cache <缓存目录>` 。添加 --dry-run 可预检输入。构建结果为未签名 APK，签名由发布者另行处理。
