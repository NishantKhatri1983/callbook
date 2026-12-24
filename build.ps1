param([switch]$TestBuild, [string]$SigningDirectory=$PSScriptRoot)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$sdk=if ($env:ANDROID_HOME){$env:ANDROID_HOME}elseif ($env:ANDROID_SDK_ROOT){$env:ANDROID_SDK_ROOT}else{throw "Set ANDROID_HOME to the Android SDK directory."}
$b="$sdk\build-tools\36.0.0"
$lib="$sdk\platforms\android-36\android.jar"
$env:JAVA_HOME=Split-Path (Split-Path (Get-Command javac).Source)
function Invoke-BuildStep { $exe,$rest=$args[0],$args[1..($args.Length-1)]; & $exe @rest; if ($LASTEXITCODE) {throw "$exe failed"} }
$dir=if($TestBuild){'out\qa'}else{'out\release'}
New-Item -ItemType Directory -Force "$dir\classes","$dir\gen","$dir\dex" | Out-Null
$manifest=Get-Content -Raw AndroidManifest.xml
if($TestBuild){$manifest=$manifest.Replace('<application ','<application android:debuggable="true" ').Replace('</manifest>','<instrumentation android:name=".Check" android:targetPackage="local.teamsnote"/></manifest>')}
[IO.File]::WriteAllText("$PSScriptRoot\$dir\AndroidManifest.xml",$manifest)
Invoke-BuildStep "$b\aapt2.exe" compile --dir res -o "$dir\resources.zip"
Invoke-BuildStep "$b\aapt2.exe" link -I $lib --manifest "$dir\AndroidManifest.xml" --java "$dir\gen" -o "$dir\base.apk" "$dir\resources.zip"
$files=@((Get-ChildItem src,"$dir\gen" -Recurse -Filter *.java).FullName)
if($TestBuild){$files+=(Get-ChildItem tests -Filter *.java).FullName}
Invoke-BuildStep javac -J-Xmx90m -encoding UTF-8 --release 11 -classpath $lib -d "$dir\classes" @files
Invoke-BuildStep jar cf "$dir\app.jar" -C "$dir\classes" .
Invoke-BuildStep java -Xmx112m '-XX:ActiveProcessorCount=2' -cp "$b\lib\d8.jar" com.android.tools.r8.D8 --min-api 33 --lib $lib --output "$dir\dex" "$dir\app.jar"
Invoke-BuildStep jar uf "$dir\base.apk" activate.sh -C "$dir\dex" classes.dex
Invoke-BuildStep "$b\zipalign.exe" -f -p 4 "$dir\base.apk" "$dir\aligned.apk"
$key=Join-Path $SigningDirectory 'callbook.p12'
$passwordFile=Join-Path $SigningDirectory 'sign.pass'
if (!(Test-Path -LiteralPath $key)) {
  if ($SigningDirectory -ne $PSScriptRoot -or (Test-Path -LiteralPath $passwordFile)) {
    throw 'Missing signing key. Check the signing directory.'
  }
  $pw=[guid]::NewGuid().ToString('N')
  [IO.File]::WriteAllText("$PSScriptRoot\sign.pass",$pw)
  Invoke-BuildStep keytool -genkeypair -keystore callbook.p12 '-storepass:file' sign.pass -alias callbook -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Callbook Local'
}
Invoke-BuildStep java -Xmx64m -jar "$b\lib\apksigner.jar" sign --ks $key --ks-pass "file:$passwordFile" --out "$dir\Callbook.apk" "$dir\aligned.apk"
Invoke-BuildStep java -Xmx64m -jar "$b\lib\apksigner.jar" verify "$dir\Callbook.apk"
Get-Item "$dir\Callbook.apk" | Select-Object FullName,Length
