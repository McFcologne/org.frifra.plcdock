@echo off
rem Starts the probe in 32-bit Windows PowerShell with the config next to this file.
"%WINDIR%\SysWOW64\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File "%~dp0probe.ps1" -Config "%~dp0probe.cfg"
pause
