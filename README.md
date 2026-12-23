# iRetail Experimentation

Maven multi-module project, kept separate from `ndc-offer-design`.

| Module | Contents | Spring |
|---|---|---|
| `iretail-experimentation-core` | Evaluation engine, deterministic bucketing, targeting, SPI ports (`ExperimentRepository`, `Clock`, `MetricsSink`, `OfferBridge`), and `core.ndc.NdcExperimentEvaluator`, which runs ndc-offer experiments with the ndc-experiment library's rules | No (enforced by `CoreArchitectureTest`) |
| `iretail-experimentation-admin` | Admin service (lifecycle, rollout, validation, audit), optional REST controller, Spring Boot auto-configuration | Yes |

Core depends on `com.example:ndc-experiment`, which must be installed locally first: `cd ..\ndc-experiment; mvn install`.

## Build

```powershell
cd D:\JWorkSpace\iretail-experimentation
mvn clean verify
```

## Using it from the B2C application

```xml
<dependency>
    <groupId>com.iretail</groupId>
    <artifactId>iretail-experimentation-core</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
<!-- Only where the admin API is wanted -->
<dependency>
    <groupId>com.iretail</groupId>
    <artifactId>iretail-experimentation-admin</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

Admin endpoints are off unless enabled:

```properties
iretail.experimentation.admin.enabled=false   # B2C prod default
```

Without the admin module (or with it disabled), the B2C app must provide its own `ExperimentRepository` bean and build the evaluator:

```java
ExperimentEvaluator evaluator = ExperimentEvaluators.builder()
        .repository(repository)
        .metrics(metricsSink)
        .build();
```

## Design notes

- **Bucketing:** `SHA-256(experimentKey + ":" + subjectId)` mapped to 10,000 buckets. Assignments are stable, and experiments are independent of each other.
- **Fallback:** unknown, disabled, untargeted, or zero-weight experiments return `Assignment.notAssigned(...)`. Call `variantOrDefault("control")` to use a default. Evaluation never throws for missing data.
- **ndc-offer boundary:** implement `OfferBridge` in an adapter module that translates offer data into neutral attributes. Pass the context through `ExperimentEvaluators.enrich(...)`. Core and admin never import offer types.

## Deliberate deviations from the blueprint

- Java **17** instead of 21, because the local JDK is 17. Change `java.version` in the parent POM after upgrading the JDK.
- `FeatureFlag` from the blueprint is not included yet. Flags can be modeled as single-variant experiments for now.
- No Maven Enforcer rules yet. The architecture rules are enforced with ArchUnit.
