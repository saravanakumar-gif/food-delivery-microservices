$ErrorActionPreference = "Stop"

$project = "food-delivery-e2e"
$composeFile = Join-Path $PSScriptRoot "compose.yaml"
$emptyEnvFile = Join-Path $PSScriptRoot "empty.env"
$script:ComposePrefix = @(
    "compose",
    "--project-directory", $PSScriptRoot,
    "--env-file", $emptyEnvFile,
    "-p", $project,
    "-f", $composeFile
)
$script:ProjectResourcesOwned = $false

function Invoke-Docker {
    param([string[]]$Arguments)
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = & docker @Arguments 2>&1
        $exitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previousPreference
    }
    if ($exitCode -ne 0) {
        $diagnostic = ($output | Select-Object -Last 12 | ForEach-Object { "$_" }) -join "`n"
        throw "Docker command failed with exit code $exitCode. Bounded output: $diagnostic"
    }
    return $output
}

function Invoke-Compose {
    param([string[]]$Arguments)
    return Invoke-Docker -Arguments (@($script:ComposePrefix) + $Arguments)
}

function Get-RandomHex {
    param([int]$ByteCount = 32)
    $bytes = New-Object byte[] $ByteCount
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($bytes)
    } finally {
        $generator.Dispose()
    }
    return [BitConverter]::ToString($bytes).Replace("-", "")
}

function Get-ExistingContainerSnapshot {
    param([string[]]$Names)
    $snapshot = @{}
    foreach ($name in $Names) {
        $line = & docker inspect --format '{{.Id}}|{{.Image}}|{{.State.Status}}|{{.State.StartedAt}}|{{.RestartCount}}' $name 2>$null
        if ($LASTEXITCODE -eq 0) {
            $fields = "$line" -split "\|"
            $snapshot[$name] = "$($fields[0])|$($fields[1])|$($fields[2])|$($fields[3])|$($fields[4])"
        } else {
            $snapshot[$name] = "NOT_FOUND"
        }
    }
    return $snapshot
}

function Assert-ExistingContainerIdentityUnchanged {
    param($Before, [string[]]$Names)
    $after = Get-ExistingContainerSnapshot -Names $Names
    foreach ($name in $Names) {
        $beforeFields = "$($Before[$name])" -split "\|"
        $afterFields = "$($after[$name])" -split "\|"
        if ($beforeFields[0] -ne $afterFields[0] -or $beforeFields[1] -ne $afterFields[1]) {
            throw "Existing container identity or image changed for $name; aborting."
        }
    }
}

function Get-ExistingContainerRuntimeDrift {
    param($Before, [string[]]$Names)
    $after = Get-ExistingContainerSnapshot -Names $Names
    $changed = @()
    foreach ($name in $Names) {
        if ($Before[$name] -ne $after[$name]) {
            $changed += $name
        }
    }
    return ,$changed
}

function Get-LiveKafkaBaseline {
    $offsetText = Invoke-Docker -Arguments @(
        "exec", "kafka", "/opt/kafka/bin/kafka-get-offsets.sh",
        "--bootstrap-server", "localhost:9092",
        "--topic", "order-events", "--time", "-1"
    )
    $offsetLine = @($offsetText | Where-Object { "$_" -match "^order-events:0:\d+$" }) | Select-Object -First 1
    if (-not $offsetLine) {
        throw "Could not read the live order-events partition end offset."
    }
    $offset = [int](("$offsetLine" -split ":")[2])

    $groupText = Invoke-Docker -Arguments @(
        "exec", "kafka", "/opt/kafka/bin/kafka-consumer-groups.sh",
        "--bootstrap-server", "localhost:9092",
        "--describe", "--group", "notification-group"
    )
    $memberLine = @($groupText | Where-Object {
        "$_" -match "^notification-group\s+order-events\s+0\s+"
    }) | Select-Object -First 1
    if (-not $memberLine) {
        throw "Could not confirm the live notification-group member baseline."
    }
    $memberFields = "$memberLine" -split "\s+"
    return @{
        Offset = $offset
        GroupLine = "$memberLine".Trim()
        ConsumerId = $memberFields[6]
    }
}

function Assert-LiveKafkaUnchanged {
    param($Before)
    $after = Get-LiveKafkaBaseline
    if ($Before.Offset -ne $after.Offset -or $Before.ConsumerId -ne $after.ConsumerId) {
        throw "Live Kafka topic offset or notification-group membership changed."
    }
}

function Get-ComposeContainer {
    param([string]$Service)
    $id = (Invoke-Compose -Arguments @("ps", "-q", $Service) | Select-Object -First 1).ToString().Trim()
    if (-not $id) {
        throw "Test service container is missing: $Service"
    }
    $raw = Invoke-Docker -Arguments @("inspect", $id)
    $jsonText = $raw -join "`n"
    $parsed = ConvertFrom-Json $jsonText
    return ,$parsed[0]
}

function Get-ContainerEnvironment {
    param($Container)
    $environment = @{}
    foreach ($entry in $Container.Config.Env) {
        $parts = "$entry" -split "=", 2
        if ($parts.Length -eq 2) {
            $environment[$parts[0]] = $parts[1]
        }
    }
    return $environment
}

function Assert-NoPublishedPorts {
    param($Container, [string]$Service)
    $bindings = $Container.HostConfig.PortBindings
    if ($null -ne $bindings) {
        foreach ($property in $bindings.PSObject.Properties) {
            if ($null -ne $property.Value -and @($property.Value).Count -gt 0) {
                throw "$Service has a host port binding."
            }
        }
    }
    foreach ($property in $Container.NetworkSettings.Ports.PSObject.Properties) {
        foreach ($binding in @($property.Value)) {
            if ($binding -and $binding.HostPort) {
                throw "$Service has a published host port."
            }
        }
    }
}

function Assert-OnlyIsolatedNetwork {
    param($Container, [string]$Service)
    $networkNames = @($Container.NetworkSettings.Networks.PSObject.Properties.Name)
    if ($networkNames.Count -ne 1 -or $networkNames[0] -ne "food-delivery-e2e_private") {
        throw "$Service is attached to an unexpected Docker network."
    }
}

function Assert-TestServiceConfiguration {
    $order = Get-ComposeContainer -Service "e2e-order"
    $orderEnv = Get-ContainerEnvironment -Container $order
    $expectedOrder = @{
        SPRING_DATASOURCE_URL = "jdbc:postgresql://e2e-postgres:5432/order_service_db"
        SPRING_DATASOURCE_USERNAME = "e2e"
        SPRING_KAFKA_BOOTSTRAP_SERVERS = "e2e-kafka:9092"
        APP_KAFKA_TOPICS_ORDEREVENTS = "order-events-e2e-test"
        EUREKA_CLIENT_SERVICEURL_DEFAULTZONE = "http://e2e-eureka:8571/eureka/"
    }
    foreach ($key in $expectedOrder.Keys) {
        if ($orderEnv[$key] -ne $expectedOrder[$key]) {
            throw "Order Service isolation setting mismatch: $key."
        }
    }
    if (-not $orderEnv.JWT_SECRET -or $orderEnv.JWT_SECRET -ne $env:E2E_JWT_SECRET) {
        throw "Order Service test JWT secret is missing or mismatched."
    }
    if (-not $orderEnv.INTERNAL_SERVICE_TOKEN -or
        $orderEnv.INTERNAL_SERVICE_TOKEN -ne $env:E2E_INTERNAL_SERVICE_TOKEN) {
        throw "Order Service test internal token is missing or mismatched."
    }
    Assert-NoPublishedPorts -Container $order -Service "e2e-order"
    Assert-OnlyIsolatedNetwork -Container $order -Service "e2e-order"

    $notification = Get-ComposeContainer -Service "e2e-notification"
    $notificationEnv = Get-ContainerEnvironment -Container $notification
    $expectedNotification = @{
        SPRING_KAFKA_BOOTSTRAP_SERVERS = "e2e-kafka:9092"
        APP_KAFKA_TOPICS_ORDEREVENTS = "order-events-e2e-test"
        SPRING_KAFKA_CONSUMER_GROUPID = "notification-e2e-test-group"
        SPRING_KAFKA_CONSUMER_AUTO_OFFSET_RESET = "earliest"
        EUREKA_CLIENT_SERVICEURL_DEFAULTZONE = "http://e2e-eureka:8571/eureka/"
        EUREKA_CLIENT_REGISTER_WITH_EUREKA = "false"
        EUREKA_CLIENT_FETCH_REGISTRY = "false"
    }
    foreach ($key in $expectedNotification.Keys) {
        if ($notificationEnv[$key] -ne $expectedNotification[$key]) {
            throw "Notification Service isolation setting mismatch: $key."
        }
    }
    Assert-NoPublishedPorts -Container $notification -Service "e2e-notification"
    Assert-OnlyIsolatedNetwork -Container $notification -Service "e2e-notification"

    foreach ($service in @("e2e-user-stub", "e2e-restaurant-stub")) {
        $container = Get-ComposeContainer -Service $service
        $environment = Get-ContainerEnvironment -Container $container
        if ($environment.EUREKA_CLIENT_SERVICEURL_DEFAULTZONE -ne "http://e2e-eureka:8571/eureka/") {
            throw "$service is configured to use an unexpected Eureka server."
        }
        Assert-NoPublishedPorts -Container $container -Service $service
        Assert-OnlyIsolatedNetwork -Container $container -Service $service
    }

    $postgres = Get-ComposeContainer -Service "e2e-postgres"
    $postgresEnv = Get-ContainerEnvironment -Container $postgres
    if ($postgresEnv.POSTGRES_DB -ne "order_service_db" -or $postgresEnv.POSTGRES_USER -ne "e2e") {
        throw "The isolated PostgreSQL target is not configured as expected."
    }
    Assert-NoPublishedPorts -Container $postgres -Service "e2e-postgres"
    Assert-OnlyIsolatedNetwork -Container $postgres -Service "e2e-postgres"

    $kafka = Get-ComposeContainer -Service "e2e-kafka"
    $kafkaEnv = Get-ContainerEnvironment -Container $kafka
    if ($kafkaEnv.KAFKA_ADVERTISED_LISTENERS -ne "PLAINTEXT://e2e-kafka:9092") {
        throw "The isolated Kafka advertised listener is unexpected."
    }
    Assert-NoPublishedPorts -Container $kafka -Service "e2e-kafka"
    Assert-OnlyIsolatedNetwork -Container $kafka -Service "e2e-kafka"

    $eureka = Get-ComposeContainer -Service "e2e-eureka"
    Assert-NoPublishedPorts -Container $eureka -Service "e2e-eureka"
    Assert-OnlyIsolatedNetwork -Container $eureka -Service "e2e-eureka"

    $client = Get-ComposeContainer -Service "e2e-test-client"
    $clientEnv = Get-ContainerEnvironment -Container $client
    if ($clientEnv.E2E_ORDER_URL -ne "http://e2e-order:8085" -or
        $clientEnv.E2E_EUREKA_URL -ne "http://e2e-eureka:8571/eureka") {
        throw "The test client points to an unexpected service endpoint."
    }
    Assert-NoPublishedPorts -Container $client -Service "e2e-test-client"
    Assert-OnlyIsolatedNetwork -Container $client -Service "e2e-test-client"
}

function Wait-ForHealthy {
    param([string[]]$Services, [int]$TimeoutSeconds = 300)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $ready = $true
        foreach ($service in $Services) {
            $container = Get-ComposeContainer -Service $service
            if ($container.State.Status -ne "running" -or
                $container.State.Health.Status -ne "healthy") {
                $ready = $false
                break
            }
        }
        if ($ready) {
            return
        }
        Start-Sleep -Seconds 3
    } while ((Get-Date) -lt $deadline)
    throw "Timed out waiting for isolated infrastructure health checks."
}

function Get-ProjectResourceIds {
    $ids = @(& docker ps -aq --filter "label=com.docker.compose.project=$project")
    if ($LASTEXITCODE -ne 0) {
        throw "Could not inspect containers for the isolated Compose project."
    }
    return $ids | Where-Object { "$_".Trim() }
}

function Write-BoundedFailureLogs {
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
    foreach ($name in @(
        "food-delivery-e2e-e2e-postgres-1",
        "food-delivery-e2e-e2e-eureka-1",
        "food-delivery-e2e-e2e-user-stub-1",
        "food-delivery-e2e-e2e-restaurant-stub-1",
        "food-delivery-e2e-e2e-test-client-1",
        "food-delivery-e2e-e2e-kafka-1",
        "food-delivery-e2e-e2e-order-1",
        "food-delivery-e2e-e2e-notification-1"
    )) {
        $ids = @(& docker ps -aq --filter "name=$name" 2>$null)
        if ($ids.Count -gt 0) {
            $logs = & docker logs --tail 120 $name 2>&1
            $matches = @($logs | Where-Object {
                "$_" -match "ERROR|Exception|Kafka|order-events|bootstrap"
            } | Select-Object -Last 20)
            if ($matches.Count -gt 0) {
                Write-Output "Bounded diagnostic log lines from ${name}:"
                $matches | ForEach-Object { Write-Output "$_" }
            }
        }
    }
    } finally {
        $ErrorActionPreference = $previousPreference
    }
}

$existingNames = @(
    "postgres", "kafka", "eureka-server", "order-service", "notification-service",
    "payment-service", "user-service", "restaurant-service", "api-gateway"
)

try {
    $existingProjectContainers = Get-ProjectResourceIds
    $existingProjectNetwork = @(& docker network ls -q --filter "name=^food-delivery-e2e_private$")
    $existingProjectVolume = @(& docker volume ls -q --filter "name=^food-delivery-e2e_pgdata$")
    if ($existingProjectContainers.Count -gt 0 -or
        $existingProjectNetwork.Count -gt 0 -or
        $existingProjectVolume.Count -gt 0) {
        throw "A food-delivery-e2e resource already exists; refusing to reuse or clean it."
    }

    $env:E2E_DB_PASSWORD = Get-RandomHex
    $jwtBytes = New-Object byte[] 32
    $jwtGenerator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $jwtGenerator.GetBytes($jwtBytes)
    } finally {
        $jwtGenerator.Dispose()
    }
    $env:E2E_JWT_SECRET = [Convert]::ToBase64String($jwtBytes)
    $env:E2E_INTERNAL_SERVICE_TOKEN = Get-RandomHex
    $env:E2E_CUSTOMER_ID = [guid]::NewGuid().ToString()
    $env:E2E_ADDRESS_ID = [guid]::NewGuid().ToString()
    $env:E2E_RESTAURANT_ID = [guid]::NewGuid().ToString()
    $env:E2E_MENU_ITEM_ID = [guid]::NewGuid().ToString()
    $env:E2E_RESTAURANT_OWNER_ID = [guid]::NewGuid().ToString()

    Invoke-Compose -Arguments @("config", "-q") | Out-Null
    Write-Output "Compose syntax and interpolation validation: PASS"

    $containerBaseline = Get-ExistingContainerSnapshot -Names $existingNames
    $liveKafkaBaseline = Get-LiveKafkaBaseline
    if ($liveKafkaBaseline.Offset -ne 0) {
        throw "Live order-events offset baseline is unexpected; refusing to continue."
    }
    Write-Output "Live Kafka baseline recorded: order-events partition 0 end offset $($liveKafkaBaseline.Offset); notification-group member recorded."

    $script:ProjectResourcesOwned = $true
    Invoke-Compose -Arguments @("build", "e2e-eureka", "e2e-user-stub", "e2e-restaurant-stub", "e2e-order", "e2e-notification", "e2e-test-client")
    Assert-ExistingContainerIdentityUnchanged -Before $containerBaseline -Names $existingNames

    Invoke-Compose -Arguments @(
        "up", "-d", "e2e-postgres", "e2e-kafka", "e2e-eureka",
        "e2e-user-stub", "e2e-restaurant-stub", "e2e-test-client"
    ) | Out-Null
    Wait-ForHealthy -Services @("e2e-postgres", "e2e-kafka", "e2e-eureka")

    $kafkaBeforeOrder = Get-ComposeContainer -Service "e2e-kafka"
    Assert-NoPublishedPorts -Container $kafkaBeforeOrder -Service "e2e-kafka"
    Assert-OnlyIsolatedNetwork -Container $kafkaBeforeOrder -Service "e2e-kafka"
    $kafkaBeforeOrderEnv = Get-ContainerEnvironment -Container $kafkaBeforeOrder
    if ($kafkaBeforeOrderEnv.KAFKA_ADVERTISED_LISTENERS -ne "PLAINTEXT://e2e-kafka:9092") {
        throw "The isolated Kafka advertised listener is unexpected."
    }
    Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-topics.sh",
        "--bootstrap-server", "localhost:9092",
        "--create", "--topic", "order-events-e2e-test",
        "--partitions", "1", "--replication-factor", "1"
    ) | Out-Null
    Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-test-client", "java", "-jar", "/app/e2e-client.jar", "--check-registry"
    ) | Out-Null

    Invoke-Compose -Arguments @("up", "-d", "e2e-order") | Out-Null
    Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-test-client", "java", "-jar", "/app/e2e-client.jar", "--check-order"
    ) | Out-Null

    $orderEnvContainer = Get-ComposeContainer -Service "e2e-order"
    $orderEnv = Get-ContainerEnvironment -Container $orderEnvContainer
    $expectedOrderConfig = @{
        SPRING_DATASOURCE_URL = "jdbc:postgresql://e2e-postgres:5432/order_service_db"
        SPRING_KAFKA_BOOTSTRAP_SERVERS = "e2e-kafka:9092"
        APP_KAFKA_TOPICS_ORDEREVENTS = "order-events-e2e-test"
        EUREKA_CLIENT_SERVICEURL_DEFAULTZONE = "http://e2e-eureka:8571/eureka/"
    }
    foreach ($key in $expectedOrderConfig.Keys) {
        if ($orderEnv[$key] -ne $expectedOrderConfig[$key]) {
            throw "Order Service effective isolation setting mismatch: $key."
        }
    }
    if ($orderEnv.SPRING_DATASOURCE_PASSWORD -ne $env:E2E_DB_PASSWORD -or
        $orderEnv.JWT_SECRET -ne $env:E2E_JWT_SECRET) {
        throw "Order Service test-only credentials are missing or mismatched."
    }
    Assert-NoPublishedPorts -Container $orderEnvContainer -Service "e2e-order"
    Assert-OnlyIsolatedNetwork -Container $orderEnvContainer -Service "e2e-order"
    Assert-ExistingContainerIdentityUnchanged -Before $containerBaseline -Names $existingNames
    Assert-LiveKafkaUnchanged -Before $liveKafkaBaseline
    Write-Output "Order Service database, Kafka, topic, Eureka, JWT, private network, and no-host-port checks: PASS"

    $topicList = Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-topics.sh",
        "--bootstrap-server", "localhost:9092", "--list"
    )
    $listedTopics = @($topicList | ForEach-Object { "$_".Trim() } | Where-Object { $_ })
    if ($listedTopics.Count -ne 1 -or $listedTopics[0] -ne "order-events-e2e-test") {
        throw "Isolated Kafka contains unexpected topics: $($listedTopics -join ', ')"
    }
    $topicDescription = Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-topics.sh",
        "--bootstrap-server", "localhost:9092", "--describe", "--topic", "order-events-e2e-test"
    )
    if (($topicDescription -join "`n") -notmatch "Topic:\s+order-events-e2e-test") {
        throw "The expected isolated Kafka topic cannot be described."
    }

    $initialGroupText = Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-consumer-groups.sh",
        "--bootstrap-server", "localhost:9092", "--list"
    )
    if ($initialGroupText -contains "notification-e2e-test-group") {
        throw "Isolated notification group already exists before the consumer starts."
    }

    Invoke-Compose -Arguments @("up", "-d", "e2e-notification") | Out-Null
    $notificationDeadline = (Get-Date).AddSeconds(120)
    $notificationReady = $false
    do {
        $groupState = Invoke-Compose -Arguments @(
            "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-consumer-groups.sh",
            "--bootstrap-server", "localhost:9092", "--describe",
            "--group", "notification-e2e-test-group", "--members", "--verbose"
        )
        $groupStateText = $groupState -join "`n"
        $groupMemberRows = @($groupState | Where-Object {
            "$_" -match "consumer-notification-e2e-test-group-1"
        })
        if ($groupMemberRows.Count -eq 1 -and
            $groupMemberRows[0] -match "order-events-e2e-test:0") {
            $notificationReady = $true
            break
        }
        Start-Sleep -Seconds 3
    } while ((Get-Date) -lt $notificationDeadline)
    if (-not $notificationReady) {
        throw "Notification did not join the isolated consumer group."
    }

    Assert-TestServiceConfiguration
    if ($groupMemberRows.Count -ne 1 -or
        $groupMemberRows[0] -notmatch "order-events-e2e-test:0" -or
        $groupStateText -match "(?m)\border-events:0\b|notification-group") {
        throw "Isolated notification group membership could not be bounded to one consumer."
    }
    Assert-ExistingContainerIdentityUnchanged -Before $containerBaseline -Names $existingNames
    Assert-LiveKafkaUnchanged -Before $liveKafkaBaseline
    Write-Output "Isolation preflight before POST (private network, no host ports, test-only DB/Kafka/Eureka/topic/group): PASS"
    Write-Output "Notification joined only notification-e2e-test-group; no request has been submitted yet."

    $postOutput = Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-test-client", "java", "-jar", "/app/e2e-client.jar"
    )
    $postLine = @($postOutput | Where-Object { "$_" -match '"post":' } | Select-Object -Last 1)
    if (-not $postLine) {
        throw "Order submission result was not emitted; do not retry. Inspect isolated DB and topic."
    }
    $postResult = "$postLine" | ConvertFrom-Json
    $orderId = $postResult.order_id
    Write-Output "Single API request result: post=$($postResult.post), HTTP=$($postResult.http_status), retried=$($postResult.retried)"

    $dbRows = Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-postgres", "psql", "-U", "e2e",
        "-d", "order_service_db", "-At",
        "-c", "SELECT id::text || '|' || customer_id::text || '|' || customer_name || '|' || restaurant_name || '|' || payment_method::text FROM orders WHERE customer_id = '$($env:E2E_CUSTOMER_ID)'"
    )
    if ($dbRows.Count -ne 1) {
        throw "Expected exactly one persisted synthetic order row; found $($dbRows.Count)."
    }
    $dbFields = "$($dbRows[0])" -split "\|"
    if (-not $orderId) {
        $orderId = $dbFields[0]
    }
    if ($dbFields[0] -ne $orderId -or
        $dbFields[1] -ne $env:E2E_CUSTOMER_ID -or
        $dbFields[2] -ne "E2E Synthetic Customer" -or
        $dbFields[3] -ne "E2E Test Restaurant" -or
        $dbFields[4] -ne "CASH_ON_DELIVERY") {
        throw "Persisted synthetic order does not match the one submitted."
    }
    Write-Output "Isolated PostgreSQL persistence: PASS (one matching synthetic order)"

    $topicOffsets = Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-get-offsets.sh",
        "--bootstrap-server", "localhost:9092",
        "--topic", "order-events-e2e-test", "--time", "-1"
    )
    $testOffsetLine = @($topicOffsets | Where-Object { "$_" -match "^order-events-e2e-test:0:\d+$" } | Select-Object -First 1)
    if (-not $testOffsetLine -or [int](("$testOffsetLine" -split ":")[2]) -ne 1) {
        throw "Expected exactly one record in the isolated Kafka topic."
    }

    $eventText = Invoke-Compose -Arguments @(
        "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-console-consumer.sh",
        "--bootstrap-server", "localhost:9092",
        "--topic", "order-events-e2e-test",
        "--partition", "0", "--offset", "0", "--max-messages", "1",
        "--timeout-ms", "5000", "--consumer-property", "enable.auto.commit=false"
    )
    $event = $null
    foreach ($line in $eventText) {
        try {
            $candidate = "$line" | ConvertFrom-Json -ErrorAction Stop
            if ($candidate.orderId) {
                $event = $candidate
            }
        } catch {
            continue
        }
    }
    if ($null -eq $event -or
        "$($event.orderId)" -ne "$orderId" -or
        "$($event.customerId)" -ne $env:E2E_CUSTOMER_ID -or
        $event.customerName -ne "E2E Synthetic Customer" -or
        $event.restaurantName -ne "E2E Test Restaurant" -or
        [double]$event.total -ne 42.34) {
        throw "The isolated Kafka event did not match the one synthetic order."
    }
    Write-Output "Isolated Kafka event: PASS (end offset 1; matching order/customer/restaurant/total)"

    $consumerDeadline = (Get-Date).AddSeconds(60)
    $consumed = $false
    do {
        $committed = Invoke-Compose -Arguments @(
            "exec", "-T", "e2e-kafka", "/opt/kafka/bin/kafka-consumer-groups.sh",
            "--bootstrap-server", "localhost:9092", "--describe",
            "--group", "notification-e2e-test-group"
        )
        $commitLine = @($committed | Where-Object {
            "$_" -match "^notification-e2e-test-group\s+order-events-e2e-test\s+0\s+"
        } | Select-Object -First 1)
        if ($commitLine) {
            $commitFields = "$commitLine" -split "\s+"
            if ([int]$commitFields[3] -ge 1 -and [int]$commitFields[4] -eq 1) {
                $consumed = $true
                break
            }
        }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $consumerDeadline)
    if (-not $consumed) {
        throw "Notification did not commit the isolated event offset."
    }
    Write-Output "Notification consumer offset: PASS (committed offset 1, log-end offset 1)"

    $notificationLogs = Invoke-Compose -Arguments @(
        "logs", "--no-color", "--tail", "100", "e2e-notification"
    )
    $boundedLogs = $notificationLogs -join "`n"
    if ($boundedLogs -notmatch [regex]::Escape("$orderId") -or
        $boundedLogs -notmatch "E2E Synthetic Customer" -or
        $boundedLogs -notmatch "E2E Test Restaurant") {
        throw "Bounded Notification logs do not show the synthetic event."
    }
    if ($boundedLogs -match "DeserializationException|SerializationException|ErrorHandlingDeserializer|Failed to process|ERROR") {
        throw "Notification logs contain a deserialization or processing error."
    }
    Write-Output "Bounded Notification log evidence: PASS (synthetic event logged; no matching errors)"
    Write-Output "Email delivery: NOT IMPLEMENTED; listener logs event details only."

    Assert-ExistingContainerIdentityUnchanged -Before $containerBaseline -Names $existingNames
    Assert-LiveKafkaUnchanged -Before $liveKafkaBaseline
    $runtimeDrift = Get-ExistingContainerRuntimeDrift -Before $containerBaseline -Names $existingNames
    if ($runtimeDrift.Count -eq 0) {
        Write-Output "Existing container identity, image, state, start time, and restart count: PASS (unchanged)"
    } else {
        Write-Output "Existing container IDs/images: PASS (unchanged)"
        Write-Output "Existing container runtime state/start time/restart count drift: NOT VERIFIED for $($runtimeDrift -join ', ')"
    }
    Write-Output "Live Kafka topic offset and notification-group consumer identity: PASS (unchanged)"
    Write-Output "Live order-events partition 0 end offset: $($liveKafkaBaseline.Offset)"
    Write-Output "Live notification-group consumer ID: $($liveKafkaBaseline.ConsumerId)"
    Write-Output "Synthetic order ID: $orderId"
    Write-Output "Isolated Order-to-Kafka-to-Notification E2E: PASS"
}
catch {
    $failure = $_
    try {
        Write-BoundedFailureLogs
    } catch {
        Write-Output "Bounded diagnostics could not be collected."
    }
    Write-Output "Runner failure: $failure"
    Write-Output "E2E result: FAIL or NOT VERIFIED; no request is retried."
    exit 1
}
finally {
    if ($script:ProjectResourcesOwned) {
        try {
            Invoke-Compose -Arguments @("down", "--volumes", "--remove-orphans") | Out-Null
            Write-Output "Cleanup of only food-delivery-e2e Compose resources: PASS"
            $remaining = Get-ProjectResourceIds
            $networkRemaining = @(& docker network ls -q --filter "name=^food-delivery-e2e_private$")
            $volumeRemaining = @(& docker volume ls -q --filter "name=^food-delivery-e2e_pgdata$")
            if ($remaining.Count -gt 0 -or $networkRemaining.Count -gt 0 -or $volumeRemaining.Count -gt 0) {
                Write-Error "Isolated project container, network, or volume remains after cleanup."
            } else {
                Write-Output "Disposable containers, private network, and test PostgreSQL volume absent: PASS"
            }
        } catch {
            Write-Error "Isolated project cleanup failed: $_"
        }
    }
    foreach ($name in @(
        "E2E_DB_PASSWORD", "E2E_JWT_SECRET", "E2E_INTERNAL_SERVICE_TOKEN",
        "E2E_CUSTOMER_ID", "E2E_ADDRESS_ID", "E2E_RESTAURANT_ID",
        "E2E_MENU_ITEM_ID", "E2E_RESTAURANT_OWNER_ID"
    )) {
        Remove-Item "Env:$name" -ErrorAction SilentlyContinue
    }
}
