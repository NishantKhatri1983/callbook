# Build in an isolated package. Never replace the installed recorder with a debuggable APK.
$ErrorActionPreference='Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
$stage=Join-Path (Get-Location) 'out\diagnostics-qa'
New-Item -ItemType Directory -Force $stage | Out-Null
Copy-Item -Path src,res,tests,activate.sh,build.ps1,AndroidManifest.xml -Destination $stage -Recurse -Force
$inputs=@(Get-ChildItem "$stage\src","$stage\tests" -Filter '*.java' -Recurse)
$inputs+=Get-Item "$stage\AndroidManifest.xml","$stage\build.ps1","$stage\activate.sh"
foreach($file in $inputs){
    $source=[IO.File]::ReadAllText($file.FullName)
    [IO.File]::WriteAllText($file.FullName,$source.Replace('local.teamsnote','local.callbook.diagnosticsqa'))
}
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$stage\build.ps1" -TestBuild
exit $LASTEXITCODE
