param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('start', 'deallocate')]
    [string] $action,

    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string] $subscriptionid,

    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string] $resourcegroup,

    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string] $vmname
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

function Get-CurrentPowerState {
    $vm = Get-AzVM -ResourceGroupName $resourcegroup -Name $vmname -Status -ErrorAction Stop
    $state = $vm.Statuses | Where-Object { $_.Code -like 'PowerState/*' } | Select-Object -First 1 -ExpandProperty Code
    if ([string]::IsNullOrWhiteSpace($state)) {
        throw 'Azure did not return a VM power state.'
    }
    return $state.ToLowerInvariant()
}

function Wait-ForPowerState {
    param(
        [Parameter(Mandatory = $true)][string] $Expected,
        [Parameter(Mandatory = $true)][int] $TimeoutSeconds
    )

    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ((Get-CurrentPowerState) -eq $Expected.ToLowerInvariant()) {
            return
        }
        Start-Sleep -Seconds 15
    }
    throw "Timed out waiting for VM state $Expected."
}

function Ensure-Deallocated {
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            $state = Get-CurrentPowerState
            if ($state -eq 'powerstate/deallocated') {
                return
            }
            Stop-AzVM -ResourceGroupName $resourcegroup -Name $vmname -Force -ErrorAction Stop | Out-Null
            Wait-ForPowerState -Expected 'powerstate/deallocated' -TimeoutSeconds 300
            return
        }
        catch {
            if ($attempt -eq 3) {
                throw 'VM deallocation failed or could not be confirmed after bounded retries.'
            }
            Start-Sleep -Seconds (15 * $attempt)
        }
    }
}

Disable-AzContextAutosave -Scope Process | Out-Null
Connect-AzAccount -Identity -ErrorAction Stop | Out-Null
Set-AzContext -SubscriptionId $subscriptionid -ErrorAction Stop | Out-Null

if ($action -eq 'deallocate') {
    Ensure-Deallocated
    Write-Output 'VM state confirmed: Stopped (Deallocated).'
    return
}

$openingDeadlineUtc = [DateTime]::UtcNow.Date.AddHours(10)
if ([DateTime]::UtcNow -ge $openingDeadlineUtc) {
    Ensure-Deallocated
    throw 'The 06:00 local readiness deadline has passed; the VM remains deallocated.'
}

$state = Get-CurrentPowerState
if ($state -ne 'powerstate/running') {
    if ($state -notin @('powerstate/deallocated', 'powerstate/stopped', 'powerstate/starting')) {
        throw "VM is in an unexpected state: $state. Start action was not issued."
    }
    if ($state -ne 'powerstate/starting') {
        $started = $false
        for ($attempt = 1; $attempt -le 3; $attempt++) {
            try {
                Start-AzVM -ResourceGroupName $resourcegroup -Name $vmname -ErrorAction Stop | Out-Null
                $started = $true
                break
            }
            catch {
                $state = Get-CurrentPowerState
                if ($state -in @('powerstate/starting', 'powerstate/running')) {
                    $started = $true
                    break
                }
                if ($attempt -eq 3) {
                    throw 'VM start failed after bounded retries.'
                }
                Start-Sleep -Seconds (15 * $attempt)
            }
        }
        if (-not $started) {
            throw 'VM start could not be confirmed.'
        }
    }
    $remainingSeconds = [math]::Floor(($openingDeadlineUtc - [DateTime]::UtcNow).TotalSeconds)
    try {
        if ($remainingSeconds -le 0) {
            throw 'The 06:00 local readiness deadline elapsed while starting the VM.'
        }
        Wait-ForPowerState -Expected 'powerstate/running' -TimeoutSeconds $remainingSeconds
    }
    catch {
        try {
            Ensure-Deallocated
        }
        catch {
            throw 'VM start did not complete before the readiness deadline and deallocation could not be confirmed; operator intervention is required.'
        }
        throw 'VM did not reach Running before the 06:00 local readiness deadline; it was deallocated.'
    }
}

# Probe only through Azure VM Run Command. The public HTTP/HTTPS rules stay closed.
# This endpoint requires the Azure Linux VM Agent and the service to be fully healthy.
$probe = @'
set -eu
if ! systemctl is-active --quiet licitahub-compose.service; then
  systemctl is-active --quiet licitahub-private-homologation.service
fi
if ! curl --fail --silent --show-error --max-time 5 http://127.0.0.1:18080/healthz >/dev/null 2>&1; then
  curl --fail --silent --show-error --max-time 5 http://127.0.0.1/healthz >/dev/null
fi
printf 'LICITAHUB_HEALTH_OK\n'
'@
$healthDeadline = $openingDeadlineUtc
$healthy = $false
while ([DateTime]::UtcNow -lt $healthDeadline) {
    try {
        $result = Invoke-AzVMRunCommand `
            -ResourceGroupName $resourcegroup `
            -Name $vmname `
            -CommandId 'RunShellScript' `
            -ScriptString $probe `
            -ErrorAction Stop
        $output = ($result.Value | ForEach-Object { $_.Message }) -join "`n"
        if ($output -match 'LICITAHUB_HEALTH_OK') {
            $healthy = $true
            break
        }
    }
    catch {
        # A retry is safe: the probe is read-only and does not change guest state.
    }
    Start-Sleep -Seconds 30
}

if (-not $healthy) {
    try {
        Ensure-Deallocated
    }
    catch {
        throw 'Health check failed and automatic deallocation could not be confirmed; operator intervention is required.'
    }
    throw 'Health check did not pass before the 06:00 local opening; VM was deallocated.'
}

Write-Output 'VM and LicitaHub health confirmed before the scheduled opening.'
