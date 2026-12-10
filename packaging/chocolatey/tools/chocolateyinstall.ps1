$ErrorActionPreference = 'Stop'

# Template: the Chocolatey workflow (.github/workflows/chocolatey.yml) fills in the placeholders
# from the published GitHub release MSI before packing.
$packageArgs = @{
  packageName    = $env:ChocolateyPackageName
  fileType       = 'msi'
  url64bit       = '__URL64__'
  checksum64     = '__SHA256__'
  checksumType64 = 'sha256'
  silentArgs     = '/qn /norestart'
  validExitCodes = @(0, 3010, 1641)
  softwareName   = 'Tuvora*'
}

Install-ChocolateyPackage @packageArgs
