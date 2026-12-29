# Windows · B5-W1 · 账号与排行榜 / Account and leaderboards

## 中文

完整解压到新目录，运行 HLEIG-Online.exe。两版共用已有的 Franco.marker 数据和各自原有战役档。首次使用时公网关闭。局域网联机保持独立，使用原来的房间邀请。

1. 在启动器选「账号与排行榜」→「玩家账号」。输入服主提供的完整 HTTPS 游戏地址，末尾保留 /hleig。
2. 点击「账号中心」，核对浏览器的站点地址。在「我的游戏」生成一次性配对码，五分钟内回到启动器粘贴并连接。账号密码仅在浏览器输入。Xbox 和 Godot 分别配对，每版用一个新码。
3. 从「开始战役」正常游玩。受支持的排名请求会自动提交，刷新和读取也由游戏发起。Windows 和 Android 分榜。局域网、本地双人、联机房间和剧情跳转的独立存档关闭成绩通道。
4. Godot 已配对的战役在 F7 剧情跳转时会重启游戏进程，以隔离成绩会话。离线战役保留原有的进程内跳转。退出独立跳转后，从启动器重新开始正常战役即可恢复成绩通道。
5. 在「账号安全」撤销设备，或在启动器选择「撤销本机授权」。撤销后下次受保护请求会被拒绝，历史成绩保留。如果已在网页撤销，仍可在启动器清除本机授权后用新码重新配对。

本版本用于私有联调。已验证本机账号和成绩组件，实际游戏完整结算仍待测试。回退时先退出游戏并撤销配对，备份本版资料，再从旧目录启动。

## English

Extract the complete archive into a new directory and run HLEIG-Online.exe. Both editions use your existing Franco.marker data and their own campaign saves. Online access is off by default. Local network play uses a separate room invitation.

1. Open Account and leaderboards, select Player account and enter the operator's complete HTTPS game address ending in /hleig.
2. Open Account Center, verify the site in your browser and issue a single-use code under My games. Paste the code into the launcher within five minutes. Enter your password only in the browser. Use a fresh code for each edition.
3. Choose Play campaign. Supported ranking requests submit scores, flush updates and read the board automatically. Windows and Android have separate boards. Local multiplayer, LAN rooms, online rooms and story checkpoints run with score submission disabled.
4. A paired Godot campaign restarts the game process for an F7 story jump to isolate the score session. Offline campaigns retain in-process jumps. Return to Play campaign from the launcher to resume scoring.
5. Revoke a device in Account security or choose Disconnect in the launcher. Revocation blocks the next protected request and preserves past scores. After revoking online, clear the local pairing and use a fresh code to reconnect.

This private candidate has passed local component tests. Full scoring through an actual game result awaits verification. To roll back, quit the game, disconnect the pairing, back up your profile and launch the older installation.

## 维护者 / Maintainers

Windows PowerShell 5.1 and .NET Framework 4.x x64

~~~powershell
.\windows\build-windows-launcher.ps1 -Online -Output .\out\HLEIG-Online.exe
python -B tests\verify.py "path-to-matching-program.zip"
~~~

Run the verifier before compiling, or write the executable outside the verified source tree. The source archive includes the Windows launcher, navigation scripts, changed XAM sources and test inputs. Native rebuilding requires the matching ReXGlue SDK, headers, original build flags and WinHTTP. The independent program archive already contains the linked score library. The local test requires the R3 server ZIP, Python 3.10 with Flask, argon2-cffi and email-validator, and the matching Windows native store test harness. Use an empty scratch directory. This test only talks to disposable listeners on 127.0.0.1.

~~~powershell
python -B tests\test_local.py --server .\Account-Center-R3-Server.zip --program .\candidate.zip --store .\StoreCheck.exe --scratch .\scratch
~~~

Use actual file paths for your server archive, program, and native store test harness. Keep all inputs and the scratch directory outside the source tree to preserve the source manifest. The store harness is linked from the same three native statistics objects used in the candidate DLL. It tests actual Windows HTTP exchange without launching a game. The verifier checks the archive checksum and each installed file, while the local integration test exercises the packaged launcher assembly and PowerShell child launch with temporary account settings.

联调使用本机临时账号、独立测试目录和原生成绩组件。请把三个输入和临时目录放在源码目录之外。服务端 ZIP 与 StoreCheck.exe 需使用对应版本。测试脚本会启用临时本地服务和运行原生成绩测试程序，不会启动游戏。
