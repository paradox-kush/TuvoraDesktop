# Plain assertions (no Pester needed on the runner); run before every publish in chocolatey.yml.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'choco-moderation-gate.ps1')

function Feed([object[]] $rows) {
  $entries = foreach ($r in $rows) {
    "<entry><m:properties><d:Version>$($r[0])</d:Version><d:IsApproved m:type=`"Edm.Boolean`">$($r[1])</d:IsApproved><d:PackageStatus>$($r[2])</d:PackageStatus></m:properties></entry>"
  }
  '<feed xmlns="http://www.w3.org/2005/Atom" xmlns:m="http://schemas.microsoft.com/ado/2007/08/dataservices/metadata" xmlns:d="http://schemas.microsoft.com/ado/2007/08/dataservices">' + ($entries -join '') + '</feed>'
}
$failures = 0
function Check([string] $name, $actualBlocked, [bool] $expectBlocked) {
  $blocked = [bool] $actualBlocked
  if ($blocked -ne $expectBlocked) { Write-Output "FAIL $name (blocked=$blocked, expected $expectBlocked): $actualBlocked"; $script:failures++ }
  else { Write-Output "ok   $name" }
}

# The 2026-12 state that failed 1.21.0-1.23.0: the only version waits in moderation.
Check 'first version still in moderation blocks'  (Get-ChocoPushBlock (Feed @(,@('1.19.0','false','Exempted')))) $true
Check 'submitted first version blocks'            (Get-ChocoPushBlock (Feed @(,@('1.19.0','false','Submitted')))) $true
Check 'an approved version lets later pushes in'  (Get-ChocoPushBlock (Feed @(@('1.19.0','true','Approved'), @('1.23.0','false','Submitted')))) $false
Check 'approved status alone counts as approved'  (Get-ChocoPushBlock (Feed @(,@('1.19.0','false','Approved')))) $false
Check 'only rejected versions do not block'       (Get-ChocoPushBlock (Feed @(,@('1.19.0','false','Rejected')))) $false
Check 'package not on Chocolatey yet'             (Get-ChocoPushBlock (Feed @())) $false
Check 'unreadable feed leaves it to the push'     (Get-ChocoPushBlock '') $false
if ((Get-ChocoPushBlock (Feed @(,@('1.19.0','false','Exempted')))) -notmatch '1\.19\.0 \(Exempted\)') {
  Write-Output 'FAIL the reason names the pending version'; $failures++
}
if ($failures) { throw "$failures Chocolatey gate check(s) failed" }
