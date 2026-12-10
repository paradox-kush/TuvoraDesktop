# Decides whether a Chocolatey push can be accepted right now.
#
# Chocolatey's community repository refuses (403 Forbidden) every new version of a package that has
# no approved version yet while an earlier version is still in moderation. Tuvora hit this from 1.21.0
# on: 1.19.0 sat in the moderation queue, so every release's push failed with a bare 403.
# The decision is a pure function of the package's version feed, so it is tested on fixtures in
# choco-moderation-gate.Tests.ps1 without the network.

function Get-ChocoPushBlock {
  # Returns $null when a push can go through, else the reason it would be refused.
  param([Parameter(Mandatory)][AllowEmptyString()][string] $FeedXml)

  if (-not $FeedXml.Trim()) { return $null }
  [xml] $feed = $FeedXml
  $ns = New-Object System.Xml.XmlNamespaceManager($feed.NameTable)
  $ns.AddNamespace('a', 'http://www.w3.org/2005/Atom')
  $ns.AddNamespace('m', 'http://schemas.microsoft.com/ado/2007/08/dataservices/metadata')
  $ns.AddNamespace('d', 'http://schemas.microsoft.com/ado/2007/08/dataservices')

  $versions = foreach ($p in $feed.SelectNodes('//a:entry/m:properties', $ns)) {
    [pscustomobject]@{
      Version  = $p.SelectSingleNode('d:Version', $ns).InnerText
      Approved = $p.SelectSingleNode('d:IsApproved', $ns).InnerText -eq 'true'
      Status   = $p.SelectSingleNode('d:PackageStatus', $ns).InnerText
    }
  }
  if ($versions | Where-Object { $_.Approved -or $_.Status -eq 'Approved' }) { return $null }

  $pending = @($versions | Where-Object { $_.Status -notin @('Rejected', 'Unknown', '') })
  if (-not $pending) { return $null }
  $list = ($pending | ForEach-Object { "$($_.Version) ($($_.Status))" }) -join ', '
  return "no version of the package is approved yet and $list is still in moderation; Chocolatey refuses new versions until it is approved"
}

function Get-ChocoFeed {
  # The package's version feed, or '' when it cannot be read (the push then decides).
  param([Parameter(Mandatory)][string] $PackageId)
  $uri = "https://community.chocolatey.org/api/v2/FindPackagesById()?id='$PackageId'"
  try { return (Invoke-WebRequest -Uri $uri -MaximumRetryCount 3 -RetryIntervalSec 5 -TimeoutSec 60).Content }
  catch { Write-Host "::warning::Could not read the Chocolatey feed ($($_.Exception.Message)); trying the push anyway"; return '' }
}
