param(
    [Parameter(Mandatory)]
    [string]$SdkRoot
)

$ErrorActionPreference = 'Stop'

function Invoke-BuildTool {
    param([string]$Tool, [string[]]$ToolArguments)
    & $Tool @ToolArguments
    if ($LASTEXITCODE -ne 0) {
        throw "$Tool exited with code $LASTEXITCODE"
    }
}

if (!$env:JAVA_HOME) {
    throw 'Set JAVA_HOME to your JDK 21 directory.'
}

$sdkTools = Join-Path $SdkRoot 'build-tools/36.0.0'
$androidJar = Join-Path $SdkRoot 'platforms/android-35/android.jar'
$source = Join-Path $PSScriptRoot 'app'
$output = Join-Path $PSScriptRoot 'build'
$classOutput = Join-Path $output 'classes'
$dexOutput = Join-Path $output 'dex'
$resources = Join-Path $output 'resources.zip'
$baseApk = Join-Path $output 'base.apk'
$alignedApk = Join-Path $output 'Field-Meter-unsigned.apk'

foreach ($directory in @($classOutput, $dexOutput)) {
    New-Item -ItemType Directory -Force -Path $directory | Out-Null
}

$aapt2 = Join-Path $sdkTools 'aapt2.exe'
Invoke-BuildTool $aapt2 @('compile', '--dir', "$source/res", '-o', $resources)
Invoke-BuildTool $aapt2 @('link', '-I', $androidJar, '--manifest', "$source/AndroidManifest.xml", '-o', $baseApk, $resources)
$javaSources = @(Get-ChildItem "$source/src" -Recurse -Filter '*.java' | Select-Object -ExpandProperty FullName)
Invoke-BuildTool "$env:JAVA_HOME/bin/javac.exe" (@('-encoding', 'UTF-8', '--release', '8', '-classpath', $androidJar, '-d', $classOutput) + $javaSources)
$classes = @(Get-ChildItem $classOutput -Recurse -Filter '*.class' | Select-Object -ExpandProperty FullName)
Invoke-BuildTool "$sdkTools/d8.bat" (@('--lib', $androidJar, '--min-api', '23', '--output', $dexOutput) + $classes)
Invoke-BuildTool "$env:JAVA_HOME/bin/jar.exe" @('uf', $baseApk, '-C', $dexOutput, 'classes.dex')
Invoke-BuildTool "$sdkTools/zipalign.exe" @('-f', '-p', '4', $baseApk, $alignedApk)
Write-Output $alignedApk
