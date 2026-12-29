param([string]$PastaCentral)
$ErrorActionPreference = 'Stop'
$versao = '4.0.14'
$tarefa = 'Seridoplast Central de Operacoes'
$dados = 'C:\Users\ti\AppData\Roaming\Seridoplast\ObservacoesPedidos'
$novo = Join-Path $PSScriptRoot 'Central.exe'
# This script is run from the extracted update/Actions artifact, NOT the production folder.
if (!(Test-Path -LiteralPath $novo -PathType Leaf)) {
    throw 'Central.exe nao encontrado. Baixe o artefato compilado do GitHub Actions ou execute COMPILAR-CENTRAL.cmd antes.'
}
if (!$PastaCentral) { $PastaCentral = (Read-Host 'Informe o caminho da pasta Central de Operacoes em uso no servidor').Trim('"') }
$root = (Resolve-Path -LiteralPath $PastaCentral).Path
$exe = Join-Path $root 'Central.exe'
$cfg = Join-Path $root 'Configuracoes'
$ger = Join-Path $root 'Gerenciar.ps1'
foreach ($file in @($exe,$ger,"$cfg\credenciais.xml","$cfg\central-250.pem","$cfg\central-250-key.pem","$dados\dados.json")) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Arquivo ausente: $file. Nada foi alterado." }
}
if ((Resolve-Path -LiteralPath $novo).Path -eq (Resolve-Path -LiteralPath $exe).Path) { throw 'Extraia a atualizacao em uma pasta separada.' }
$task = Get-ScheduledTask -TaskName $tarefa
if ($task.Actions.Count -ne 1 -or $task.Actions[0].Arguments -notlike "*$root*Gerenciar.ps1*") {
    throw 'A tarefa agendada nao aponta para esta pasta. Nada foi alterado.'
}
$admin = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (!$admin.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Execute o PowerShell como administrador.' }
if ((Read-Host "Atualizar para $versao, fazer backup dos dados e reiniciar a Central? (S/N)") -ne 'S') { return }
$backup = Join-Path $root ('Backups\pre414-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
$swap = $false
function PararCentral {
    Disable-ScheduledTask -TaskName $tarefa | Out-Null
    Stop-ScheduledTask -TaskName $tarefa -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
    Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -eq $exe } | ForEach-Object { Stop-Process -Id $_.ProcessId -ErrorAction Stop }
    Start-Sleep -Seconds 1
    if (@(Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -eq $exe }).Count -ne 0) { throw 'Central ainda em execucao.' }
}
function IniciarCentral {
    Enable-ScheduledTask -TaskName $tarefa | Out-Null
    Start-ScheduledTask -TaskName $tarefa
}
function TestarCentral {
    for ($i=0; $i -lt 40; $i++) {
        Start-Sleep -Seconds 1
        try {
            $procs = @(Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -eq $exe })
            $ports = @(Get-NetTCPConnection -State Listen -LocalPort 8765,8443 -ErrorAction SilentlyContinue | Where-Object { $_.OwningProcess -in $procs.ProcessId })
            if ($ports.LocalPort -contains 8765 -and $ports.LocalPort -contains 8443) {
                $r = Invoke-WebRequest -UseBasicParsing 'http://127.0.0.1:8765/api/admin/state' -TimeoutSec 3
                if ($r.StatusCode -eq 200 -and $r.Headers['X-Seridoplast-Central-Version'] -eq $versao) { return $true }
            }
        } catch {}
    }
    return $false
}
try {
    PararCentral
    New-Item -ItemType Directory -Path $backup -Force | Out-Null
    Copy-Item -LiteralPath $exe -Destination (Join-Path $backup 'Central.exe')
    Copy-Item -LiteralPath $dados -Destination (Join-Path $backup 'Dados') -Recurse -ErrorAction Stop
    if (!(Test-Path -LiteralPath (Join-Path $backup 'Dados\dados.json'))) { throw 'Backup nao validado; atualizacao interrompida.' }
    $swap = $true
    Copy-Item -LiteralPath $novo -Destination $exe -Force
    IniciarCentral
    if (!(TestarCentral)) { throw 'A nova versao nao respondeu nas portas ou nao informou 4.0.14.' }
    Write-Host "Central $versao em funcionamento. Backup: $backup" -ForegroundColor Green
} catch {
    $failure = $_
    try {
        PararCentral
        if ($swap) { Copy-Item -LiteralPath (Join-Path $backup 'Central.exe') -Destination $exe -Force }
        IniciarCentral
        Write-Host 'Executavel anterior preservado/restaurado. Dados e configuracoes mantidos.' -ForegroundColor Yellow
    } catch { Write-Warning "Falha ao restaurar/iniciar: $_. Backup: $backup" }
    throw $failure
}
