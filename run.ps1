# One command on Windows:  .\run.ps1 [run|stress|serve|test] [extra args]
# Uses Docker when available (pinned images), else a local JDK 21+ and Maven 3.9.
param([string]$Command = "run", [Parameter(ValueFromRemainingArguments = $true)][string[]]$Rest = @())
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
New-Item -ItemType Directory -Force results | Out-Null
$docker = Get-Command docker -ErrorAction SilentlyContinue
$dockerUp = $false
if ($docker) { docker info *> $null; $dockerUp = ($LASTEXITCODE -eq 0) }
if ($dockerUp) {
    if ($Command -eq "test") { docker build --target test -t bondstream:test .; exit $LASTEXITCODE }
    docker build -t bondstream:local .
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    $portArgs = @()
    if ($Command -eq "serve") { $portArgs = @("-p", "8080:8080") }
    docker run --rm @portArgs -v "${PWD}/results:/app/results" bondstream:local $Command @Rest
    exit $LASTEXITCODE
} else {
    Write-Warning "docker not available: falling back to local Maven"
    if ($Command -eq "test") { mvn -B verify; exit $LASTEXITCODE }
    mvn -B -q package -DskipTests
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    java -XX:+UseParallelGC -jar target/bondstream.jar $Command @Rest
    exit $LASTEXITCODE
}
