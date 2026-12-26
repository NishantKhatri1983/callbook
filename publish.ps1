param([switch]$Publish, [string]$NotesFile)
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot

function Invoke-CheckedCommand {
    $program,$arguments=$args[0],$args[1..($args.Length-1)]
    & $program @arguments
    if ($LASTEXITCODE -ne 0) {throw "$program failed with code $LASTEXITCODE"}
}

if (Invoke-CheckedCommand git status --porcelain) {throw 'Commit and review changes before building a release.'}
$head=Invoke-CheckedCommand git rev-parse HEAD
$signing=Invoke-CheckedCommand git config --local --get callbook.signingDirectory
if (!$signing -or !(Test-Path -LiteralPath (Join-Path $signing 'callbook.p12'))) {throw 'Configure the original local signing directory.'}
[xml]$manifest=Get-Content -LiteralPath AndroidManifest.xml -Raw
$version=$manifest.manifest.GetAttribute('versionName','http://schemas.android.com/apk/res/android')
if ($version -notmatch '^\d+(\.\d+){1,3}$') {throw 'Use a numeric Android versionName.'}
$tag="v$version"
$dest=Join-Path $PSScriptRoot "out\releases\$tag"
$stage=Join-Path $dest ([guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stage -Force | Out-Null
$prefix=$stage.Replace('\','/')+'/'
Invoke-CheckedCommand git checkout-index --all "--prefix=$prefix"
Push-Location -LiteralPath $stage
try {
    Invoke-CheckedCommand powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 -SigningDirectory $signing
} finally {Pop-Location}
$apk=Join-Path $dest "Callbook-$tag.apk"
Copy-Item -LiteralPath "$stage\out\release\Callbook.apk" -Destination $apk
$sdk=if ($env:ANDROID_HOME){$env:ANDROID_HOME}else{$env:ANDROID_SDK_ROOT}
$cert=Invoke-CheckedCommand java -Xmx64m -jar "$sdk\build-tools\36.0.0\lib\apksigner.jar" verify --print-certs $apk
$expected='627d46482bd526282067ea9329ea10ea1bb1005fcb2a1189be54df8e05d5c0e3'
if ($cert -notcontains "Signer #1 certificate SHA-256 digest: $expected") {throw 'Release certificate mismatch.'}
$hash=(Get-FileHash -Algorithm SHA256 -LiteralPath $apk).Hash.ToLowerInvariant()
[IO.File]::WriteAllText("$apk.sha256", "$hash  Callbook-$tag.apk"+[char]10,[Text.Encoding]::ASCII)
Write-Output "$tag $hash"
if (!$Publish) {return}
if (!$NotesFile -or !(Test-Path -LiteralPath $NotesFile -PathType Leaf)) {throw 'Supply reviewed public release notes via -NotesFile.'}
$remoteHead=Invoke-CheckedCommand git ls-remote origin refs/heads/main
if (!$remoteHead -or ($remoteHead -split '\s+')[0] -ne $head) {throw 'Push the reviewed commit to origin/main before publishing.'}
if ((Invoke-CheckedCommand git rev-parse HEAD) -ne $head) {throw 'HEAD changed during the build.'}
if (Invoke-CheckedCommand git ls-remote origin "refs/tags/$tag") {throw 'This version already exists. Increment versionCode and versionName.'}
Invoke-CheckedCommand gh release create $tag $apk "$apk.sha256" --target $head --title "Callbook $tag" --notes-file $NotesFile
Invoke-CheckedCommand gh release view $tag --json 'url,assets'
