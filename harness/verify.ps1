param([switch]$Online)

$ErrorActionPreference = 'Stop'
if ($PWD.Path -ne (Split-Path -Parent $PSScriptRoot)) {
    throw '请从 agent-etl-platform 根目录运行验收。'
}

# 由 pwsh -File 单独运行，临时文件仅写入本仓库。
$env:TEMP = (New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot '.m2/tmp')).FullName
$env:TMP = $env:TEMP
$env:MAVEN_OPTS = "$env:MAVEN_OPTS -XX:-UsePerfData"
mvn -v
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# 首次联网只补齐项目依赖，后续离线验收复用缓存。
$options = @('-B', '-ntp')
if (-not $Online) { $options += '-o' }
$cache = Join-Path $PSScriptRoot '.m2/repository'
if ($Online -or (Test-Path -LiteralPath $cache)) {
    $options += "-Dmaven.repo.local=$cache"
    $options += "-Dmaven.repo.local.tail=$HOME/.m2/repository"
}

Write-Host '=== Lint ==='
$javac = (Get-Command javac -CommandType Application | Select-Object -First 1).Source
$env:JDK_JAVAC_OPTIONS = '-Xlint:all -Werror'
mvn @options '-Dmaven.compiler.fork=true' "-Dmaven.compiler.executable=$javac" '-Dmaven.compiler.showWarnings=true' clean test-compile
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$env:JDK_JAVAC_OPTIONS = $null

Write-Host '=== Test ==='
mvn @options '-DfailIfNoTests=true' test
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (-not (Test-Path 'target/surefire-reports/TEST-*.xml')) {
    throw '未生成 Surefire 测试报告。'
}

Write-Host '=== Build ==='
mvn @options '-DskipTests' package
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (-not (Test-Path -LiteralPath 'target/agent-etl-platform.jar' -PathType Leaf)) {
    throw '未生成应用 JAR。'
}
