param(
    [Parameter(Mandatory)][string]$Libraries,
    [Parameter(Mandatory)][string]$Mods,
    [string]$Jdk=$env:JAVA_HOME
)
$ErrorActionPreference='Stop'
$bin=Join-Path $Jdk 'bin'
$out=Join-Path ([IO.Path]::GetTempPath()) ('colonyplan-'+[Guid]::NewGuid())
New-Item -ItemType Directory -Path "$out/classes","$out/check" -Force | Out-Null
$jars=@(Get-ChildItem "$Libraries/net/neoforged/neoforge/21.1.268" -Filter *.jar) +
    @(Get-ChildItem $Mods -Filter *.jar | Where-Object Name -NotLike 'colonyplan*') +
    @(Get-ChildItem $Libraries -Recurse -Filter *.jar)
$cp=($jars.FullName | Select-Object -Unique) -join [IO.Path]::PathSeparator
$files=@(Get-ChildItem "$PSScriptRoot/src" -Recurse -Filter *.java)
& "$bin/javac" -encoding UTF-8 -proc:none --release 21 -cp $cp -d "$out/classes" @($files.FullName)
if ($LASTEXITCODE) {throw 'Compile failed'}
$cp += [IO.Path]::PathSeparator + "$out/classes"
& "$bin/javac" -encoding UTF-8 -proc:none --release 21 -cp $cp -d "$out/check" "$PSScriptRoot/CameraTest.java"
if ($LASTEXITCODE) {throw 'Test compilation failed'}
& "$bin/java" -cp ($cp+[IO.Path]::PathSeparator+"$out/check") ru.colonyplan.CameraTest
if ($LASTEXITCODE) {throw 'Camera test failed'}
& "$bin/jar" --create --file "$PSScriptRoot/colonyplan-0.8.7.jar" -C "$PSScriptRoot/resources" . -C "$out/classes" ru
if ($LASTEXITCODE) {throw 'Packaging failed'}
