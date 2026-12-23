param([string]$test="XtSmoke", [switch]$app)
$ErrorActionPreference="Stop"
Set-Location $PSScriptRoot
$env:TMP=$env:TEMP="$PSScriptRoot\tmp"
$jdk=if($env:JAVA_HOME) {Join-Path $env:JAVA_HOME "bin"}else{"C:\Program Files\JetBrains\PyCharm 2025.3.5\jbr\bin"}
$null=New-Item -ItemType Directory -Path "classes/com/android/tools","tmp","home","assets" -Force
$platform=if(Test-Path ../tools/android.jar){"../tools/android.jar"}elseif($env:XT_TOOLS){Join-Path $env:XT_TOOLS 'android.jar'}else{Join-Path $env:ANDROID_HOME 'platforms/android-35/android.jar'}
$resources=if(Test-Path ../build/XTLink-1.4.apk){"../build/XTLink-1.4.apk"}else{"../build/base.apk"}
@("android_merged_manifest=../AndroidManifest.xml","android_merged_resources=../res","android_merged_assets=assets","android_resource_apk=$resources","android_custom_package=cn.xtlink.camera") | Set-Content -Encoding ascii -LiteralPath classes/com/android/tools/test_config.properties
$tests=@($test)
if($test -eq "All"){
 $tests=@('XtSmoke','WifiSmoke','AutoSmoke','CameraNetworkSmoke','FeedbackSmoke','GallerySmoke','FastWifiSmoke')
}
$src=@(foreach($name in $tests){"$name.java"})
if ($test -in 'AutoSmoke','FastWifiSmoke') {$src+=@('XtSmoke.java','WifiSmoke.java')}
if ($test -in 'WifiSmoke','FeedbackSmoke','GallerySmoke') {$src+=@('XtSmoke.java')}
$lib=if($env:XT_TEST_LIB){$env:XT_TEST_LIB}else{"$PSScriptRoot\lib"}
if ($app) {
 $appsrc = (Get-ChildItem ../src/cn/xtlink/camera/*.java).FullName
 if (Test-Path "../build/gen/cn/xtlink/camera/R.java") {
   $appsrc += (Get-ChildItem ../build/gen/cn/xtlink/camera/R.java).FullName
 }
 & "$jdk\javac.exe" -J-XX:-UsePerfData -encoding utf-8 --release 8 -Xlint:-options -d classes -classpath $platform $appsrc
 if ($LASTEXITCODE -ne 0) {exit $LASTEXITCODE}
}
& "$jdk\javac.exe" -J-XX:-UsePerfData "-J-Djava.io.tmpdir=$env:TMP" -proc:none -encoding utf-8 -source 8 -target 8 -Xlint:-options -d classes -cp "classes;$lib/*" $src
if ($LASTEXITCODE -ne 0) {exit $LASTEXITCODE}
$runtime="classes;$lib/*"
if($env:XT_NATIVE_JAR){$runtime+=";$env:XT_NATIVE_JAR"}
& "$jdk\java.exe" -XX:-UsePerfData '-Dstdout.encoding=utf-8' '-Dstderr.encoding=utf-8' --enable-native-access=ALL-UNNAMED --add-opens=java.base/java.io=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow "-Duser.home=$PSScriptRoot\home" "-Djava.io.tmpdir=$env:TMP" "-Drobolectric.dependency.dir=$lib" '-Drobolectric.offline=true' '-Drobolectric.usePreinstrumentedJars=false' '-Djava.awt.headless=true' -cp $runtime org.junit.runner.JUnitCore @tests
exit $LASTEXITCODE
