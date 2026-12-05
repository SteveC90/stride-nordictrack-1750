# restore-stock.ps1 — reverse software changes made during the treadmill mod.
# Re-enables iFit packages (except the two disabled at baseline), resets HOME to
# stock, and reinstalls any iFit APK that has gone missing.
# Usage:  powershell -ExecutionPolicy Bypass -File restore-stock.ps1 -Ip <console-ip>
param(
  [Parameter(Mandatory = $true)][string]$Ip,
  [string]$Adb = "adb"   # adb on PATH, or pass the full path to adb.exe
)

function Adb { & $Adb @args }

Write-Host "Connecting to $Ip ..."
Adb connect "${Ip}:5555" | Out-Null

# Packages that were ALREADY disabled at baseline — leave them disabled.
$baselineDisabled = @("com.ifit.launcher","com.ifit.standalone")

# All iFit packages we might have disabled; re-enable any NOT in baseline.
$ifitPkgs = @(
  "com.ifit.mithlond","com.ifit.gandalf","com.ifit.arda",
  "com.ifit.rivendell","com.ifit.glassos_service","com.ifit.eru"
)

foreach ($p in $ifitPkgs) {
  if ($baselineDisabled -contains $p) { continue }
  Write-Host "Re-enabling $p"
  Adb shell pm enable $p 2>$null
  Adb shell pm enable --user 0 $p 2>$null
}

# Reset HOME to the stock launcher (baseline).
Write-Host "Resetting HOME to com.android.launcher3"
Adb shell cmd package set-home-activity com.android.launcher3/com.android.launcher3.Launcher 2>$null

# Reinstall any iFit APK that has gone missing.
$apkDir = Join-Path $PSScriptRoot "apks"
if (Test-Path $apkDir) {
  $installed = (Adb shell pm list packages) -join "`n"
  Get-ChildItem $apkDir -Filter *.apk | ForEach-Object {
    $pkg = $_.BaseName
    if ($installed -notmatch [regex]::Escape($pkg)) {
      Write-Host "Reinstalling missing $pkg"
      Adb install -r -d $_.FullName
    }
  }
}

# Remove our launcher's device-admin if we ever set one (safe no-op otherwise).
Adb shell dpm remove-active-admin com.treadmill.home/.AdminReceiver 2>$null

Write-Host "Done. Reboot the treadmill to let iFit re-assert itself: adb reboot"
