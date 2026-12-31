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
$testStarted = [DateTime]::UtcNow
mvn @options '-DfailIfNoTests=true' test
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
# 只统计本次 Maven 生成的报告。跳过用例时 Maven 也可能返回 0。
$executed = 0
foreach ($report in Get-ChildItem -Path 'target/surefire-reports' -File -Filter 'TEST-*.xml') {
    if ($report.LastWriteTimeUtc -lt $testStarted) { continue }
    $xml = [System.Xml.XmlDocument]::new()
    $xml.XmlResolver = $null
    $xml.Load($report.FullName)
    $suite = $xml.DocumentElement
    foreach ($field in 'tests', 'failures', 'errors', 'skipped') {
        $value = $suite.GetAttribute($field)
        if ($suite.LocalName -ne 'testsuite' -or $value -notmatch '^[0-9]+$') {
            throw "$($report.Name) 无有效 $field 计数，请核对本轮 Surefire 报告"
        }
        if ($field -eq 'tests') { $executed += [int]$value }
        elseif ([int]$value -ne 0) {
            throw "$($report.Name) $field 预期 0，实际 $value。检查该套件并重跑 pwsh -NoProfile -File ./harness/verify.ps1"
        }
    }
}
if ($executed -eq 0) { throw '本轮 Surefire 测试数为 0 或未生成新报告，请检查测试发现与跳过配置' }
Write-Host "Surefire 通过 $executed 项，无失败、错误或跳过"

Write-Host '=== Build ==='
mvn @options '-DskipTests' package
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (-not (Test-Path -LiteralPath 'target/agent-etl-platform.jar' -PathType Leaf)) {
    throw '未生成应用 JAR。'
}
