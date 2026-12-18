# 死亡空间：导火索 · 重燃 / Dead Space: Ignition Reignited

**Xbox · Windows x64 · Multiplayer Test Build 3**

1. 请解压到新目录，再运行 `HLEIG-Online.exe`。两个版本都使用玩家自行准备的 `Franco.marker`，也可指定已导入的数据。联机模板档随程序提供，两版各自保存个人档案。此 Godot 测试包仅用于联机，移植版另有战役入口。
2. 选「创建局域网房间」，指定私有网卡或虚拟局域网网卡。默认 TCP 27878 被占用时，请换成空闲端口。双方选择「硬件破解 MP1」第 1 关。
3. 房主复制邀请。房客选「加入局域网房间」，选同一局域网的网卡，将完整的 `IPv4:端口 房间码` 粘到地址框。也可以手动输入地址和 12 位码。房主接受后，双方点「准备」，由房主开始。
4. 可选的附近房间功能会向所选子网广播房间码。只在可信局域网启用。房客选网卡再点「查找附近的房间」。不支持广播的虚拟网络请用手动邀请。仍须房主批准。
5. 公网默认关闭。旧内置预设升级后停用，明确设置的自定义服务器保留。可自行部署 [Server Test 1](https://github.com/SomJsA/HLEIG-Ignition-Private-Server/releases/tag/community-server-test-1)。快速匹配要求双方在同一服务器各自绑定识别码，选择兼容关卡并关闭排位。局域网不要求绑定。

**已测范围**　Windows 同一宿主的 VMnet1 上，两版交换房主，检查了加入审批和每方向 139 帧输入与棋盘一致性。快速匹配在本机服务上测试到双方进入加载。公网穿透、真实双手柄游玩及本版整局结算仍待实测。

## English

Extract into a new folder and run `HLEIG-Online.exe`. Supply your own `Franco.marker` or select previously imported data. The two editions keep separate profiles. The Godot package is for multiplayer. The Port also includes a campaign launcher.

Host a LAN room on a private or virtual LAN adapter. If TCP 27878 is busy, choose a free port. For mixed clients, select Hardware Crack MP1, level 1. The guest selects a local adapter and pastes the entire `IPv4:port room-code` invitation in the address field, or enters the address and 12-character code separately. The host accepts the guest. Both players ready up and the host starts the game.

Optional nearby discovery broadcasts the code on the selected subnet. Enable it only on a trusted LAN. Use manual invitations if a virtual network blocks broadcasts. Host approval still applies.

Internet play is off by default. This build retires old presets and preserves explicitly configured custom servers. Quick match requires both players to bind their own IDs on the same compatible self-hosted server and select a compatible, unranked level. LAN play needs no account.

Verified on one Windows host using VMnet1, with both host roles and 139 matching input and board frames each. A local server test reached loading on both clients via quick match. Internet traversal, two physical controllers and a full B3 round remain unverified.

## 联机源码 / Multiplayer source

本标签提供本次联机启动器、原有本机房间助手源文件、测试和包清单。程序包复用上一版的运行时及房间助手二进制，详见 `B3.json`。完整项目另见各自仓库的开发分支。游戏数据、第三方引擎和工具链需单独准备。

This tag contains the Windows lobby sources, the existing local peer source, tests and a program manifest. The runtime and peer binaries are carried forward from the build in `B3.json`. Any native overlay and `BUILD-INPUTS.json` describe that earlier runtime. The source bundle covers multiplayer changes. The parent project, engine, toolchain and licensed game data are separate.

On Windows with .NET Framework 4.x, rebuild the launcher from this directory using PowerShell.

```powershell
.\windows\build-windows-launcher.ps1 -Output .\out\HLEIG-Online.exe -Online
```

The switch enables manual self-hosted configuration. A fresh profile starts offline. To run the loopback contract tests, unzip the Server Test 1 source package and provide its directory containing `tests` and `hleig_private`.

```powershell
python -B .\tests\check_launcher_contract.py .\windows .\server-test-1
```
