[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$ServerJar,
    [Parameter(Mandatory = $true)][string]$WorkDirectory,
    [string]$JavaExecutable = 'java',
    [string]$PluginJar = (Join-Path $PSScriptRoot '..\RainyLogin\build\libs\RainyLogin-2.0.0.jar'),
    [int]$StartupTimeoutSeconds = 180,
    [int]$ServerPort = 25580,
    [int]$RconPort = 25575,
    [string]$RconPassword = 'rainylogin-smoke',
    [switch]$SeedLegacy
)

# ASCII-only on purpose: works in Windows PowerShell 5.1 without BOM issues.
$ErrorActionPreference = 'Stop'
$ServerJar = (Resolve-Path -LiteralPath $ServerJar).Path
$PluginJar = (Resolve-Path -LiteralPath $PluginJar).Path
if (-not (Test-Path -LiteralPath $WorkDirectory)) {
    New-Item -ItemType Directory -Path $WorkDirectory -Force | Out-Null
}
$WorkDirectory = (Resolve-Path -LiteralPath $WorkDirectory).Path
$pluginsDir = Join-Path $WorkDirectory 'plugins'
$pluginDataDir = Join-Path $pluginsDir 'RainyLogin'
New-Item -ItemType Directory -Path $pluginDataDir -Force | Out-Null

$serverJarInWork = Join-Path $WorkDirectory 'server.jar'
Copy-Item -LiteralPath $ServerJar -Destination $serverJarInWork -Force
Copy-Item -LiteralPath $PluginJar -Destination (Join-Path $pluginsDir 'RainyLogin-2.0.0.jar') -Force
Set-Content -LiteralPath (Join-Path $WorkDirectory 'eula.txt') -Value 'eula=true' -Encoding ASCII

$properties = @(
    'online-mode=false',
    'white-list=false',
    'enforce-secure-profile=false',
    'level-name=world',
    'spawn-monsters=false',
    'spawn-animals=false',
    'spawn-npcs=false',
    'view-distance=2',
    'simulation-distance=2',
    'max-players=2',
    "server-port=$ServerPort",
    'enable-rcon=true',
    "rcon.port=$RconPort",
    "rcon.password=$RconPassword",
    'broadcast-rcon-to-ops=false',
    'motd=RainyLogin smoke test'
)
Set-Content -LiteralPath (Join-Path $WorkDirectory 'server.properties') -Value $properties -Encoding ASCII

if ($SeedLegacy) {
    Set-Content -LiteralPath (Join-Path $pluginDataDir 'player_passwords.yml') -Encoding UTF8 -Value @(
        'Alice:',
        "  password: 'OldPass123'",
        '  uuid: 11111111-1111-1111-1111-111111111111',
        'Bob:',
        "  password: 'BobPass456'",
        '  uuid: 22222222-2222-2222-2222-222222222222'
    )
    Set-Content -LiteralPath (Join-Path $pluginDataDir 'whitelist.yml') -Encoding UTF8 -Value @(
        'whitelist:',
        '- Alice',
        '- Bob'
    )
    Set-Content -LiteralPath (Join-Path $pluginDataDir 'offline-locations.yml') -Encoding UTF8 -Value @(
        'offlineLocations:',
        "  Alice: 'world:1.5:64.0:-2.5:90.0:3.0'"
    )
}

$stdout = Join-Path $WorkDirectory 'console.log'
$stderr = Join-Path $WorkDirectory 'stderr.log'
Remove-Item -LiteralPath $stdout, $stderr -Force -ErrorAction SilentlyContinue
$argString = "-Xms512M -Xmx1024M -Dfile.encoding=UTF-8 -jar `"$serverJarInWork`" nogui"
$process = Start-Process -FilePath $JavaExecutable -ArgumentList $argString `
    -WorkingDirectory $WorkDirectory -RedirectStandardOutput $stdout `
    -RedirectStandardError $stderr -PassThru -WindowStyle Hidden

function Send-RconPacket {
    param($Stream, [int]$Id, [int]$Type, [string]$Body)
    $bodyBytes = [Text.Encoding]::UTF8.GetBytes($Body)
    $memory = New-Object IO.MemoryStream
    $writer = New-Object IO.BinaryWriter($memory)
    $writer.Write([int](10 + $bodyBytes.Length))
    $writer.Write([int]$Id)
    $writer.Write([int]$Type)
    $writer.Write($bodyBytes)
    $writer.Write([byte]0)
    $writer.Write([byte]0)
    $writer.Flush()
    $bytes = $memory.ToArray()
    $Stream.Write($bytes, 0, $bytes.Length)
    $Stream.Flush()
}

function Receive-RconPacket {
    param($Stream)
    $lengthBytes = New-Object byte[] 4
    $offset = 0
    while ($offset -lt 4) {
        $read = $Stream.Read($lengthBytes, $offset, 4 - $offset)
        if ($read -le 0) { throw 'RCON connection closed while reading length' }
        $offset += $read
    }
    $length = [BitConverter]::ToInt32($lengthBytes, 0)
    $payload = New-Object byte[] $length
    $offset = 0
    while ($offset -lt $length) {
        $read = $Stream.Read($payload, $offset, $length - $offset)
        if ($read -le 0) { throw 'RCON connection closed while reading payload' }
        $offset += $read
    }
    return [pscustomobject]@{
        Id   = [BitConverter]::ToInt32($payload, 0)
        Type = [BitConverter]::ToInt32($payload, 4)
        Body = [Text.Encoding]::UTF8.GetString($payload, 8, $length - 10)
    }
}

$client = $null
$stream = $null
$nextId = 10
$failed = $false
try {
    $deadline = (Get-Date).AddSeconds($StartupTimeoutSeconds)
    $connected = $false
    while ((Get-Date) -lt $deadline -and -not $connected) {
        if ($process.HasExited) { throw "Server exited before RCON became ready (exit code $($process.ExitCode))" }
        try {
            $client = New-Object Net.Sockets.TcpClient
            $client.Connect('127.0.0.1', $RconPort)
            $stream = $client.GetStream()
            $stream.ReadTimeout = 15000
            $stream.WriteTimeout = 15000
            $connected = $true
        } catch {
            if ($client -ne $null) { $client.Close() }
            $client = $null
            $stream = $null
            Start-Sleep -Milliseconds 750
        }
    }
    if (-not $connected) { throw "RCON did not become ready within $StartupTimeoutSeconds seconds" }

    Send-RconPacket -Stream $stream -Id 1 -Type 3 -Body $RconPassword
    $authResponse = Receive-RconPacket -Stream $stream
    if ($authResponse.Type -ne 2 -or $authResponse.Id -eq -1) {
        throw 'RCON authentication failed'
    }

    function Invoke-Rcon {
        param([string]$Command)
        $script:nextId++
        $id = $script:nextId
        Send-RconPacket -Stream $script:stream -Id $id -Type 2 -Body $Command
        $response = Receive-RconPacket -Stream $script:stream
        return $response.Body
    }

    # The server may still be finishing plugin initialization right after RCON opens.
    $info = ''
    for ($i = 0; $i -lt 30; $i++) {
        $info = Invoke-Rcon 'rainylogin info'
        if ($info -match 'RainyLogin' -and $info -match 'READY' -and $info -match 'SQLite') { break }
        Start-Sleep -Milliseconds 500
    }
    if ($info -notmatch 'RainyLogin' -or $info -notmatch 'READY' -or $info -notmatch 'SQLite') {
        throw "Unexpected info response: $info"
    }
    Write-Output 'INFO_OK'

    $help = Invoke-Rcon 'rainylogin help'
    if ($help -notmatch '/rainylogin') { throw "Unexpected help response: $help" }
    Write-Output 'HELP_OK'

    $reload = Invoke-Rcon 'rainylogin reload'
    if ([string]::IsNullOrWhiteSpace($reload)) { throw 'Reload returned empty response' }
    Write-Output 'RELOAD_OK'

    # Backup runs asynchronously, so the RCON dispatch response may be empty;
    # wait for the real file and console log instead.
    Invoke-Rcon 'rainylogin backup' | Out-Null

    $hits = 0
    for ($i = 0; $i -lt 20; $i++) {
        $hits = @(Get-ChildItem -LiteralPath (Join-Path $pluginDataDir 'backups') -Filter 'rainylogin-*.db' -ErrorAction SilentlyContinue).Count
        if ($hits -ge 1) { break }
        Start-Sleep -Milliseconds 300
    }
    if ($hits -lt 1) { throw 'Backup file was not created' }
    Write-Output 'BACKUP_OK'
    Write-Output 'BACKUP_FILE_OK'

    if (-not (Test-Path -LiteralPath (Join-Path $pluginDataDir 'playerdata\rainylogin.db'))) {
        throw 'SQLite database file was not created'
    }
    if ($SeedLegacy) {
        if (Test-Path -LiteralPath (Join-Path $pluginDataDir 'player_passwords.yml')) {
            throw 'Legacy player_passwords.yml should be moved after migration'
        }
        $legacyBackups = @(Get-ChildItem -LiteralPath (Join-Path $pluginDataDir 'backups') -Directory -Filter 'legacy-*')
        if ($legacyBackups.Count -lt 1) { throw 'Legacy backup directory missing' }
        if (-not (Test-Path -LiteralPath (Join-Path $legacyBackups[0].FullName 'player_passwords.yml'))) {
            throw 'Legacy backup does not contain player_passwords.yml'
        }
        Write-Output 'LEGACY_MIGRATION_OK'
    }

    try {
        Invoke-Rcon 'stop' | Out-Null
    } catch {
        # Server may close RCON before replying to stop.
    }
    if (-not $process.WaitForExit(60000)) {
        throw 'Server did not stop within 60 seconds'
    }
    $process.Refresh()
    $serverExit = $process.ExitCode
    if ($null -eq $serverExit) { $serverExit = 0 }
    Write-Output "SERVER_EXIT=$serverExit"

    $log = Get-Content -LiteralPath $stdout -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
    if ($log -match 'Exception|ERROR') {
        $errors = ($log -split "`r?`n") | Where-Object { $_ -match 'Exception|ERROR' } | Select-Object -First 20
        Write-Output '--- suspected error lines ---'
        $errors | ForEach-Object { Write-Output $_ }
    }
    if ($log -notmatch 'RainyLogin') {
        throw 'RainyLogin log lines missing from server console'
    }
    Write-Output 'SMOKE_TEST_OK'
} catch {
    $failed = $true
    Write-Output "SMOKE_TEST_FAILED: $($_.Exception.Message)"
    if (Test-Path -LiteralPath $stdout) {
        Write-Output '--- console tail ---'
        Get-Content -LiteralPath $stdout -Encoding UTF8 -Tail 80 | ForEach-Object { Write-Output $_ }
    }
    if (Test-Path -LiteralPath $stderr) {
        Write-Output '--- stderr ---'
        Get-Content -LiteralPath $stderr -Encoding UTF8 -Tail 40 | ForEach-Object { Write-Output $_ }
    }
} finally {
    if ($client -ne $null) {
        try { $client.Close() } catch { }
    }
    if ($process -ne $null -and -not $process.HasExited) {
        try { $process.Kill() } catch { }
    }
}
if ($failed) { exit 1 } else { exit 0 }
