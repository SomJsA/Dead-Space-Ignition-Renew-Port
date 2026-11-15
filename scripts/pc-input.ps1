# Experimental only: this posts Win32 messages to the ReXGlue window. It is not
# the deterministic background-input path and has not been proven to drive the
# SDL input backend while the window is unfocused.
param(
  [Parameter(Mandatory=$true)][ValidateSet('Space','Return','X','A','D','W','S','Up','Down','Left','Right','Escape')]
  [string]$Key,
  [int]$ProcessId = 0,
  [int]$HoldMilliseconds = 60,
  [int]$Repeat = 1,
  [int]$RepeatDelayMilliseconds = 80
)
$ErrorActionPreference = 'Stop'

if (-not ('HleigWin32Input' -as [type])) {
  Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class HleigWin32Input {
  [DllImport("user32.dll", SetLastError=true)] public static extern bool PostMessage(IntPtr hWnd, uint msg, UIntPtr wParam, IntPtr lParam);
  public const uint WM_KEYDOWN = 0x0100;
  public const uint WM_KEYUP = 0x0101;
}
'@
}

function Get-VirtualKey([string]$name) {
  switch ($name) {
    'Space' { return 0x20 }
    'Return' { return 0x0D }
    'X' { return 0x58 }
    'A' { return 0x41 }
    'D' { return 0x44 }
    'W' { return 0x57 }
    'S' { return 0x53 }
    'Up' { return 0x26 }
    'Down' { return 0x28 }
    'Left' { return 0x25 }
    'Right' { return 0x27 }
    'Escape' { return 0x1B }
  }
}

if ($ProcessId -gt 0) {
  $proc = Get-Process -Id $ProcessId
} else {
  $proc = Get-Process ds_ignition | Select-Object -Last 1
}
if (-not $proc) { throw 'ds_ignition process not found' }
$handle = $proc.MainWindowHandle
if ($handle -eq [IntPtr]::Zero) { throw "Process $($proc.Id) has no main window handle yet" }
$vk = [UIntPtr]::new([uint64](Get-VirtualKey $Key))

for ($i=0; $i -lt $Repeat; $i++) {
  [HleigWin32Input]::PostMessage($handle, [HleigWin32Input]::WM_KEYDOWN, $vk, [IntPtr]::new(1)) | Out-Null
  Start-Sleep -Milliseconds $HoldMilliseconds
  [HleigWin32Input]::PostMessage($handle, [HleigWin32Input]::WM_KEYUP, $vk, [IntPtr]::new(0xC0000001)) | Out-Null
  if ($i + 1 -lt $Repeat) { Start-Sleep -Milliseconds $RepeatDelayMilliseconds }
}
Write-Output "sent=$Key process=$($proc.Id) hwnd=$handle repeat=$Repeat"
