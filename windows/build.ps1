$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    $compiler=Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
    New-Item -ItemType Directory -Force build | Out-Null
    $common=@('/nologo','/codepage:65001','/optimize+','/platform:x64','/r:System.Security.dll','/r:System.Windows.Forms.dll','/r:System.Drawing.dll','App.cs','Network.cs')
    & $compiler /target:exe /main:LightLink.Tests /out:build\Tests.exe @common Tests.cs
    if($LASTEXITCODE){ throw 'Test compilation failed' }
    & .\build\Tests.exe
    if($LASTEXITCODE){ throw 'Tests failed' }
    & $compiler /target:winexe /out:build\LightLink.exe @common
    if($LASTEXITCODE){ throw 'Compilation failed' }
    Compress-Archive -Path build\LightLink.exe -DestinationPath build\LightLink-Windows-x64.zip -Force
} finally { Pop-Location }
