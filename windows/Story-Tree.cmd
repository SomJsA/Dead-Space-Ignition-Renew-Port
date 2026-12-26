@echo off
start "" /D "%~dp0." powershell.exe -NoProfile -STA -WindowStyle Hidden -ExecutionPolicy Bypass -File "%~dp0Start-Campaign-Navigation.ps1" -Client Xbox -StoryTree -EnableAssistant %*
