![](growthbook-hero-java.png)

[![](https://jitpack.io/v/growthbook/growthbook-sdk-java.svg)](https://jitpack.io/#growthbook/growthbook-sdk-java)

# GrowthBook Java SDK

- [Requirements](#requirements)
- [Documentation](#documentation)
- [Contributing](#contributing)
  - [Releasing a new version](#releasing-a-new-version)

## Requirements

- Java version 1.8 or later

## Documentation

- [Usage Guide](https://docs.growthbook.io/lib/java)
- [JavaDoc class documentation](https://growthbook.github.io/growthbook-sdk-java/)

## Installation

The SDK is published to [Maven Central](https://central.sonatype.com/namespace/io.growthbook.sdk) as `io.growthbook.sdk:growthbook-sdk-java`. Replace the version placeholder with the latest release.

### Gradle

```groovy
dependencies {
    implementation 'io.growthbook.sdk:growthbook-sdk-java:<version>'
}
```

### Maven

```xml
<dependency>
    <groupId>io.growthbook.sdk</groupId>
    <artifactId>growthbook-sdk-java</artifactId>
    <version>VERSION</version>
</dependency>
```

### JitPack (0.13.0 and earlier)

Releases up to 0.13.0 are only on [JitPack](https://jitpack.io/#growthbook/growthbook-sdk-java), as `com.github.growthbook:growthbook-sdk-java`. Add `https://jitpack.io` to your repositories to use them. Later releases are on JitPack too, but Maven Central is the supported source.

> We are proposing two way of initializing SDK:

### GrowthBookClient

`GrowthBookClient` lets you share the same instance for all requests with an ability to accept the user attributes
while calling the feature methods like `isOn()`. This `GrowthBookClient` instance is decoupled from the `GBContext`,
owns a feature repository based on your refresh strategy and uses the latest features at the time of evaluation,
all managed internally.

```java

// build options to configure your Growthbook instance
Options options = Options.builder()
        .apiHost("https://cdn.growthbook.io")
        .clientKey("sdk-abc123")
        .build();

// Create growthbook instance using the options you need
GrowthBookClient gb = new GrowthBookClient(options);

// Optional metadata-only listener for successful and failed feature refreshes
FeatureRefreshSubscription refreshSubscription = gb.subscribeFeatureRefreshListener(event -> {
    if (event.isSuccessful()) {
        System.out.println("Refresh source: " + event.getSource());
        System.out.println("Features changed: " + event.isFeaturesChanged());
        System.out.println("Loaded from cache: " + event.isLoadedFromCache());
        System.out.println("Refresh duration: " + event.getDurationMillis() + " ms");
        System.out.println("Active features: " + event.getActiveFeatureCount());
    } else {
        System.out.println("Feature refresh failed: " + event.getError());
    }
});

// call the init method to load features 
gb.initialize();

gb.isOn("featureKey", UserContext.builder()
    .attributesJson("{\"id\" : \"123\"}").build()
);

// Stop receiving refresh events when no longer needed
refreshSubscription.close();
```

Feature refresh listeners are dispatched off the refresh thread on a dedicated daemon thread owned by
the client. Supply your own executor with
`Options.builder().featureRefreshListenerExecutor(executor).build()` to control the threading yourself.

### Manually create separate instance of GBContext, Repository and Growthbook classes

```java
GBFeaturesRepository featuresRepository = GBFeaturesRepository
    .builder()
    .apiHost("https://cdn.growthbook.io")
    .clientKey("<environment_key>") // replace with your client key
    .encryptionKey("<client-key-for-decrypting>") // optional, nullable
    .refreshStrategy(FeatureRefreshStrategy.SERVER_SENT_EVENTS) // optional; options: STALE_WHILE_REVALIDATE, SERVER_SENT_EVENTS (default: STALE_WHILE_REVALIDATE)
    .build();

// Optional listener for getting metadata when features are refreshed
FeatureRefreshListener refreshListener = event -> {
    if (event.isSuccessful()) {
        System.out.println("Features have been refreshed");
        System.out.println("Features changed: " + event.isFeaturesChanged());
    } else {
        System.out.println("Features refreshed with error");
        System.out.println(event.getError());
    }
};
featuresRepository.addFeatureRefreshListener(refreshListener);

try {
    featuresRepository.initialize();
} catch (FeatureFetchException e) {
    // TODO: handle the exception
    e.printStackTrace();
}

// Initialize the GrowthBook SDK with the GBContext, features and saved groups
GBContext context = GBContext
    .builder()
    .featureSnapshot(featuresRepository.getFeatureSnapshot())
    .attributesJson(userAttributesJson)
    .build();

GrowthBook growthBook = new GrowthBook(context);

growthBook.isOn("featureKey");
```

> **Threading note.** Listeners registered directly on a repository
> (`featuresRepository.addFeatureRefreshListener(...)`) run **synchronously on the refresh thread** —
> the polling scheduler, the SSE event thread, or the caller of a manual refresh. A slow listener
> delays the next refresh, and a blocking one stalls feature updates. Keep the callback short or
> hand the event off to your own executor.
>
> This does not apply to `GrowthBookClient.addFeatureRefreshListener(...)` /
> `subscribeFeatureRefreshListener(...)`: the client dispatches those off the refresh thread, on a
> dedicated daemon thread or on the executor you pass via `Options.featureRefreshListenerExecutor`.

`GBContext` needs both the features and the saved groups from the payload. Without the saved
groups, rules that reference them by ID match nobody (or, for exclusions, everybody).

| Source | Builder call |
| --- | --- |
| `GBFeaturesRepository` | `.featureSnapshot(repo.getFeatureSnapshot())` |
| `NativeJavaGbFeatureRepository` | `.featuresJson(repo.getFeaturesJson()).savedGroupsJson(repo.getSavedGroupsJson())` |
| Your own fetch | `.featuresJson(...)` and `.savedGroupsJson(...)` from the response's `features` and `savedGroups` |

`GrowthBookClient` handles this itself. After a refresh, build a new `GBContext` from the repository.

## Bootstrapping from a local payload

By default `initialize()` blocks on the first network fetch, and if the API is unreachable with no
local cache the SDK starts with no features. You can instead seed the SDK from a ready JSON payload —
the same shape the features endpoint returns (`{"features": {...}, "savedGroups": {...}}`, or
`encryptedFeatures` when a decryption key is set). This gives an **instant, offline-capable cold start**
from a snapshot you bundle into your artifact or read from your own store, and makes tests deterministic
without a mock server.

The payload is only a *bridge*: the SDK seeds state from it first, then runs the normal network refresh
for your configured strategy. The **first successful refresh replaces the payload** with live server data.

```java
String bootstrap = "{\"features\":{\"my-flag\":{\"defaultValue\":true}},\"savedGroups\":{}}";

Options options = Options.builder()
        .apiHost("https://cdn.growthbook.io")
        .clientKey("sdk-abc123")
        .initialPayload(bootstrap)   // seed before the first network call
        .build();

GrowthBookClient gb = new GrowthBookClient(options);

// Returns true even if the API is unreachable: evaluations work from the seeded snapshot.
gb.initialize();
gb.isOn("my-flag", UserContext.builder().build()); // true, from the payload
```

The same builder parameter is available on the repository directly:

```java
GBFeaturesRepository repository = GBFeaturesRepository.builder()
        .apiHost("https://cdn.growthbook.io")
        .clientKey("sdk-abc123")
        .initialPayload(bootstrap)
        .build();
repository.initialize();
```

For an **encrypted** bootstrap, set a `decryptionKey` and pass a payload that uses `encryptedFeatures`
(the same shape the encrypted features endpoint returns) — a non-null key always selects the encrypted
path, so it must not be combined with a plaintext payload:

```java
GBFeaturesRepository repository = GBFeaturesRepository.builder()
        .apiHost("https://cdn.growthbook.io")
        .clientKey("sdk-abc123")
        .decryptionKey("<key>")
        .initialPayload("{\"encryptedFeatures\":\"<iv.ciphertext>\"}")
        .build();
repository.initialize();
```

Semantics:

- **Offline:** with a seeded payload and an unreachable API, `initialize()` returns `true` and
  evaluations work from the snapshot. The fetch failure is still reported to listeners/metrics
  (`onRefresh` with `isSuccessful() == false`); it does not abort startup because feature data is available.
- **Reporting:** seeding is published as a distinct `FeatureRefreshEvent` with source
  `FeatureRefreshSource.INITIAL_PAYLOAD` and `isLoadedFromCache() == true`, so it is never mistaken for a
  successful network refresh. The seed does not write to the file cache and does not advance the
  last-successful-fetch timestamp.
- **Validation:** a malformed payload fails fast — `GrowthBookClient` rejects it during `initialize()`
  (via options validation) and the repository builder throws `IllegalArgumentException`. A decryption
  failure surfaces as a clear startup error rather than a silent fallback.

## Usage
## Caching & Refresh Strategy

### Cache modes

The SDK supports multiple cache modes for persisting feature payloads:

- FILE: persist to a writable directory (configurable). Defaults to a safe OS-specific cache dir (or `java.io.tmpdir`).
- MEMORY: in-process cache only (no filesystem writes).
- NONE: no cache I/O. Runtime still holds the latest fetched features.
- CUSTOM: supply your own `GbCacheManager` implementation.

You can configure these through `Options` when using `GrowthBookClient`, or via the repository builder’s `cacheManager` directly. When cache is disabled (`isCacheDisabled=true`), the repository won’t attempt any persistence.

### Caffeine cache adapter

The optional `growthbook-cache-caffeine` module provides a Caffeine-backed `GbCacheManager` for applications that want a production-ready in-process cache without using filesystem persistence.

```groovy
dependencies {
    implementation 'io.growthbook.sdk:growthbook-sdk-java:<version>'
    implementation 'io.growthbook.sdk:growthbook-sdk-java-cache-caffeine:<version>'
}
```

```java
import growthbook.sdk.java.cache.caffeine.CaffeineGbCacheManager;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.sandbox.CacheMode;

import java.time.Duration;

Options options = Options.builder()
        .apiHost("https://cdn.growthbook.io")
        .clientKey("sdk-abc123")
        .cacheMode(CacheMode.CUSTOM)
        .cacheManager(CaffeineGbCacheManager.builder()
                .maximumSize(1000)
                .expireAfterWrite(Duration.ofMinutes(30))
                .buildManager())
        .build();

GrowthBookClient gb = new GrowthBookClient(options);
```

### STALE_WHILE_REVALIDATE (default)

With the SWR strategy, the repository will:

- Perform an initial synchronous fetch during `initialize()`.
- Start a lightweight background poller that revalidates features on a fixed delay (by default equal to the TTL). The poller is protected against overlapping runs and logs start/end of each polling cycle.
- Keep the latest features in memory and publish `FeatureRefreshListener` events when updated so the `GlobalContext` stays fresh.

For SSE connections, the repository establishes a server‑sent events stream and updates as changes arrive; the SWR poller is not used.


- The `evalFeature()` method evaluates a feature based on the provided parameters.
It takes three arguments: a string representing the unique identifier of the feature,
a generic class valueTypeClass that specifies the type of the result value (e.g., Integer, String, Boolean),
an UserContext object, which contains attributes, forceVariations and forceFeatureValues to provide a more flexible way of evaluating features.
The method returns a FeatureResult object, which contains the evaluated result of the feature along with any additional metadata.

```java
public <ValueType> FeatureResult<ValueType> evalFeature(String key, Class<ValueType> valueTypeClass, UserContext userContext);
```

- `getFeatureValue()` the same purpose as in `evalFeature()`, but have ability to provide default value

```java
public <ValueType> ValueType getFeatureValue(String featureKey, ValueType defaultValue, Class<ValueType> gsonDeserializableClass, UserContext userContext);
```

- The `isOn()` / `isOff()` method takes a string argument, which is the unique identifier for the feature, and UserContext, which contains attributes, forceVariations and forceFeatureValues to provide a more flexible way of evaluating features. Functions return the feature state on/off

```java
public Boolean isOn(String featureKey, UserContext userContext);

public Boolean isOff(String featureKey, UserContext userContext);
```

- The `run()` method takes an Experiment object and UserContext. Function returns an ExperimentResult

```java
public <ValueType> ExperimentResult<ValueType> run(Experiment<ValueType> experiment, UserContext userContext);
```

- If you changed, added or removed any features, trigger a feature refresh. A forced refresh always performs a
  network request in the background and bypasses cache freshness checks, while current features remain available
  for evaluation. For remote evaluation payloads, use `refreshForRemoteEval(...)`.

```java
growthBook.refreshFeatures(RefreshMode.FORCE);

growthBook.refreshForRemoteEval(requestBodyForRemoteEval);
```

- You can optionally configure a minimum interval between non-forced background refreshes and customize the bounded
  exponential retry policy. Both options are disabled/defaulted when omitted.

```java
Options options = Options.builder()
    .apiHost("https://cdn.growthbook.io")
    .clientKey("sdk-abc123")
    .backgroundFetchInterval(Duration.ofHours(48))
    .retryPolicy(new FeatureFetchRetryPolicy(
        5,
        Duration.ofSeconds(1),
        Duration.ofSeconds(16)
    ))
    .build();
```

## Remote Evaluation

This mode brings the security benefits of a backend SDK to the front end by evaluating feature flags exclusively on a
private server. Using Remote Evaluation ensures that any sensitive information within targeting rules or unused feature
variations are never seen by the client. Note that Remote Evaluation should not be used in a backend context.

You must enable Remote Evaluation in your SDK Connection settings. Cloud customers are also required to self-host a
GrowthBook Proxy Server or custom remote evaluation backend.

To use Remote Evaluation, set the `FeatureRefreshStrategy = REMOTE_EVAL_STRATEGY` property to your Repository or Options instance. A new evaluation API call will be
made any time a user attribute or other dependency changes.

> If you would like to implement Sticky Bucketing while using Remote Evaluation, you must configure your remote evaluation
> backend to support Sticky Bucketing. You will not need to provide a StickyBucketService instance to the client side SDK.

## Sticky Bucketing

By default, GrowthBook does not persist assigned experiment variations for a user.
We rely on deterministic hashing to ensure that the same user attributes always map to the same experiment variation.
However, there are cases where this isn't good enough. For example, if you change targeting conditions
in the middle of an experiment, users may stop being shown a variation even if they were previously bucketed into it.
Sticky Bucketing is a solution to these issues. You can provide a Sticky Bucket Service to the GrowthBook instance
to persist previously seen variations and ensure that the user experience remains consistent for your users.

Sticky bucketing ensures that users see the same experiment variant, even when user session, user login status, or
experiment parameters change. See the [Sticky Bucketing docs](https://docs.growthbook.io/app/sticky-bucketing) for more
information. If your organization and experiment supports sticky bucketing, you can implement an instance of
the `StickyBucketService` to use Sticky Bucketing. For simple bucket persistence using the CachingLayer.

Sticky Bucket documents contain three fields:

- attributeName - The name of the attribute used to identify the user (e.g. id, cookie_id, etc.)
- attributeValue - The value of the attribute (e.g. 123)
- assignments - A dictionary of persisted experiment assignments. For example: {"exp1__0":"control"}

The attributeName/attributeValue combo is the primary key.

Here's an example implementation using a theoretical db object:

```java
public class InMemoryStickyBucketServiceImpl implements StickyBucketService {
    private final Map<String, StickyAssignmentsDocument> localStorage;

    /**
     * Constructs a new {@code InMemoryStickyBucketServiceImpl} with the specified local storage.
     *
     * @param localStorage a map to store sticky assignments documents in memory.
     */
    public InMemoryStickyBucketServiceImpl(Map<String, StickyAssignmentsDocument> localStorage) {
        this.localStorage = localStorage;
    }

    /**
     * Method for getting all assignments document from cache (in memory: hashmap)
     *
     * @param attributeName  attributeName with attributeValue together present
     *                       a key that us for find proper StickyAssignmentsDocument
     * @param attributeValue attributeName with attributeValue together present
     *                       a key that us for find proper StickyAssignmentsDocument
     * @return StickyAssignmentsDocument
     */
    @Override
    public StickyAssignmentsDocument getAssignments(String attributeName, String attributeValue) {
        return localStorage.get(attributeName + "||" + attributeValue);
    }

    /**
     * Method for saving assignments document to cache (in memory: hashmap)
     *
     * @param doc StickyAssignmentsDocument
     */
    @Override
    public void saveAssignments(StickyAssignmentsDocument doc) {
        localStorage.put(doc.getAttributeName() + "||" + doc.getAttributeValue(), doc);
    }

    /**
     * Method for getting sticky bucket assignments from cache (in memory: hashmap) by attributes of context
     *
     * @param attributes Map of String key and String value that you have in GBContext
     * @return Map with key String and value StickyAssignmentsDocument
     */
    @Override
    public Map<String, StickyAssignmentsDocument> getAllAssignments(Map<String, String> attributes) {
        Map<String, StickyAssignmentsDocument> docs = new HashMap<>();

        for (Map.Entry<String, String> entry : attributes.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            StickyAssignmentsDocument doc = getAssignments(key, value);

            if (doc != null) {
                String docKey = doc.getAttributeName() + "||" + doc.getAttributeValue();
                docs.put(docKey, doc);
            }
        }

        return docs;
    }
}
```

#### Redis-backed sticky bucketing (multi-instance)

`InMemoryStickyBucketServiceImpl` keeps assignments inside a single JVM, so on a horizontally
scaled fleet each instance buckets the same user independently and assignments are lost on restart.
The `growthbook-cache-redis` module ships a shared, durable implementation backed by Redis so a user
keeps the same variation across the whole fleet and across restarts. It reuses the same Jedis or
Lettuce client you already provide for the Redis feature cache, and stores each user's assignments
as a JSON string under `<keyPrefix><attributeName>||<attributeValue>` — wire-compatible with the
TypeScript `RedisStickyBucketService` (with the default empty prefix). Assignments are written
without a TTL by default (an assignment should outlive any single process); an optional TTL can be
configured to bound retention on long-running deployments (see below). Genuine Redis access failures
and malformed payloads surface as a
`StickyBucketServiceException` (mirroring how the feature cache throws `FeatureCacheException`)
rather than being swallowed; an absent key is a normal miss, not a failure.

```java
// Jedis
JedisPool jedisPool = new JedisPool("localhost", 6379);
Options options = Options.builder()
    .stickyBucketService(new JedisStickyBucketService(jedisPool))
    .stickyBucketIdentifierAttributes(Arrays.asList("id"))
    .build();

// Lettuce
StatefulRedisConnection<String, String> connection =
    RedisClient.create("redis://localhost:6379").connect();
Options lettuceOptions = Options.builder()
    .stickyBucketService(new LettuceStickyBucketService(connection))
    .stickyBucketIdentifierAttributes(Arrays.asList("id"))
    .build();
```

Both constructors accept an optional `keyPrefix` argument when you want to namespace the keys
(e.g. `new JedisStickyBucketService(jedisPool, "growthbook:sticky:")`).

An optional `Duration ttl` bounds how long each entry is retained — useful so a long-running
deployment does not keep every user's assignments forever. There is no expiry by default. The TTL is
(re)set on each write, and the SDK writes only when a user's assignments **change**, so the expiry
counts from the last assignment change — **not** from the user's last evaluation. Set the TTL
comfortably longer than an experiment's lifetime so an active user is not re-bucketed mid-experiment:

```java
new JedisStickyBucketService(jedisPool, Duration.ofDays(30));                 // default prefix, 30-day TTL
new JedisStickyBucketService(jedisPool, "growthbook:sticky:", Duration.ofDays(30));
new LettuceStickyBucketService(connection, Duration.ofDays(30));
```

#### Non-blocking Redis sticky bucketing

The services above block the calling thread while Redis answers. `LettuceAsyncStickyBucketService`
uses Lettuce's asynchronous API instead, so no thread is held during a read or a save. Pair it with
the client's `CompletableFuture` evaluation methods:

```java
StatefulRedisConnection<String, String> connection =
    RedisClient.create("redis://localhost:6379").connect();
GrowthBookClient client = new GrowthBookClient(Options.builder()
    .asyncStickyBucketService(new LettuceAsyncStickyBucketService(connection))
    .stickyBucketIdentifierAttributes(Arrays.asList("id"))
    .build());

client.evalFeatureAsync("my-feature", String.class, userContext)
    .thenAccept(result -> render(result.getValue()));
```

- It accepts the same optional `keyPrefix` and `ttl` arguments, writes the same bytes under the same
  keys and saves with the same merge and compare-and-set, so blocking and non-blocking services can
  share one Redis.
- Configure either `stickyBucketService` or `asyncStickyBucketService`, not both.
- The synchronous methods (`evalFeature`, `run`, ...) work with it too; they wait for the read on the
  calling thread.
- A blocking service used with the `...Async` methods runs on the client's executor
  (`Options.asyncExecutor`) and holds one of its threads per in-flight call. Jedis has no
  asynchronous API, so only Lettuce has a non-blocking service.
- The client gives up on a read or a save after `Options.stickyBucketTimeout` (default 5 seconds;
  `Duration.ZERO` disables it), so an unreachable Redis cannot leave evaluations waiting. Lettuce
  itself does not time out asynchronous commands by default; enable `TimeoutOptions` on the
  `RedisClient` (for example `TimeoutOptions.enabled(Duration.ofMillis(200))`) to also release the
  abandoned command.
- Redis failures complete the returned stage with a `StickyBucketServiceException`. When a user's
  assignments cannot be read, that evaluation continues with normal bucketing and its assignments
  are not saved, so the variation Redis already holds is never replaced.

## Contributing

### Releasing a new version

We use [Release-Please](https://github.com/googleapis/release-please) to automate our release process. The release process follows these steps:

1. **Make changes using Conventional Commits**: When making changes, format your commit messages following the [Conventional Commits](https://www.conventionalcommits.org/) spec:
   - `fix: message` - for bug fixes (triggers a patch version bump)
   - `feat: message` - for new features (triggers a minor version bump)
   - `feat!: message` or `fix!: message` - for breaking changes (triggers a major version bump)
   - `docs: message` - for documentation changes (no version bump)
   - `chore: message` - for maintenance changes (no version bump)

2. **Automated Release PR**: When commits are pushed to the `main` branch, Release-Please will automatically create or update a release PR that:
   - Updates the version in `gradle.properties` and `Version.java`
   - Updates the `CHANGELOG.md` with all the changes since the last release
   - Groups changes by type (features, fixes, etc.)

3. **Review and Merge**: Review the Release PR and merge it when ready to trigger a release.

4. **Automated Release**: Upon merging the Release PR, the action will:
   - Create a Git tag for the new version
   - Create a GitHub Release with release notes
   - Upload build artifacts to the GitHub Release

5. **Maven Central**: The same run signs every module and publishes it to Maven Central as `io.growthbook.sdk:*`. If that step fails, rerun the "Publish to Maven Central" workflow with the release tag.

6. **Jitpack Integration**: Jitpack will automatically detect the new release tag and make it available for download.

No manual version updates are required!
