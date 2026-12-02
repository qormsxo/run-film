<#
.SYNOPSIS
  이 프로젝트를 만든 Claude Code 세션 로그(+ git 기록)로 Run Film 데모 필름을 만든다.

.DESCRIPTION
  1. ~/.claude/projects/<프로젝트 경로> 에서 세션 로그(.jsonl, 서브에이전트 포함)를 모은다.
  2. 프로젝트가 git 저장소면 `git bundle create --all`로 커밋 기록을 함께 올린다.
  3. 서버에 올리고 분석이 끝날 때까지 기다린다.
  4. 공개 필름에 내 사용자 이름·git 이메일·이름이 남아 있는지 확인한다.
  5. -UpdateReadme 면 README의 데모 링크 자리를 바꾼다 (4에서 문제가 있으면 바꾸지 않는다).

  응답(편집 토큰 포함)은 .runfilm-demo.json 에 저장한다 (.gitignore에 있음).

.EXAMPLE
  .\scripts\make-demo-film.ps1 -Server https://runfilm.example.com -UploadToken "<토큰>" -UpdateReadme

.EXAMPLE
  .\scripts\make-demo-film.ps1 -Server http://localhost:3000     # 로컬 docker compose로 미리 보기
#>
param(
    [Parameter(Mandatory = $true)] [string] $Server,
    [string] $UploadToken = $env:RUNFILM_UPLOAD_TOKEN,
    [string] $ProjectDir = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path,
    [string] $Title = 'Run Film',
    [string] $Description = 'AI 코딩 세션 로그에서 개발자가 AI에게 무엇을 요청하고, 고치게 하고, 검증하게 했는지 보여 주는 서비스. 이 필름은 Run Film을 만든 개발 세션입니다.',
    [switch] $UpdateReadme,
    [string] $ReadmePath = '',
    [int] $MaxFiles = 20,
    [long] $MaxSessionBytes = 50MB,
    [long] $MaxTotalBytes = 95MB,
    [long] $MaxBundleBytes = 90MB
)

$ErrorActionPreference = 'Stop'
$Server = $Server.TrimEnd('/')
if (-not $ReadmePath) { $ReadmePath = Join-Path $ProjectDir 'README.md' }
$utf8 = New-Object System.Text.UTF8Encoding $false
$work = Join-Path ([System.IO.Path]::GetTempPath()) ("runfilm-demo-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null

function Write-Step([string] $text) { Write-Host "`n== $text" -ForegroundColor Cyan }

# 네이티브 명령(git, curl)은 stderr에 진행 상황을 쓰므로 PowerShell 오류로 바뀌지 않게 감싼다
function Invoke-Native([string] $exe, [string[]] $arguments) {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $exe @arguments 2>&1 | ForEach-Object { "$_" }
        return @{ Code = $LASTEXITCODE; Output = ($output -join "`n") }
    } finally {
        $ErrorActionPreference = $previous
    }
}

# JSON은 UTF-8로 받아서 읽는다 (Windows PowerShell 5.1은 콘솔 인코딩으로 읽어 한글이 깨진다)
function Get-Json([string] $url, [string[]] $headers = @()) {
    $file = Join-Path $work 'response.json'
    $arguments = @('-sS', '-o', $file, '-w', '%{http_code}')
    foreach ($h in $headers) { $arguments += @('-H', $h) }
    $arguments += $url
    $result = Invoke-Native 'curl.exe' $arguments
    $status = [int]($result.Output.Trim() -replace '\D', '')
    $text = if (Test-Path $file) { [System.IO.File]::ReadAllText($file, $utf8) } else { '' }
    return @{ Status = $status; Text = $text }
}

try {
    # ---- 1. 세션 로그 ----
    Write-Step '세션 로그 찾기'
    $encoded = $ProjectDir -replace '[^A-Za-z0-9]', '-'
    $sessionDir = Join-Path $HOME ".claude\projects\$encoded"
    if (-not (Test-Path $sessionDir)) {
        throw "세션 로그 폴더가 없습니다: $sessionDir (이 프로젝트를 Claude Code로 연 적이 있어야 합니다)"
    }
    $all = @(Get-ChildItem -Path $sessionDir -Filter '*.jsonl' -File -Recurse | Sort-Object LastWriteTime -Descending)
    $logs = @()
    $total = 0
    foreach ($file in $all) {
        if ($file.Length -gt $MaxSessionBytes) {
            Write-Warning "$($file.Name): $([math]::Round($file.Length / 1MB, 1))MB 라서 뺍니다 (파일당 최대 $($MaxSessionBytes / 1MB)MB)"
            continue
        }
        if ($logs.Count -ge $MaxFiles -or ($total + $file.Length) -gt $MaxTotalBytes) {
            Write-Warning "$($file.Name): 개수·전체 크기 제한 때문에 뺍니다 (오래된 로그부터 뺌)"
            continue
        }
        $logs += $file
        $total += $file.Length
    }
    if ($logs.Count -eq 0) { throw '올릴 세션 로그가 없습니다' }
    $logs | ForEach-Object { Write-Host ("  {0,8:N1} KB  {1}" -f ($_.Length / 1KB), $_.FullName.Substring($sessionDir.Length + 1)) }

    # ---- 2. git 기록 ----
    $bundle = $null
    if (Test-Path (Join-Path $ProjectDir '.git')) {
        Write-Step 'git bundle 만들기'
        $bundle = Join-Path $work 'repo.bundle'
        $result = Invoke-Native 'git' @('-C', $ProjectDir, 'bundle', 'create', $bundle, '--all')
        if ($result.Code -ne 0) { throw "git bundle 실패: $($result.Output)" }
        $size = (Get-Item $bundle).Length
        if ($size -gt $MaxBundleBytes) {
            Write-Warning "bundle이 $([math]::Round($size / 1MB, 1))MB 라서 빼고 세션 로그만 올립니다"
            $bundle = $null
        } else {
            Write-Host ("  {0:N1} KB" -f ($size / 1KB))
        }
    } else {
        Write-Host "`n(git 저장소가 아니라 세션 로그만 올립니다. git 기록이 있으면 판단마다 커밋과 새 API가 근거로 붙습니다)"
    }

    # ---- 3. 업로드 ----
    Write-Step "업로드: $Server"
    $titleFile = Join-Path $work 'title.txt'
    $descFile = Join-Path $work 'description.txt'
    [System.IO.File]::WriteAllText($titleFile, $Title, $utf8)
    [System.IO.File]::WriteAllText($descFile, $Description, $utf8)
    $responseFile = Join-Path $work 'created.json'
    $arguments = @('-sS', '-X', 'POST', "$Server/api/films", '-o', $responseFile, '-w', '%{http_code}',
        '-F', "title=<$titleFile", '-F', "description=<$descFile")
    if ($UploadToken) { $arguments += @('-H', "X-Upload-Token: $UploadToken") }
    foreach ($log in $logs) { $arguments += @('-F', "sessionLogs=@$($log.FullName)") }
    if ($bundle) { $arguments += @('-F', "repoBundle=@$bundle") }
    $result = Invoke-Native 'curl.exe' $arguments
    $status = [int]($result.Output.Trim() -replace '\D', '')
    $body = if (Test-Path $responseFile) { [System.IO.File]::ReadAllText($responseFile, $utf8) } else { $result.Output }
    if ($status -ne 202) { throw "업로드 실패 (HTTP $status): $body" }
    $created = $body | ConvertFrom-Json
    [System.IO.File]::WriteAllText((Join-Path $ProjectDir '.runfilm-demo.json'), $body, $utf8)
    Write-Host "  필름 $($created.slug) 생성, 분석 시작 (편집 토큰은 .runfilm-demo.json 에 저장)"

    # ---- 4. 분석 대기 ----
    Write-Step '분석 기다리기'
    $deadline = (Get-Date).AddMinutes(10)
    do {
        Start-Sleep -Seconds 3
        $response = Get-Json "$Server$($created.statusUrl)" @("X-Edit-Token: $($created.editToken)")
        $job = $response.Text | ConvertFrom-Json
        Write-Host ("  {0,-10} {1,-22} {2,3}%" -f $job.status, $job.step, $job.progress)
    } while (($job.status -eq 'QUEUED' -or $job.status -eq 'RUNNING') -and (Get-Date) -lt $deadline)
    if ($job.status -ne 'SUCCEEDED') { throw "분석 실패: $($job.error)" }

    # ---- 5. 개인 정보 확인 ----
    Write-Step '공개 필름에 내 정보가 남았는지 확인'
    $public = Get-Json "$Server$($created.apiUrl)"
    $film = $public.Text | ConvertFrom-Json
    $needles = @()
    if ($env:USERNAME -and $env:USERNAME.Length -ge 3) { $needles += $env:USERNAME }
    $email = (Invoke-Native 'git' @('config', 'user.email')).Output.Trim()
    if ($email -match '^([^@\s]{3,})@') { $needles += $email; $needles += $Matches[1] }
    $name = (Invoke-Native 'git' @('config', 'user.name')).Output.Trim()
    if ($name.Length -ge 3 -and $name -notmatch 'error|fatal') { $needles += $name }
    $leaks = @($needles | Select-Object -Unique | Where-Object { $public.Text.IndexOf($_, [StringComparison]::OrdinalIgnoreCase) -ge 0 })
    if ($leaks.Count -gt 0) {
        Write-Warning "공개 필름에 내 정보로 보이는 단어가 $($leaks.Count)개 남아 있습니다. 공유하기 전에 $Server$($created.apiUrl) 를 확인하세요."
    } else {
        Write-Host "  사용자 이름·git 이메일·이름 없음 (가린 민감 정보 $($film.stats.maskedSecrets)건)"
    }

    # ---- 6. README ----
    $length = '{0}:{1:D2}' -f [math]::Floor($film.totalSeconds / 60), ($film.totalSeconds % 60)
    $line = "**데모**: [Run Film이 자기 자신을 만든 과정 ($length, 판단 $($film.highlights.Count)개)]($($created.shareUrl))"
    if ($UpdateReadme) {
        if ($leaks.Count -gt 0) {
            Write-Warning 'README는 바꾸지 않았습니다 (위 경고를 먼저 확인하세요)'
        } else {
            $readme = [System.IO.File]::ReadAllText($ReadmePath, $utf8)
            $pattern = '(?s)(<!-- demo-film:start -->).*?(<!-- demo-film:end -->)'
            if ($readme -notmatch $pattern) { throw "README에 <!-- demo-film:start --> / <!-- demo-film:end --> 표시가 없습니다: $ReadmePath" }
            $readme = [regex]::Replace($readme, $pattern, { param($m) $m.Groups[1].Value + "`n" + $line + "`n" + $m.Groups[2].Value })
            [System.IO.File]::WriteAllText($ReadmePath, $readme, $utf8)
            Write-Host "  README 데모 링크를 바꿨습니다: $ReadmePath"
        }
    }

    Write-Step '완료'
    Write-Host "  공유 링크: $($created.shareUrl)"
    Write-Host "  README용:  $line"
} finally {
    Remove-Item -Recurse -Force $work -ErrorAction SilentlyContinue
}
