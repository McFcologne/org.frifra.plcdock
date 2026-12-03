<#
 dll-probe: loads a 32-bit DLL and calls its exported functions as listed in probe.cfg. Every call is written to a
 log with a UTC timestamp, so a capture of the serial traffic can be matched with the call that caused it.

 Nothing has to be installed: Windows PowerShell 5.1 compiles the small C# helper inside this script. The DLL is 32-bit,
 so the script starts itself in 32-bit PowerShell. The DLL is not part of this package; see README.txt for where to get it.
 The program does not inspect the code of the DLL. Function names and arguments come only from probe.cfg.

 Run:  run.cmd            (or: powershell -ExecutionPolicy Bypass -File probe.ps1)
 Test the config without loading the DLL:  set  dry_run = 1  in probe.cfg

 probe.cfg: one setting or command per line, '#' starts a comment.
   name = value               a setting; "dll", "dll_url", "log", "pause_ms", "convention" (stdcall|cdecl) and
                              "dry_run" are used by the script, any other name can be used as ${name} in later lines
   note <text>                writes a marker line into the log
   sleep <ms>                 waits
   call <function> [args]     calls an exported function; every argument is
                                i:<number>   a 32-bit integer
                                s:<text>     a pointer to an ANSI string (no spaces)
                                r:<number>   a pointer to a 4-byte cell with this start value; its value after the call is logged.
                                             r:<number>>name also stores that value in the setting "name"
                                r:@name      the start value is the setting "name" (for example the clock read just before); r:@name>other works too
                                b:<size>     a pointer to a zeroed buffer of this many bytes (at most 1024); its content is logged as hex
                                v:<name>     the integer value of the setting "name" (for example a handle stored with r:0>handle)
   Up to 12 arguments per call. Pointer arguments to single bytes (unsigned char *) work with r: because the cell is zeroed.
 Log lines:  <UTC time> CALL <n> <function> <args>   and   <UTC time> RET <n> <function> result=<int> refs=<values>
 The log can contain passwords you put into probe.cfg. Keep it private.
#>
param([string]$Config = (Join-Path $PSScriptRoot 'probe.cfg'))
$ErrorActionPreference = 'Stop'

if ([IntPtr]::Size -ne 4) {
    $ps32 = Join-Path $env:WINDIR 'SysWOW64\WindowsPowerShell\v1.0\powershell.exe'
    if (-not (Test-Path $ps32)) { throw '32-bit PowerShell not found; the DLL is 32-bit and needs it.' }
    & $ps32 -NoProfile -ExecutionPolicy Bypass -File $PSCommandPath -Config $Config
    exit $LASTEXITCODE
}

# C# helper: one delegate type per argument count, for stdcall and cdecl.
$delegates = New-Object System.Text.StringBuilder
$switchStd = New-Object System.Text.StringBuilder
$switchCdecl = New-Object System.Text.StringBuilder
foreach ($n in 0..12) {
    $params = (0..($n - 1) | ForEach-Object { "IntPtr a$_" }) -join ', '
    $callArgs = (0..($n - 1) | ForEach-Object { "a[$_]" }) -join ', '
    if ($n -eq 0) { $params = ''; $callArgs = '' }
    [void]$delegates.AppendLine("[UnmanagedFunctionPointer(CallingConvention.StdCall)] public delegate int S$n($params);")
    [void]$delegates.AppendLine("[UnmanagedFunctionPointer(CallingConvention.Cdecl)] public delegate int C$n($params);")
    [void]$switchStd.AppendLine("case ${n}: return ((S$n)Marshal.GetDelegateForFunctionPointer(f, typeof(S$n)))($callArgs);")
    [void]$switchCdecl.AppendLine("case ${n}: return ((C$n)Marshal.GetDelegateForFunctionPointer(f, typeof(C$n)))($callArgs);")
}
$source = @"
using System;
using System.Runtime.InteropServices;
public static class Native {
    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Ansi)] public static extern IntPtr LoadLibrary(string path);
    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Ansi)] public static extern bool SetDllDirectory(string path);
    [DllImport("kernel32", CharSet = CharSet.Ansi)] public static extern IntPtr GetProcAddress(IntPtr module, string name);
$delegates
    public static int Call(IntPtr f, IntPtr[] a, bool cdecl) {
        if (cdecl) {
            switch (a.Length) {
$switchCdecl
            }
        } else {
            switch (a.Length) {
$switchStd
            }
        }
        throw new ArgumentException("too many arguments");
    }
}
"@
Add-Type -TypeDefinition $source

$vars = @{}
$lines = Get-Content -LiteralPath $Config
foreach ($raw in $lines) {
    $t = $raw.Trim()
    if ($t -eq '' -or $t.StartsWith('#') -or $t -match '^(call|note|sleep)\s' -or $t.StartsWith('[')) { continue }
    $eq = $t.IndexOf('=')
    if ($eq -gt 0) { $vars[$t.Substring(0, $eq).Trim()] = $t.Substring($eq + 1).Trim() }
}
function Expand([string]$text) {
    [regex]::Replace($text, '\$\{([^}]+)\}', { param($m) if ($vars.ContainsKey($m.Groups[1].Value)) { $vars[$m.Groups[1].Value] } else { '' } })
}
$logPath = if ($vars.log) { $vars.log } else { 'probe-calls.log' }
if (-not [System.IO.Path]::IsPathRooted($logPath)) { $logPath = Join-Path $PSScriptRoot $logPath }
$logFile = New-Object System.IO.StreamWriter($logPath, $false)
$logFile.AutoFlush = $true
# Return codes of the DLL, from the enum in easyComApi.h
$resultNames = 'eSuccess','eInvalidParameter','eDeviceAdverseResponse','eDeviceNoResponse','eDevicePasswortLock','eDeviceTypeUnknown','eWindowsSystemError','eComPortNotOpen','eComPortNotExist','eComPortCannotAccessed','eComGeneralError','eInternalError','eFB_NotExist','eFB_NoConstParameter','eTcpPortNotExist','eTcpPortNoBaudrateScanPossible','eHandleInvalid'
function ResultName($code) {
    if ($code -ge 0 -and $code -lt $resultNames.Count) { " ($($resultNames[$code]))" } else { '' }
}
function Say([string]$text) {
    $line = '{0} {1}' -f [DateTime]::UtcNow.ToString('yyyy-MM-ddTHH:mm:ss.fffZ'), $text
    Write-Host $line
    $logFile.WriteLine($line)
}

$dry = $vars.dry_run -eq '1'
$cdecl = $vars.convention -eq 'cdecl'
$pause = if ($vars.pause_ms) { [int]$vars.pause_ms } else { 300 }
$module = [IntPtr]::Zero
if (-not $dry) {
    $dllPath = if ($vars.dll) { $vars.dll } else { 'EASY_COM.dll' }
    if (-not [System.IO.Path]::IsPathRooted($dllPath)) { $dllPath = Join-Path $PSScriptRoot $dllPath }
    if (-not (Test-Path $dllPath) -and $vars.dll_url) {
        Say "NOTE downloading $($vars.dll_url)"
        $download = Join-Path $env:TEMP 'probe-dll-download'
        Invoke-WebRequest -Uri $vars.dll_url -OutFile $download
        if ($vars.dll_url -match '\.zip$') {
            $folder = Join-Path $env:TEMP 'probe-dll-extract'
            Expand-Archive -Path $download -DestinationPath $folder -Force
            $found = Get-ChildItem -Path $folder -Recurse -Filter (Split-Path $dllPath -Leaf) | Select-Object -First 1
            if (-not $found) { throw 'the archive does not contain the DLL' }
            Copy-Item $found.FullName $dllPath
        } else {
            Copy-Item $download $dllPath
        }
    }
    if (-not (Test-Path $dllPath)) { Say "ERROR DLL not found: $dllPath (see README.txt)"; exit 2 }
    [void][Native]::SetDllDirectory((Split-Path $dllPath -Parent))
    $module = [Native]::LoadLibrary($dllPath)
    if ($module -eq [IntPtr]::Zero) { Say "ERROR cannot load $dllPath (error $([Runtime.InteropServices.Marshal]::GetLastWin32Error())); is it the 32-bit DLL?"; exit 2 }
    Say "NOTE loaded $dllPath"
} else {
    Say 'NOTE dry run: the DLL is not loaded, no call is made'
}

$callNumber = 0
foreach ($raw in $lines) {
    $t = (Expand $raw.Trim())
    # "[com] call ..." / "[ethernet] call ...": the line only applies to that setting of "connection"
    if ($t -match '^\[(\w+)\]\s*(.*)$') {
        if ($vars.connection -ne $Matches[1]) { continue }
        $t = $Matches[2]
    }
    if ($t -match '^note\s+(.*)$') { Say "NOTE $($Matches[1])"; continue }
    if ($t -match '^sleep\s+(\d+)') { Start-Sleep -Milliseconds ([int]$Matches[1]); continue }
    if ($t -notmatch '^call\s+(\S+)(.*)$') { continue }
    $function = $Matches[1]
    $tokens = @($Matches[2].Trim() -split '\s+' | Where-Object { $_ -ne '' })
    $callNumber++
    $argsText = ($tokens | ForEach-Object { " $_" }) -join ''
    Say "CALL $callNumber $function$argsText"
    if ($dry) { continue }
    $values = New-Object 'System.Collections.Generic.List[IntPtr]'
    $refs = New-Object System.Collections.ArrayList
    $buffers = New-Object System.Collections.ArrayList
    $stores = @{}
    $strings = New-Object System.Collections.ArrayList
    $bad = $false
    foreach ($token in $tokens) {
        switch -Regex ($token) {
            '^i:(.*)$' { $values.Add([IntPtr][int]$Matches[1]) }
            '^s:(.*)$' { $p = [Runtime.InteropServices.Marshal]::StringToHGlobalAnsi($Matches[1]); [void]$strings.Add($p); $values.Add($p) }
            '^r:(-?\d+)(?:>(\w+))?$' {
                $p = [Runtime.InteropServices.Marshal]::AllocHGlobal(4)
                [Runtime.InteropServices.Marshal]::WriteInt32($p, [int]$Matches[1])
                if ($Matches[2]) { $stores[$refs.Count] = $Matches[2] }
                [void]$refs.Add($p); $values.Add($p)
            }
            '^r:@(\w+)(?:>(\w+))?$' {
                $start = 0
                if (-not [int]::TryParse([string]$vars[$Matches[1]], [ref]$start)) {
                    Say "RET $callNumber $function SKIPPED (no value for '$($Matches[1])', the call that sets it failed)"
                    $bad = $true
                } else {
                    $p = [Runtime.InteropServices.Marshal]::AllocHGlobal(4)
                    [Runtime.InteropServices.Marshal]::WriteInt32($p, $start)
                    if ($Matches[2]) { $stores[$refs.Count] = $Matches[2] }
                    [void]$refs.Add($p); $values.Add($p)
                }
            }
            '^b:(\d+)$' {
                $size = [Math]::Min([int]$Matches[1], 1024)
                $p = [Runtime.InteropServices.Marshal]::AllocHGlobal($size)
                [Runtime.InteropServices.Marshal]::Copy((New-Object byte[] $size), 0, $p, $size)
                [void]$buffers.Add(@($p, $size)); $values.Add($p)
            }
            '^v:(\w+)$' {
                $handle = 0
                if (-not [int]::TryParse([string]$vars[$Matches[1]], [ref]$handle) -or $handle -lt 0) {
                    # the DLL crashes on an invalid handle, so the call is skipped when the open before it failed
                    Say "RET $callNumber $function SKIPPED (no valid value for '$($Matches[1])', the call that sets it failed)"
                    $bad = $true
                } else { $values.Add([IntPtr]$handle) }
            }
            default { Say "ERROR call ${callNumber}: argument '$token' must start with i:, s:, r:, b: or v:"; $bad = $true }
        }
    }
    if (-not $bad) {
        $address = [Native]::GetProcAddress($module, $function)
        if ($address -eq [IntPtr]::Zero) {
            Say "RET $callNumber $function MISSING (not exported)"
        } else {
            try {
                $result = [Native]::Call($address, $values.ToArray(), $cdecl)
                $read = @($refs | ForEach-Object { [Runtime.InteropServices.Marshal]::ReadInt32($_) })
                foreach ($index in $stores.Keys) { $vars[$stores[$index]] = [string]$read[$index] }
                $hex = ($buffers | ForEach-Object {
                        $bytes = New-Object byte[] $_[1]
                        [Runtime.InteropServices.Marshal]::Copy($_[0], $bytes, 0, $_[1])
                        $last = $bytes.Length - 1
                        while ($last -gt 3 -and $bytes[$last] -eq 0) { $last-- }
                        (($bytes[0..$last] | ForEach-Object { $_.ToString('x2') }) -join ' ')
                    }) -join ' | '
                $line = "RET $callNumber $function result=$result$(ResultName $result) refs=$($read -join ',')"
                if ($buffers.Count -gt 0) { $line += " buffers=$hex" }
                Say $line
            } catch {
                Say "RET $callNumber $function EXCEPTION $($_.Exception.Message)"
            }
        }
    }
    foreach ($p in $refs) { [Runtime.InteropServices.Marshal]::FreeHGlobal($p) }
    foreach ($b in $buffers) { [Runtime.InteropServices.Marshal]::FreeHGlobal($b[0]) }
    foreach ($p in $strings) { [Runtime.InteropServices.Marshal]::FreeHGlobal($p) }
    Start-Sleep -Milliseconds $pause
}
Say "NOTE finished, $callNumber calls"
$logFile.Close()
