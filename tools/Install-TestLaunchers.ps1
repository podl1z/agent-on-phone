# Two inert launcher fixtures for PhoneTest. Only use on an isolated emulator.
param(
    [Parameter(Mandatory=$true)]
    [ValidatePattern('^emulator-\d+$')]
    [string]$Serial
)
$ErrorActionPreference = 'Stop'
if (-not $env:ANDROID_HOME) { throw 'Set ANDROID_HOME first.' }
$sdk = $env:ANDROID_HOME
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$buildTools = Join-Path $sdk 'build-tools\35.0.0'
$jar = Join-Path $sdk 'platforms\android-36\android.jar'
$key = Join-Path $HOME '.android\debug.keystore'
if (-not (Test-Path -LiteralPath $key)) { throw 'Build the debug APK first.' }
if ((& $adb -s $Serial shell getprop ro.kernel.qemu).Trim() -ne '1') { throw 'Select an emulator.' }
$destination = Join-Path $PSScriptRoot '..\.local\launchers'
New-Item -ItemType Directory -Force -Path $destination | Out-Null
foreach ($id in @('hse','delivery')) {
    $label = if ($id -eq 'hse') { 'HSE App X' } else { 'Delivery' }
    $manifest = Join-Path $destination "$id.xml"
    $apk = Join-Path $destination "$id.apk"
    $xml = @"
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="dev.phone.agent.fixture.$id" android:versionCode="1">
    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36"/>
    <application android:hasCode="false" android:label="$label">
        <activity android:name="android.app.Activity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>
    </application>
</manifest>
"@
    [System.IO.File]::WriteAllText($manifest,$xml)
    & "$buildTools\aapt2.exe" link -o $apk -I $jar --manifest $manifest
    if ($LASTEXITCODE -ne 0) { throw 'Build failed.' }
    & "$buildTools\apksigner.bat" sign --ks $key --ks-pass pass:android --ks-key-alias androiddebugkey $apk
    if ($LASTEXITCODE -ne 0) { throw 'Debug signing failed.' }
    & $adb -s $Serial install -r $apk
    if ($LASTEXITCODE -ne 0) { throw 'Install failed.' }
}
