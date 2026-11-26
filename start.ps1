# Start platform-server + unified-front + MinIO
$ErrorActionPreference = 'Stop'

$root = 'D:\AAAA-ProjectAgent'
$backend = Join-Path $root 'platform-server'
$frontend = Join-Path $root 'unified-front'
$jdk = 'D:\jdks\jdk21\bin\java.exe'
$jar = Join-Path $backend 'target\platform-server-1.0.0.jar'
$minioExe = 'D:\minio\minio.exe'
$minioData = 'D:\minio\data'
$npm = 'C:\Program Files\nodejs\npm.cmd'
$logDir = Join-Path $root '.run'

New-Item -ItemType Directory -Path $logDir -Force | Out-Null

function Test-Port([int]$Port) {
    try {
        $client = New-Object System.Net.Sockets.TcpClient
        $client.Connect('127.0.0.1', $Port)
        $client.Close()
        return $true
    } catch {
        return $false
    }
}

function Wait-Port([int]$Port, [int]$TimeoutSeconds) {
    for ($i = 0; $i -lt $TimeoutSeconds; $i++) {
        if (Test-Port $Port) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

# 1) MinIO
if (-not (Test-Port 9000)) {
    if (-not (Test-Path $minioExe)) { throw "MinIO not found: $minioExe" }
    $env:MINIO_ROOT_USER = 'minioadmin'
    $env:MINIO_ROOT_PASSWORD = 'minioadmin123'
    Start-Process -FilePath $minioExe `
        -ArgumentList @('server', $minioData, '--address', '127.0.0.1:9000', '--console-address', '127.0.0.1:9001') `
        -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'minio.out.log') `
        -RedirectStandardError (Join-Path $logDir 'minio.err.log') | Out-Null
    if (-not (Wait-Port 9000 20)) { throw "MinIO failed to start, see $logDir\minio.err.log" }
    Write-Host '[ok] MinIO  http://127.0.0.1:9000'
} else {
    Write-Host '[skip] MinIO already running on 9000'
}

# 2) Keys from user environment
$env:OPENCODE_GO_API_KEY = [Environment]::GetEnvironmentVariable('OPENCODE_GO_API_KEY', 'User')
$env:QIANWEN_API_KEY     = [Environment]::GetEnvironmentVariable('QIANWEN_API_KEY', 'User')
if (-not $env:OPENCODE_GO_API_KEY) { Write-Warning 'OPENCODE_GO_API_KEY is not set; chat will get 401.' }
if (-not $env:QIANWEN_API_KEY)     { Write-Warning 'QIANWEN_API_KEY is not set; document RAG will get 401.' }

# 3) Backend
if (-not (Test-Port 8080)) {
    if (-not (Test-Path $jar)) { throw "Backend jar not found: $jar (run mvn package first)" }
    Start-Process -FilePath $jdk `
        -ArgumentList @('-jar', $jar) `
        -WorkingDirectory $backend `
        -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'backend.out.log') `
        -RedirectStandardError (Join-Path $logDir 'backend.err.log') | Out-Null
    if (-not (Wait-Port 8080 90)) { throw "Backend failed to start, see $logDir\backend.err.log" }
    Write-Host '[ok] backend http://127.0.0.1:8080'
} else {
    Write-Host '[skip] backend already running on 8080'
}

# 4) Frontend
if (-not (Test-Port 3000)) {
    Start-Process -FilePath $npm `
        -ArgumentList @('run', 'dev') `
        -WorkingDirectory $frontend `
        -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'frontend.out.log') `
        -RedirectStandardError (Join-Path $logDir 'frontend.err.log') | Out-Null
    if (-not (Wait-Port 3000 30)) { throw "Frontend failed to start, see $logDir\frontend.err.log" }
    Write-Host '[ok] frontend http://127.0.0.1:3000'
} else {
    Write-Host '[skip] frontend already running on 3000'
}

Write-Host ''
Write-Host 'Open: http://127.0.0.1:3000'
Write-Host 'Login: admin / demo123  or  liming / demo123'
Write-Host "Logs: $logDir"
