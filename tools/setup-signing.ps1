#Requires -Version 5.1
$ErrorActionPreference = 'Stop'
$repo = 'dzsks/Quyuan-Study-Android'
$endpoint = "repos/$repo/environments/production"
$expected = '92b268c5b4e649c890d52e673b5c3bb4df7be37f442bd92bfb56365d191e6bee'
$failure = '初始化失败，请检查本机的 GitHub CLI 和 JDK。'
$written = 0
$stream = $null
$data = $null

function New-ChildProcess([string]$program, [string]$options) {
    $process = New-Object System.Diagnostics.Process
    $info = $process.StartInfo
    $info.FileName = $program
    $info.Arguments = $options
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.EnvironmentVariables.Remove('GH_DEBUG')
    $info.EnvironmentVariables['GH_HOST'] = 'github.com'
    $info.EnvironmentVariables['GH_PROMPT_DISABLED'] = '1'
    return $process
}

function Invoke-QuyuanGitHub([string]$options, [string]$value = '', [switch]$json) {
    # Send the exact UTF-8 bytes through stdin. Windows PowerShell pipes default to ASCII.
    $process = New-ChildProcess $gh $options
    $bytes = [Text.Encoding]::UTF8.GetBytes($value)
    try {
        if (-not $process.Start()) { throw 'start' }
        $output = $process.StandardOutput.ReadToEndAsync()
        $errors = $process.StandardError.ReadToEndAsync()
        if ($bytes.Length) { $process.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length) }
        $process.StandardInput.Close()
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { throw 'gh' }
        if ($json) { return ($output.Result | ConvertFrom-Json) }
    } finally {
        [Array]::Clear($bytes, 0, $bytes.Length)
        $process.Dispose()
    }
}

function Get-ProductionState {
    # Never infer that an environment is absent from a failed or partial response.
    $list = Invoke-QuyuanGitHub "api --hostname github.com repos/$repo/environments?per_page=100" -json
    if ($null -eq $list.environments -or $list.total_count -ne $list.environments.Count) { throw 'list' }
    if (-not ($list.environments | Where-Object { $_.name -eq 'production' })) { return 'new' }
    $current = Invoke-QuyuanGitHub "api --hostname github.com $endpoint" -json
    if ($current.name -cne 'production' -or
        $current.PSObject.Properties.Name -notcontains 'deployment_branch_policy') { throw 'environment' }
    $policy = $current.deployment_branch_policy
    if ($null -ne $policy) {
        if ($policy.custom_branch_policies -ne $true -or $policy.protected_branches -ne $false) { throw 'policy' }
        $rules = Invoke-QuyuanGitHub "api --hostname github.com $endpoint/deployment-branch-policies" -json
        if ($rules.total_count -ne 1 -or $rules.branch_policies.Count -ne 1) { throw 'rules' }
        $only = $rules.branch_policies[0]
        if ($only.name -cne 'main' -or $only.type -cne 'branch') { throw 'scope' }
        return 'ready'
    }
    if ($null -eq $current.protection_rules -or $current.protection_rules.Count -ne 0 -or
        $current.can_admins_bypass -eq $false) { throw 'protected' }
    foreach ($kind in 'secrets','variables') {
        $size = Invoke-QuyuanGitHub "api --hostname github.com $endpoint/$kind --jq .total_count" -json
        if ($null -eq $size -or $size -ne 0) { throw 'not empty' }
    }
    return 'empty'
}

function Read-LocalPassword([string]$prompt) {
    $secret = Read-Host -Prompt $prompt -AsSecureString
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
        $secret.Dispose()
    }
}

function Confirm-QuyuanEntry([string]$file, [string]$password) {
    # A multi-entry store could include keys belonging to other applications.
    $options = '-J-Duser.language=en -J-Duser.country=US -list -v -keystore "{0}" -storepass:env QUYUAN_STORE_PASSWORD' -f $file
    $process = New-ChildProcess $keytool $options
    $process.StartInfo.EnvironmentVariables['QUYUAN_STORE_PASSWORD'] = $password
    try {
        if (-not $process.Start()) { throw 'start' }
        $process.StandardInput.Close()
        $errors = $process.StandardError.ReadToEndAsync()
        $listing = $process.StandardOutput.ReadToEnd()
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { throw 'keytool' }
        $entries = [regex]::Matches($listing, '(?m)^Entry type: (\w+)')
        return ($entries.Count -eq 1 -and $entries[0].Groups[1].Value -ceq 'PrivateKeyEntry')
    } finally {
        $process.StartInfo.EnvironmentVariables.Remove('QUYUAN_STORE_PASSWORD')
        $process.Dispose()
    }
}

function Get-QuyuanCertificate([string]$file, [string]$aliasName, [string]$password) {
    # Only keytool receives the store password in its private process environment.
    $options = '-exportcert -keystore "{0}" -alias "{1}" -storepass:env QUYUAN_STORE_PASSWORD' -f $file, $aliasName
    $process = New-ChildProcess $keytool $options
    $process.StartInfo.EnvironmentVariables['QUYUAN_STORE_PASSWORD'] = $password
    $hash = [Security.Cryptography.SHA256]::Create()
    try {
        if (-not $process.Start()) { throw 'start' }
        $process.StandardInput.Close()
        $errors = $process.StandardError.ReadToEndAsync()
        $digest = $hash.ComputeHash($process.StandardOutput.BaseStream)
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { throw 'keytool' }
        return [BitConverter]::ToString($digest).Replace('-', '').ToLowerInvariant()
    } finally {
        $process.StartInfo.EnvironmentVariables.Remove('QUYUAN_STORE_PASSWORD')
        $process.Dispose()
        $hash.Dispose()
    }
}

try {
    Write-Host "此工具会把签名库、别名和两个密码加密保存到 GitHub 的 $repo 仓库 production 环境。"
    Write-Host '同名配置将被替换。请先确认只有受信任的发布流程能使用这个环境。'
    $failure = '请先安装 GitHub CLI，重新打开此工具。'
    $gh = (Get-Command gh.exe -CommandType Application).Source
    $failure = '请先运行 gh auth login 登录 github.com。'
    Invoke-QuyuanGitHub 'auth status --hostname github.com'
    $policyError = '无法确认 production 环境可安全配置。请检查管理员权限、已有规则和变量。在 Settings → Environments 中保留审批，仅允许 main 分支部署，再重新运行。'
    $failure = $policyError
    $state = Get-ProductionState
    if ($state -eq 'ready') {
        Write-Host 'production 已仅允许 main 分支部署。原有审批和其他规则将保留。'
    } else {
        Write-Host 'production 不存在或是未限制的空环境。确认后将配置该环境，仅允许 main 分支部署。'
    }

    $failure = '未找到 JDK。请安装 JDK 17 并设置 JAVA_HOME，或使用 Android Studio 自带的 JDK。'
    $keytool = "$env:JAVA_HOME\bin\keytool.exe"
    if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath $keytool -PathType Leaf)) {
        $keytool = "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe"
    }
    if (-not (Test-Path -LiteralPath $keytool -PathType Leaf)) {
        $keytool = (Get-Command keytool.exe -CommandType Application).Source
    }
    $failure = '无法读取所选签名库。'
    Add-Type -AssemblyName System.Windows.Forms
    $picker = New-Object System.Windows.Forms.OpenFileDialog
    try {
        $picker.Title = '选择曲园自习 v1.0.1 原始签名库'
        $picker.Filter = '签名库|*.jks;*.keystore;*.p12;*.pfx;*.pkcs12|所有文件|*.*'
        if ($picker.ShowDialog() -ne 'OK') { Write-Host '已取消。'; exit 1 }
        $file = $picker.FileName
    } finally { $picker.Dispose() }

    # Prevent edits between certificate verification and reading the selected file.
    $stream = [IO.File]::Open($file, 'Open', 'Read', 'Read')
    $failure = '文件为空或编码后超过 GitHub 单项 Secret 的 48 KB 上限。'
    if ($stream.Length -le 0 -or $stream.Length -gt 36864) { throw 'size' }
    $aliasName = Read-Host '输入原签名别名（Key alias）'
    $failure = '别名不能为空、含双引号或以反斜杠结尾。'
    if ([string]::IsNullOrWhiteSpace($aliasName) -or $aliasName.Contains('"') -or $aliasName.EndsWith('\')) { throw 'alias' }
    $failure = '无法导出证书，请检查签名库、别名和签名库密码。'
    $storePass = Read-LocalPassword '输入签名库密码（输入时隐藏）'
    if (-not $storePass) { throw 'password' }
    $actual = Get-QuyuanCertificate $file $aliasName $storePass
    $failure = '证书与曲园自习 v1.0.1 不一致，已停止，未上传任何配置。'
    if ($actual -ne $expected) { throw 'certificate' }
    $failure = '请只选择含本应用一项私钥的签名库。若还有其他条目，请先在本机单独导出原签名条目。'
    if (-not (Confirm-QuyuanEntry $file $storePass)) { throw 'store' }
    Write-Host '已核对 v1.0.1 签名证书，签名库仅含一项。'
    $keyPass = Read-LocalPassword '输入密钥密码（与签名库密码相同可直接回车）'
    if (-not $keyPass) { $keyPass = $storePass }
    $failure = '确认操作中止，未上传。'
    if ((Read-Host "输入 YES 同意上述环境配置并将四项保存到 $repo 的 production 环境，其他输入退出") -cne 'YES') {
        Write-Host '已取消，未上传。'
        exit 1
    }
    $failure = $policyError
    if ((Get-ProductionState) -ne $state) { throw 'environment changed' }
    if ($state -ne 'ready') {
        $failure = '设置 production 的 main 分支限制失败，未上传签名配置。请检查环境规则和管理员权限。'
        $policyBody = '{"deployment_branch_policy":{"custom_branch_policies":true,"protected_branches":false}}'
        Invoke-QuyuanGitHub "api --hostname github.com --method PUT $endpoint --input -" $policyBody
        Invoke-QuyuanGitHub "api --hostname github.com --method POST $endpoint/deployment-branch-policies --input -" '{"type":"branch","name":"main"}'
        if ((Get-ProductionState) -ne 'ready') { throw 'scope check' }
    }
    $failure = '无法读取完整签名库，已停止。'
    $data = New-Object byte[] ([int]$stream.Length)
    $offset = 0
    while ($offset -lt $data.Length) {
        $count = $stream.Read($data, $offset, $data.Length - $offset)
        if (-not $count) { throw 'read' }
        $offset += $count
    }
    $items = [ordered]@{
        ANDROID_KEY_ALIAS = $aliasName
        ANDROID_KEYSTORE_PASSWORD = $storePass
        ANDROID_KEY_PASSWORD = $keyPass
        ANDROID_KEYSTORE_BASE64 = [Convert]::ToBase64String($data)
    }
    foreach ($name in $items.Keys) {
        $failure = "写入 $name 失败。已成功写入 $written 项，请检查 GitHub 权限和网络后重新运行。"
        Invoke-QuyuanGitHub "secret set $name --env production --repo github.com/$repo" -value $items[$name]
        $written++
    }
    Write-Host 'production 已仅允许 main 分支部署。已保存四项签名配置，未触发发布。'
} catch {
    Write-Host $failure -ForegroundColor Red
    exit 1
} finally {
    if ($stream) { $stream.Dispose() }
    if ($data) { [Array]::Clear($data, 0, $data.Length) }
    $items = $null
    $storePass = $null
    $keyPass = $null
}
