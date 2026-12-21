<#
.SYNOPSIS
  把 福袋互助工具 安卓版 v1.11.0 发布到 GitHub：创建/更新仓库 README，创建 Release 并上传 APK。
  不需要安装 git 或 gh CLI，全部走 GitHub REST API（PowerShell 自带）。

.EXAMPLE
  .\publish-to-github.ps1 -GitHubUser YOUR_NAME -Token ghp_xxx
  .\publish-to-github.ps1 -GitHubUser YOUR_NAME -Token ghp_xxx -Private -IncludeSources

.NOTES
  Token 需要 repos / contents / releases 权限（classic PAT 勾选 repo；fine-grained PAT 勾选 Contents=read+write、Metadata=read）。
  也可以先设置环境变量 GH_TOKEN 与 GITHUB_USER，然后直接运行本脚本。
#>
param(
    [string]$GitHubUser = $env:GITHUB_USER,
    [string]$RepoName = 'fudai-helper-android',
    [string]$Token = $env:GH_TOKEN,
    [string]$ProjectDir = 'D:\AI\workspace\fudai-helper-android',
    [string]$ApkPath,
    [string]$TagName = 'v1.11.0',
    [switch]$Private,
    [switch]$IncludeSources
)

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

if ([string]::IsNullOrWhiteSpace($Token)) {
    $secure = Read-Host -Prompt 'GitHub Personal Access Token (输入后回车)' -AsSecureString
    $Token = [Runtime.InteropServices.Marshal]::PtrToStringAuto(
        [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
}
if ([string]::IsNullOrWhiteSpace($Token)) { throw 'Token 为空，已终止。' }

if (-not $ApkPath) { $ApkPath = Join-Path $ProjectDir "dist\FudaiHelper-$TagName.apk" }
if (-not (Test-Path -LiteralPath $ApkPath)) { throw "APK 不存在：$ApkPath" }

$H = @{
    'Authorization'          = "Bearer $Token"
    'Accept'                 = 'application/vnd.github+json'
    'X-GitHub-Api-Version'   = '2022-11-28'
    'User-Agent'             = 'FudaiHelper-Publisher'
}

function Api([string]$Method, [string]$Path, $Body = $null) {
    $uri = "https://api.github.com$Path"
    $params = @{ Method = $Method; Uri = $uri; Headers = $H }
    if ($null -ne $Body) {
        $params['ContentType'] = 'application/json'
        $params['Body'] = ($Body | ConvertTo-Json -Depth 12 -Compress)
    }
    try {
        return Invoke-RestMethod @params
    } catch {
        $detail = $_.ErrorDetails.Message
        if (-not $detail) { $detail = $_.Exception.Message }
        throw "GitHub API $Method $Path 失败：$detail"
    }
}

# 1. 确认身份
$me = Api GET '/user'
$owner = if ([string]::IsNullOrWhiteSpace($GitHubUser)) { $me.login } else { $GitHubUser }
Write-Host "GitHub 用户：$owner（Token 属于 $($me.login)）"

# 2. 检查/创建仓库
try {
    $repo = Api GET "/repos/$owner/$RepoName"
    Write-Host "仓库已存在：$($repo.html_url)"
} catch {
    $body = @{
        name          = $RepoName
        description   = '福袋互助工具 安卓版 —— 提交互助码 / 抢码直达 / 本地 OCR 识别 / 识屏悬浮球'
        private       = [bool]$Private
        auto_init     = $true
        has_issues    = $true
        has_wiki      = $false
    }
    $repo = Api POST '/user/repos' $body
    Write-Host "仓库已创建：$($repo.html_url)"
}
$branch = $repo.default_branch
$ref = Api GET "/repos/$owner/$RepoName/git/ref/heads/$branch"
$parentSha = $ref.object.sha
$baseTree = (Api GET "/repos/$owner/$RepoName/git/trees/$parentSha").sha

# 3. 准备要提交到仓库的文件：README +（可选）源码
$files = @()
$readmeSrc = Join-Path $ProjectDir 'README_安卓版.md'
if (-not (Test-Path -LiteralPath $readmeSrc)) { throw "找不到文档：$readmeSrc" }
$files += @{ Path = 'README.md'; File = $readmeSrc }

if ($IncludeSources) {
    $excludedDirs = @('\.git$', '\\build$', '\\\.gradle$', '\\\.idea$', '\\captures$', '\\dist$', '\\keystore$')
    $excludedFiles = @('local\.properties$', '\.apk$', '\.jks$', '\.keystore$', '\.iml$')
    Get-ChildItem -LiteralPath $ProjectDir -Recurse -File -Force | ForEach-Object {
        $rel = $_.FullName.Substring($ProjectDir.Length).TrimStart('\', '/').Replace('\', '/')
        if ($rel -match '(\.git|/build/|/\.gradle/|/\.idea/|/dist/|/keystore/)') { return }
        if ($rel -match '(^|/)(local\.properties|.*\.apk|.*\.jks|.*\.keystore|.*\.iml)$') { return }
        if ($rel -eq 'README.md') { return }
        $files += @{ Path = $rel; File = $_.FullName }
    }
}

Write-Host "准备提交 $($files.Count) 个文件到仓库…"
$treeItems = @()
foreach ($item in $files) {
    $bytes = [IO.File]::ReadAllBytes($item.File)
    $blob = Api POST "/repos/$owner/$RepoName/git/blobs" @{
        content  = [Convert]::ToBase64String($bytes)
        encoding = 'base64'
    }
    $treeItems += @{ path = $item.Path; mode = '100644'; type = 'blob'; sha = $blob.sha }
}
$newTree = Api POST "/repos/$owner/$RepoName/git/trees" @{ base_tree = $baseTree; tree = $treeItems }
$commit = Api POST "/repos/$owner/$RepoName/git/commits" @{
    message = "发布 $TagName：默认悬浮窗识屏、汐汐工具无障碍名、识屏限频即时提示与提速"
    tree    = $newTree.sha
    parents = @($parentSha)
}
Api PATCH "/repos/$owner/$RepoName/git/refs/heads/$branch" @{ sha = $commit.sha; force = $false } | Out-Null
Write-Host "已提交：https://github.com/$owner/$RepoName/commit/$($commit.sha.Substring(0,7))"

# 4. 创建 Release（同名已存在则删除重建，保证资产是最新版）
try {
    $old = Api GET "/repos/$owner/$RepoName/releases/tags/$TagName"
    Write-Host "删除旧 Release $TagName…"
    Api DELETE "/repos/$owner/$RepoName/releases/$($old.id)" | Out-Null
} catch { }

$releaseBody = @"
## 福袋互助工具 安卓版 $TagName

- 安装包：**FudaiHelper-$TagName.apk**（已用发布证书签名，v2 签名方案，可直接安装）
- 包名：com.fudai.helper ｜ 最低 Android 7.0 ｜ 目标 Android 14
- 本版变化：
  - 识屏默认改为「悬浮窗 + 录屏授权」方案，首次启动不再弹无障碍授权弹窗
  - 无障碍服务在系统列表中显示为「汐汐工具」
  - 识屏触发频率限制时立即提示，不再干等冷却；并新增「正在提交…」中间进度
  - 识屏提速：OCR 识别器复用 + 后台预热、取新鲜帧、单线程队列
- 完整功能与使用方法见仓库 README.md。
"@
$release = Api POST "/repos/$owner/$RepoName/releases" @{
    tag_name   = $TagName
    name       = "福袋互助工具 $TagName"
    body       = $releaseBody
    draft      = $false
    prerelease = $false
}
Write-Host "Release 已创建：$($release.html_url)"

# 5. 上传 APK 到 Release
$assetName = [IO.Path]::GetFileName($ApkPath)
$uploadHeaders = @{
    'Authorization'        = "Bearer $Token"
    'Accept'               = 'application/vnd.github+json'
    'X-GitHub-Api-Version' = '2022-11-28'
    'User-Agent'           = 'FudaiHelper-Publisher'
    'Content-Type'         = 'application/vnd.android.package-archive'
}
$assetUri = "https://uploads.github.com/repos/$owner/$RepoName/releases/$($release.id)/assets?name=$([Uri]::EscapeDataString($assetName))"
Write-Host "正在上传 $assetName ($([math]::Round((Get-Item $ApkPath).Length/1MB,1)) MB)…"
$asset = Invoke-RestMethod -Method Post -Uri $assetUri -Headers $uploadHeaders -InFile $ApkPath
Write-Host "上传完成：$($asset.browser_download_url)"

Write-Host ''
Write-Host '===== 发布完成 ====='
Write-Host "仓库：https://github.com/$owner/$RepoName"
Write-Host "Release：$($release.html_url)"
Write-Host "APK 下载：$($asset.browser_download_url)"
