$ErrorActionPreference = 'Stop'
if ($PWD.Path -ne (Split-Path -Parent $PSScriptRoot)) {
    throw '请从 agent-etl-platform 根目录运行验收。'
}

# 由 pwsh -File 单独运行，临时文件仅写入本仓库。
$env:TEMP = $PWD.Path
$env:TMP = $PWD.Path
$env:MAVEN_OPTS = "$env:MAVEN_OPTS -XX:-UsePerfData"
mvn -v
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host '=== Lint ==='
$env:JDK_JAVAC_OPTIONS = '-Xlint:all'
mvn -o -B '-Dmaven.compiler.fork=true' '-Dmaven.compiler.showWarnings=true' clean test-compile
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$env:JDK_JAVAC_OPTIONS = $null

Write-Host '=== Test ==='
mvn -o -B test
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (-not (Test-Path 'target/surefire-reports/TEST-*.xml')) {
    throw '未生成 Surefire 测试报告。'
}

Write-Host '=== Build ==='
mvn -o -B '-DskipTests' package
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (-not (Test-Path -LiteralPath 'target/agent-etl-platform.jar' -PathType Leaf)) {
    throw '未生成应用 JAR。'
}
