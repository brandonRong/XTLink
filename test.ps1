$ErrorActionPreference="Stop"
Set-Location -LiteralPath $PSScriptRoot
$bin=if($env:JAVA_HOME){Join-Path $env:JAVA_HOME "bin"}else{'C:\Program Files\JetBrains\PyCharm 2025.3.5\jbr\bin'}
$src="src/cn/xtlink/camera"
New-Item -ItemType Directory -Force testclasses | Out-Null
& "$bin\javac.exe" -encoding UTF-8 --release 8 -Xlint:-options -d testclasses "$src/Camera.java" "$src/Photo.java" "$src/FujiWifi.java" "$src/CheckedPhoto.java" tests/FujiWifiTest.java tests/PhotoFileTest.java
if($LASTEXITCODE){throw "compile"}
foreach ($test in "PhotoFileTest","FujiWifiTest") {
  & "$bin\java.exe" -Xmx32m -cp testclasses "cn.xtlink.camera.$test"
  if($LASTEXITCODE){throw $test}
}
