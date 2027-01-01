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
# Stable selectors only in the isolated test build. Keep production views untouched.
$labels=@{bank='Before banking';restore='Restore after banking';settings='Settings';arm='Arm recorder';health='Recorder health';share='Share diagnostics';
    sharehealth='Share health with Dev Mode';off='Sharing off';observe='Start 5-minute check';noresult='No independence check yet';
    check='Check now';empty='No recordings yet';back=([string][char]0x2039+'  Library')}
$ids='<resources><item type="id" name="audit_blocked"/>'
$hooks=''
foreach($name in $labels.Keys){
    $ids+='<item type="id" name="audit_'+$name+'"/>'
    $hooks+='if("'+$labels[$name]+'".equals(s))v.setId(R.id.audit_'+$name+');'
}
[IO.Directory]::CreateDirectory("$stage\res\values") | Out-Null
[IO.File]::WriteAllText("$stage\res\values\audit.xml",$ids+'</resources>')
$homeSource="$stage\src\Home.java"
$needle='TextView v=new TextView(this);'
$feedback='toast("Start when Armed and between calls");'
$debug=[IO.File]::ReadAllText($homeSource).Replace($needle,$needle+$hooks)
[IO.File]::WriteAllText($homeSource,$debug.Replace($feedback,'checkAction.setId(R.id.audit_blocked);'+$feedback))
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$stage\build.ps1" -TestBuild
exit $LASTEXITCODE
