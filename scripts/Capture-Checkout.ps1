[CmdletBinding()]
param(
    [ValidateSet('off', '50%', '100%')]
    [string]$Variant = 'off',
    [ValidateSet(12, 24)]
    [int]$Rate = 24,
    [string]$DemoPath = (Join-Path $PSScriptRoot '../../opentelemetry-demo')
)

$ErrorActionPreference = 'Stop'
$demo = (Resolve-Path -LiteralPath $DemoPath).Path
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $jar = 'velma-evaluator/target/velma-evaluator.jar'
    if (!(Test-Path -LiteralPath $jar)) { throw 'Build Velma with .\mvnw.cmd verify first.' }
    $protocol = Get-Content -Raw evaluation/protocol.json | ConvertFrom-Json
    $revision = git -C $demo rev-parse HEAD
    if ($revision -ne $protocol.demo.commit) { throw 'The demo checkout must match evaluation/protocol.json.' }

    $flagDirectory = Join-Path $demo 'src/flagd'
    $flagFile = Join-Path $flagDirectory 'demo.flagd.json'
    $mounts = docker inspect --format '{{json .Mounts}}' flagd | ConvertFrom-Json
    $mounted = $mounts | Where-Object { $_.Destination -eq '/etc/flagd' }
    if ($mounted.Source -ne $flagDirectory) { throw 'Start flagd with the expected demo checkout mounted.' }
    $changed = git -C $demo status --porcelain -- src/flagd/demo.flagd.json
    if ($changed) { throw 'Use a clean demo flag file with fault flags off.' }
    $load = docker inspect --format '{{.State.Running}}' load-generator
    if ($load -ne 'false') { throw 'Stop the demo load-generator before running a controlled capture.' }
    $portInfo = docker port flagd 8016/tcp | Select-Object -First 1
    if (!$portInfo) { throw 'Start the full demo stack first.' }
    $port = $portInfo.Split(':')[-1]

    $state = New-Item -ItemType Directory -Force runner-state
    $labels = docker inspect --format '{{json .Config.Labels}}' flagd | ConvertFrom-Json
    $project = $labels.'com.docker.compose.project'
    if (!$project) { throw 'Cannot identify the Compose project.' }
    $containers = docker ps -q --filter "label=com.docker.compose.project=$project"
    $images = docker inspect --format '{{.Name}} {{.Config.Image}} {{.Image}}' $containers
    if ($LASTEXITCODE) { throw 'Could not inventory demo images.' }
    $digest = (Get-FileHash -LiteralPath $flagFile).Hash
    $manifest = Join-Path $state.FullName ("images-" + [guid]::NewGuid() + ".txt")
    $images | Sort-Object | Set-Content -LiteralPath $manifest -Encoding utf8
    Write-Output "Demo image IDs saved to $manifest"
    try {
        java -jar $jar $demo $port $Variant $Rate
        if ($LASTEXITCODE) { throw 'Checkout capture failed. Check runner output and runner-state.' }
    } finally {
        if ((Get-FileHash -LiteralPath $flagFile).Hash -ne $digest) {
            Write-Warning "Check paymentFailure and the demo flag file at $flagFile before continuing."
        }
    }
} finally {
    Pop-Location
}
