"""Compile production Windows lobby sources against an unpacked server release."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("scripts", type=Path)
    parser.add_argument("server", type=Path)
    args = parser.parse_args()
    sys.path[:0] = [str(args.server.resolve()), str(args.server.resolve() / "tests")]
    from test_rooms import RoomsTest

    compiler = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    sources = ("PreviewLauncher", "FrancoData", "LeaderboardLauncher", "RoomLobbyClient",
               "RoomPeerProcess", "RoomLobby", "LanRoomOptions", "LanDiscovery")
    with tempfile.TemporaryDirectory() as work:
        exe = Path(work) / "LauncherContract.exe"
        subprocess.run([compiler, "/nologo", "/target:exe", "/main:LauncherContract",
                        "/define:HLEIG_REMOTE_LEADERBOARD", "/optimize+", "/codepage:65001",
                        "/reference:System.Windows.Forms.dll", "/reference:System.Drawing.dll",
                        "/reference:System.Web.Extensions.dll", "/reference:System.Security.dll",
                        f"/out:{exe}", Path(__file__).with_name("LauncherContract.cs"),
                        *(args.scripts / (s + ".cs") for s in sources)], check=True)
        for frontend in ("xbox", "godot"):
            case = RoomsTest()
            try:
                case.setUp()
                for idx, device in enumerate(("c", "d"), 1):
                    case.post("/v2/xam/bind", {"code_key": str(idx) * 64,
                                              "masked_code": f"{idx}23***789"}, device=device * 64)
                origin = f"http://127.0.0.1:{case.server.server_port}"
                subprocess.run([exe, origin, frontend], cwd=work, timeout=40, check=True,
                               env=dict(os.environ, HLEIG_ONLINE_SETTINGS_DIR=str(Path(work) / frontend)))
            finally:
                case.doCleanups()


if __name__ == "__main__":
    main()
