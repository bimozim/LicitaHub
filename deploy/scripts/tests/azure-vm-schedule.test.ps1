$ErrorActionPreference = 'Stop'

$scriptPath = Join-Path $PSScriptRoot '../azure-vm-schedule.ps1'
$productionRunbookPath = [System.IO.Path]::GetFullPath($scriptPath)
$runbookPath = Join-Path ([System.IO.Path]::GetTempPath()) ("licitahub-schedule-test-{0}.ps1" -f [guid]::NewGuid())
$runbookContent = Get-Content -LiteralPath $productionRunbookPath -Raw
$deadlineExpression = '$openingDeadlineUtc = [DateTime]::UtcNow.Date.AddHours(10)'
if (-not $runbookContent.Contains($deadlineExpression)) {
    throw 'Production runbook does not contain its fixed 06:00 local readiness deadline.'
}
$testRunbookContent = $runbookContent.Replace($deadlineExpression, '$openingDeadlineUtc = [DateTime]::UtcNow.AddMinutes(30)')
Set-Content -LiteralPath $runbookPath -Value $testRunbookContent -NoNewline
$global:mockPowerState = 'PowerState/deallocated'
$global:mockStartFailure = $false
$global:mockHealthOutput = 'LICITAHUB_HEALTH_OK'
$global:mockStartCalls = 0
$global:mockStopCalls = 0
$global:mockRunCommandCalls = 0

function global:Disable-AzContextAutosave { [CmdletBinding()] param([string] $Scope) }
function global:Connect-AzAccount { [CmdletBinding()] param([switch] $Identity) [pscustomobject]@{ Context = 'synthetic' } }
function global:Set-AzContext { [CmdletBinding()] param([string] $SubscriptionId) }
function global:Get-AzVM {
    [CmdletBinding()]
    param([string] $ResourceGroupName, [string] $Name, [switch] $Status)
    [pscustomobject]@{ Statuses = @([pscustomobject]@{ Code = $global:mockPowerState }) }
}
function global:Start-AzVM {
    [CmdletBinding()]
    param([string] $ResourceGroupName, [string] $Name)
    $global:mockStartCalls++
    if ($global:mockStartFailure) { throw 'synthetic start failure' }
    $global:mockPowerState = 'PowerState/running'
}
function global:Stop-AzVM {
    [CmdletBinding()]
    param([string] $ResourceGroupName, [string] $Name, [switch] $Force)
    $global:mockStopCalls++
    $global:mockPowerState = 'PowerState/deallocated'
}
function global:Invoke-AzVMRunCommand {
    [CmdletBinding()]
    param([string] $ResourceGroupName, [string] $Name, [string] $CommandId, [string] $ScriptString)
    $global:mockRunCommandCalls++
    [pscustomobject]@{ Value = @([pscustomobject]@{ Message = $global:mockHealthOutput }) }
}
function global:Start-Sleep { [CmdletBinding()] param([int] $Seconds) }

function Assert-Equal {
    param([object] $Actual, [object] $Expected, [string] $Message)
    if ($Actual -ne $Expected) { throw "$Message (actual=$Actual; expected=$Expected)" }
    Write-Output "PASS: $Message"
}

$common = @{
    subscriptionid = '00000000-0000-0000-0000-000000000001'
    resourcegroup   = 'synthetic-rg'
    vmname          = 'synthetic-vm'
}

# Starting a deallocated VM reaches the health probe, then repeated starts remain idempotent.
& $runbookPath -action start @common | Out-Null
Assert-Equal $global:mockPowerState 'PowerState/running' 'start transitions a deallocated VM to running'
Assert-Equal $global:mockStartCalls 1 'start issues one control-plane start request'
Assert-Equal $global:mockRunCommandCalls 1 'start checks guest readiness through VM Run Command'

& $runbookPath -action start @common | Out-Null
Assert-Equal $global:mockStartCalls 1 'repeated start does not issue another start request'

& $runbookPath -action deallocate @common | Out-Null
Assert-Equal $global:mockPowerState 'PowerState/deallocated' 'deallocate confirms the deallocated power state'
Assert-Equal $global:mockStopCalls 1 'deallocate issues one stop request'

& $runbookPath -action deallocate @common | Out-Null
Assert-Equal $global:mockStopCalls 1 'repeated deallocate is idempotent'

$global:mockStartFailure = $true
$failedAsExpected = $false
try {
    & $runbookPath -action start @common | Out-Null
}
catch {
    $failedAsExpected = $_.Exception.Message -like '*VM start failed after bounded retries*'
}
Assert-Equal $failedAsExpected $true 'failed start terminates after three controlled attempts'
Assert-Equal $global:mockStartCalls 4 'failed start performs no unbounded retries'
Assert-Equal $global:mockRunCommandCalls 2 'failed start does not run the guest health probe'

$lateRunbookContent = $testRunbookContent.Replace(
    '$openingDeadlineUtc = [DateTime]::UtcNow.AddMinutes(30)',
    '$openingDeadlineUtc = [DateTime]::UtcNow.AddMinutes(-1)'
)
Set-Content -LiteralPath $runbookPath -Value $lateRunbookContent -NoNewline
$global:mockStartFailure = $false
$global:mockPowerState = 'PowerState/deallocated'
$startCallsBeforeLateRun = $global:mockStartCalls
$lateRunRejected = $false
try {
    & $runbookPath -action start @common | Out-Null
}
catch {
    $lateRunRejected = $_.Exception.Message -like '*readiness deadline has passed*'
}
Assert-Equal $lateRunRejected $true 'start runbook rejects a job after the 06:00 local deadline'
Assert-Equal $global:mockStartCalls $startCallsBeforeLateRun 'late start never issues a VM start request'

Remove-Item -LiteralPath $runbookPath -Force
