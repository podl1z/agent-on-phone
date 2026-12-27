# Explicitly opt in only on a disposable Android emulator.
param([Parameter(Mandatory=$true)][ValidatePattern('^emulator-\d+$')][string]$Serial)
$ErrorActionPreference = 'Stop'
$sdk = $env:ANDROID_HOME
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$bt = Join-Path $sdk 'build-tools\35.0.0'
$jar = Join-Path $sdk 'platforms\android-36\android.jar'
$key = Join-Path $HOME '.android\debug.keystore'
if ((& $adb -s $Serial shell getprop ro.kernel.qemu).Trim() -ne '1') { throw 'Test AVD required.' }
$dir = Join-Path $PSScriptRoot '..\.local\voice-fixture'
$apk = Join-Path $dir 'fixture.apk'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
& "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 --release 8 -cp $jar -d $dir "$PSScriptRoot\voice-fixture\Script.java"
if ($LASTEXITCODE) {throw 'javac failed'}
$classes = Get-ChildItem "$dir\dev\phone\agent\fixture\voice\Script*.class"
& "$bt\d8.bat" --lib $jar --min-api 26 --output $dir $classes.FullName
if ($LASTEXITCODE) {throw 'D8 failed'}
& "$bt\aapt2.exe" link -o $apk -I $jar --manifest "$PSScriptRoot\voice-fixture\AndroidManifest.xml"
if ($LASTEXITCODE) {throw 'aapt2 failed'}
& "$env:JAVA_HOME\bin\jar.exe" uf $apk -C $dir classes.dex
if ($LASTEXITCODE) {throw 'jar failed'}
& "$bt\apksigner.bat" sign --ks $key --ks-pass pass:android --ks-key-alias androiddebugkey $apk
if ($LASTEXITCODE) {throw 'Debug signing failed'}
& $adb -s $Serial install -r $apk
if ($LASTEXITCODE) {throw 'Install failed'}
