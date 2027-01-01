param(
    [Parameter(Mandatory=$true)][string]$NdkRoot,
    [string]$GoExe = 'go'
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$toolchain = Join-Path $NdkRoot 'toolchains/llvm/prebuilt/windows-x86_64'
if (-not (Test-Path -LiteralPath (Join-Path $toolchain 'bin/clang.exe'))) { $toolchain = $NdkRoot }
$clang = (Resolve-Path -LiteralPath (Join-Path $toolchain 'bin/clang.exe')).Path.Replace('\','/')
$sysroot = (Resolve-Path -LiteralPath (Join-Path $toolchain 'sysroot')).Path.Replace('\','/')
$upstream = Join-Path $projectRoot 'upstream/mihomo'
if (-not (Test-Path -LiteralPath (Join-Path $upstream 'adapter/outbound/tailscale.go'))) { throw 'Fetch the pinned Mihomo source first.' }
# Restore the earlier patch shape before idempotently checking the base overlays.
$allPortPatch = Join-Path $projectRoot 'native/overlay/all-port-inbound.patch'
& git -C $upstream apply --unidiff-zero --reverse --check $allPortPatch 2>$null
if ($LASTEXITCODE -eq 0) {
    & git -C $upstream apply --unidiff-zero --reverse $allPortPatch
    if ($LASTEXITCODE -ne 0) { throw 'Could not prepare the all-port overlay.' }
}
Copy-Item -LiteralPath (Join-Path $projectRoot 'native/overlay/onetunnel_tailscale.go') -Destination (Join-Path $upstream 'adapter/outbound/onetunnel_tailscale.go')
Copy-Item -LiteralPath (Join-Path $projectRoot 'native/overlay/onetunnel_tailscale_test.go') -Destination (Join-Path $upstream 'adapter/outbound/onetunnel_tailscale_test.go')
foreach ($obsolete in @('onetunnel_tailscale_forward.go', 'onetunnel_tailscale_forward_test.go')) {
    $obsoletePath = Join-Path $upstream ('adapter/outbound/' + $obsolete)
    if (Test-Path -LiteralPath $obsoletePath) { Remove-Item -LiteralPath $obsoletePath }
}
foreach ($overlay in @('onetunnel_forward.go', 'onetunnel_forward_test.go', 'onetunnel_forward_all.go', 'onetunnel_forward_all_test.go', 'onetunnel_packet.go', 'onetunnel_wireguard.go', 'onetunnel_wireguard_test.go', 'onetunnel_tailscale_all_test.go', 'onetunnel_inbound_parser_test.go')) {
    Copy-Item -LiteralPath (Join-Path $projectRoot ('native/overlay/' + $overlay)) -Destination (Join-Path $upstream ('adapter/outbound/' + $overlay))
}
foreach ($patchName in @('activity.patch', 'android-vpnservice.patch', 'tailscale-inbound.patch', 'wireguard-inbound.patch', 'all-port-inbound.patch')) {
$patch = Join-Path $projectRoot ('native/overlay/' + $patchName)
& git -C $upstream apply --unidiff-zero --reverse --check $patch 2>$null
if ($LASTEXITCODE -ne 0) {
    & git -C $upstream apply --unidiff-zero --check $patch
    if ($LASTEXITCODE -ne 0) { throw 'Pinned Android source does not match the OneTunnel patch.' }
    & git -C $upstream apply --unidiff-zero $patch
    if ($LASTEXITCODE -ne 0) { throw 'Could not apply Android VpnService integration patch.' }
}
}
$output = Join-Path $projectRoot 'client/app/src/main/jniLibs/arm64-v8a/libonetunnel.so'
New-Item -ItemType Directory -Force -Path (Split-Path $output) | Out-Null
$variables = @('GOOS','GOARCH','CGO_ENABLED','CC','CGO_CFLAGS','CGO_LDFLAGS','GOMAXPROCS','GOMEMLIMIT','GOTOOLCHAIN')
$previous = @{}
foreach ($name in $variables) { $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }
try {
    $env:GOOS='android'; $env:GOARCH='arm64'; $env:CGO_ENABLED='1'; $env:GOTOOLCHAIN='local'
    $env:CC='"' + $clang + '" --target=aarch64-linux-android26 "--sysroot=' + $sysroot + '"'
    $env:CGO_CFLAGS=''
    $env:CGO_LDFLAGS='-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384'
    $env:GOMAXPROCS='4'; $env:GOMEMLIMIT='2GiB'
    & $GoExe -C (Join-Path $projectRoot 'native') build -mod=mod -buildvcs=false -p 2 -trimpath '-tags=with_gvisor,onetunnel,no_easytier,no_zerotier' -buildmode=c-shared '-ldflags=-s -w' -o $output .
    if ($LASTEXITCODE -ne 0) { throw 'Native build failed.' }
    Write-Output "Built $output"
} finally {
    foreach ($name in $variables) { [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process') }
}
