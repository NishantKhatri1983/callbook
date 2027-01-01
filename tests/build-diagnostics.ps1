param([switch]$Banking,[switch]$Mobile)
if($Mobile -and $Banking){throw 'Select one fixture'}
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
if($Banking){
    $labels+=@{simulate='Simulate pause';resume='Simulate restore';done='Retry complete';verify='Verify handshake';finish='End simulation';
        paused='Paused for banking';restoring='Restoring audio access';armed='Armed';retry='Retry recovery';devmode='Open Dev Mode'}
}
if($Mobile){
    $labels+=@{grant='Verify mobile access';lose='Lose idle engine';revoke='Revoke during retry';handoff='Simulate handoff';endmobile='Finish mobile test';
        mobile='Mobile recovery available';limited='Recovery limited';armed='Armed';restoring='Restoring audio access'}
}
$ids='<resources><item type="id" name="audit_blocked"/>'
$hooks=''
foreach($name in $labels.Keys){
    $ids+='<item type="id" name="audit_'+$name+'"/>'
    $hooks+='if("'+$labels[$name]+'".equals(s))v.setId(R.id.audit_'+$name+');'
    if($Mobile -and $name -in @('mobile','limited')){$hooks+='if(s!=null&&s.startsWith("'+$labels[$name]+'"))v.setId(R.id.audit_'+$name+');'}
}
[IO.Directory]::CreateDirectory("$stage\res\values") | Out-Null
[IO.File]::WriteAllText("$stage\res\values\audit.xml",$ids+'</resources>')
$homeSource="$stage\src\Home.java"
$needle='TextView v=new TextView(this);'
$feedback='toast("Start when Armed and between calls");'
$debug=[IO.File]::ReadAllText($homeSource).Replace($needle,$needle+$hooks)
if($Banking){
    $debug=$debug.Replace('void library(){','void library(){BankingFixture.controls(this);')
    # Only substitute the provider result and notification grant in the isolated simulation.
    $recovery="$stage\src\AudioRecovery.java"
    [IO.File]::WriteAllText($recovery,[IO.File]::ReadAllText($recovery).Replace('private void start(){','private void start(){if(BankingFixture.enabled()){finish(BankingFixture.reply(),false);return;}'))
    $policy="$stage\src\Recovery.java"
    [IO.File]::WriteAllText($policy,[IO.File]::ReadAllText($policy).Replace('static boolean allowed(Context c){','static boolean allowed(Context c){if(BankingFixture.enabled())return true;'))
}
if($Mobile){
    $debug=$debug.Replace('void library(){','void library(){MobileFixture.controls(this);')
    $access="$stage\src\MobileAccess.java"
    [IO.File]::WriteAllText($access,[IO.File]::ReadAllText($access).Replace('private void start(){','private void start(){if(MobileFixture.enabled()){uid=42;MobileFixture.answer(this::reply);return;}'))
    $recovery="$stage\src\AudioRecovery.java"
    [IO.File]::WriteAllText($recovery,[IO.File]::ReadAllText($recovery).Replace('private void start(){','private void start(){if(MobileFixture.enabled()){recordSend();if(MobileFixture.busy())finish(Event.BUSY,false);else MobileFixture.attachIdle();return;}'))
    $policy="$stage\src\Recovery.java"
    [IO.File]::WriteAllText($policy,[IO.File]::ReadAllText($policy).Replace('static boolean allowed(Context c){','static boolean allowed(Context c){if(MobileFixture.enabled())return true;'))
}
[IO.File]::WriteAllText($homeSource,$debug.Replace($feedback,'checkAction.setId(R.id.audit_blocked);'+$feedback))
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$stage\build.ps1" -TestBuild
if($LASTEXITCODE){exit $LASTEXITCODE}
if($Banking){Copy-Item -LiteralPath "$stage\out\qa\Callbook.apk" -Destination "$stage\out\qa\Banking.apk" -Force}
if($Mobile){Copy-Item -LiteralPath "$stage\out\qa\Callbook.apk" -Destination "$stage\out\qa\Mobile.apk" -Force}
exit 0
