@echo off
cd /d "%~dp0"
echo [1/3] Compiling WeLoad.exe...
"C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /target:winexe /main:WeLoadWindows.Program /out:WeLoad.exe /win32icon:app_icon.ico /r:System.dll /r:System.Core.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.Web.Extensions.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll /r:Microsoft.CSharp.dll /r:bin\Microsoft.Web.WebView2.Core.dll /r:bin\Microsoft.Web.WebView2.WinForms.dll /resource:bin\Microsoft.Web.WebView2.Core.dll,WeLoadWindows.Microsoft.Web.WebView2.Core.dll /resource:bin\Microsoft.Web.WebView2.WinForms.dll,WeLoadWindows.Microsoft.Web.WebView2.WinForms.dll /resource:bin\WebView2Loader.dll,WeLoadWindows.WebView2Loader.dll WeLoad.cs QaTests.cs Installer.cs
if %ERRORLEVEL% NEQ 0 (
    echo Failed to compile WeLoad.exe!
    exit /b 1
)

echo [2/3] Creating installer payload.zip...
powershell -NoProfile -Command "$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.IO.Compression.FileSystem; $dir=(Get-Location).Path; $zipPath=Join-Path $dir 'payload.zip'; if (Test-Path $zipPath) { Remove-Item $zipPath -Force }; $z = [System.IO.Compression.ZipFile]::Open($zipPath, 'Create'); foreach ($f in @('WeLoad.exe','app_icon.ico','app_logo.png','bin/yt-dlp.exe','bin/ffmpeg.exe','bin/Microsoft.Web.WebView2.Core.dll','bin/Microsoft.Web.WebView2.WinForms.dll','bin/WebView2Loader.dll')) { $full = Join-Path $dir ($f -replace '/','\'); if (Test-Path $full) { [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $full, $f) | Out-Null } }; $z.Dispose()"
if %ERRORLEVEL% NEQ 0 (
    echo Failed to create payload.zip!
    exit /b 1
)

echo [3/3] Compiling single-file installer WeLoad-Setup.exe...
"C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /target:winexe /main:WeLoadSetup.SetupProgram /out:WeLoad-Setup.exe /win32icon:app_icon.ico /resource:payload.zip,WeLoadSetup.payload.zip /resource:app_logo.png,WeLoadSetup.app_logo.png /resource:app_icon.ico,WeLoadSetup.app_icon.ico /r:System.dll /r:System.Core.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll /r:Microsoft.CSharp.dll Installer.cs
set BUILD_ERR=%ERRORLEVEL%
del /F /Q payload.zip >nul 2>&1

if %BUILD_ERR% EQU 0 (
    echo Build successful: WeLoad.exe and WeLoad-Setup.exe
    exit /b 0
) else (
    echo Failed to build WeLoad-Setup.exe!
    exit /b 1
)
