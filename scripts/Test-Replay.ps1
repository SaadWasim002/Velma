[CmdletBinding()]
param([string]$BaseUrl = 'http://127.0.0.1:8090')

$ErrorActionPreference = 'Stop'
$api = "$BaseUrl/v1/incidents"
$ids = Invoke-RestMethod $api
if (!$ids) { throw 'No replay snapshots available.' }

foreach ($id in $ids) {
    $summary = Invoke-RestMethod "$api/$id/replay"
    $snapshot = Invoke-RestMethod "$api/$id"
    if ($summary.incidentId -ne $id -or $snapshot.incidentId -ne $id) {
        throw "Mismatched incident ID for $id"
    }
    foreach ($name in 'reference', 'observation') {
        $window = $snapshot.$name
        $counts = $summary.$name
        if ($counts.requests -ne $window.traces.Count -or $window.metrics.Count -eq 0) {
            throw "Missing traces or metrics for $id $name"
        }
        $payments = $window.traces.spans | Where-Object {
            $_.service -eq 'payment' -and $_.kind -eq 'SERVER'
        }
        $sample = $payments | Where-Object { $_.status -eq 'ERROR' } | Select-Object -First 1
        if (!$sample) { $sample = $payments | Select-Object -First 1 }
        if (!$sample) { throw "No payment evidence for $id $name" }
        $trace = $window.traces | Where-Object { $_.spans.spanId -contains $sample.spanId } | Select-Object -First 1
        $traceUrl = "$api/$id/traces/$($trace.traceId)"
        $storedTrace = Invoke-RestMethod $traceUrl
        $spanUrl = "$traceUrl/spans/$($sample.spanId)"
        $span = Invoke-RestMethod $spanUrl
        if ($storedTrace.traceId -ne $trace.traceId -or $span.spanId -ne $sample.spanId -or
            $span.status -ne $sample.status -or $span.service -ne 'payment') {
            throw "Evidence mismatch at $spanUrl"
        }
        [pscustomobject]@{
            Incident = $id
            Window = $name
            Requests = $counts.requests
            CheckoutErrors = $counts.checkoutErrors
            PaymentErrors = $counts.paymentErrors
            PartialTraces = $counts.partialTraceIds.Count
            Span = $spanUrl
        }
    }
}
