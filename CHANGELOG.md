# Changelog

## [0.13.2](https://github.com/growthbook/growthbook-sdk-java/compare/0.13.1...0.13.2) (2026-12-17)


### Bug Fixes

* evaluate features updated on the GBContext after GrowthBook is built ([#310](https://github.com/growthbook/growthbook-sdk-java/issues/310)) ([368b074](https://github.com/growthbook/growthbook-sdk-java/commit/368b07440797e1cd8e4836368603dae84aa9b0ba))
* read an inline experiment's sticky bucket document when the context was prefetched ([#300](https://github.com/growthbook/growthbook-sdk-java/issues/300)) ([2445873](https://github.com/growthbook/growthbook-sdk-java/commit/24458734d5cf79393bb9644bd38ae5b8a78fe3b3))

## [0.13.1](https://github.com/growthbook/growthbook-sdk-java/compare/0.13.0...0.13.1) (2026-12-05)


### Bug Fixes

* stop logging a normal sse stream close as a failed reconnect ([#304](https://github.com/growthbook/growthbook-sdk-java/issues/304)) ([be5bdbf](https://github.com/growthbook/growthbook-sdk-java/commit/be5bdbf9f0550bb86e5f5329e52d4e366fa5c8b3))

## [0.13.0](https://github.com/growthbook/growthbook-sdk-java/compare/0.12.0...0.13.0) (2026-11-21)

### Features

* async sticky bucket service with non-blocking reads and fire-and-forget writes ([#235](https://github.com/growthbook/growthbook-sdk-java/issues/235)) ([6f38864](https://github.com/growthbook/growthbook-sdk-java/commit/6f38864706885ca450fe5d4896874112f7f71489))
* CompletableFuture evaluation API and initializeAsync for the multi-user client ([#236](https://github.com/growthbook/growthbook-sdk-java/issues/236)) ([fa8d09a](https://github.com/growthbook/growthbook-sdk-java/commit/fa8d09ac1483a6dcb4d42acda3dcaa2d00f49967))
* add a non-blocking Lettuce sticky bucket service ([#293](https://github.com/growthbook/growthbook-sdk-java/issues/293))


### Bug Fixes

* retry failed exposure callbacks and dedupe exposures client-wide ([#292](https://github.com/growthbook/growthbook-sdk-java/issues/292)) ([434b38a](https://github.com/growthbook/growthbook-sdk-java/commit/434b38a3ef0e28bc900bb33c9b7d166df08f35f9))

## [0.12.0](https://github.com/growthbook/growthbook-sdk-java/compare/0.11.3...0.12.0) (2026-10-30)


### ⚠ BREAKING CHANGES

* Targeting conditions are strict about types: values are no longer converted between types, negated operators always give the opposite result of their positive form, booleans are not ordered, and version operators need two strings or two numbers. Conditions that use an operator or saved group type the SDK does not support always fail, even under $not or $nor. Only strings and numbers can be hash attributes; other values (booleans, arrays, objects, 0 and "") count as missing. Percentage rollouts no longer include one extra hash bucket. Hashing uses UTF-16 code units, like the JavaScript SDK, which changes bucketing only for ids and experiment or feature keys that contain non-ASCII characters (such as é, CJK or emoji); ASCII ids and keys are unaffected. Bucketing uses double precision, so a user whose hash lands on or next to a range end can change variation, matching the other SDKs. StringUtils.paddedVersionString now pads with spaces, like the JavaScript SDK.

### Features

* add PayloadReducer.reducePayload and PayloadReducer.pruneCondition to shrink a payload to what one user needs ([531a42a](https://github.com/growthbook/growthbook-sdk-java/commit/531a42a768c5c706d78083c4b5dadc94c8fee89a))
* Add Redis cache adapter ([#222](https://github.com/growthbook/growthbook-sdk-java/issues/222)) ([05cc5bc](https://github.com/growthbook/growthbook-sdk-java/commit/05cc5bc312ab03acf2b4dbe9c1637380efd3440b))
* align with spec 0.12.0 (strict types, condition edge cases, bucketing, payload reduction) ([#284](https://github.com/growthbook/growthbook-sdk-java/issues/284)) ([531a42a](https://github.com/growthbook/growthbook-sdk-java/commit/531a42a768c5c706d78083c4b5dadc94c8fee89a))
* Redis-backed StickyBucketService (Jedis & Lettuce) ([#264](https://github.com/growthbook/growthbook-sdk-java/issues/264)) ([823a540](https://github.com/growthbook/growthbook-sdk-java/commit/823a540a71998bbc8a4ce5eb4effe0f8410a67a3))

## [0.11.3](https://github.com/growthbook/growthbook-sdk-java/compare/0.11.2...0.11.3) (2026-10-20)


### Bug Fixes

* stop user attributes leaking into GrowthBookClient global attributes ([#276](https://github.com/growthbook/growthbook-sdk-java/issues/276)) ([ce5a530](https://github.com/growthbook/growthbook-sdk-java/commit/ce5a530126243e5269aa87a96e4f9b854ec39a0a))

## [0.11.2](https://github.com/growthbook/growthbook-sdk-java/compare/v0.11.1...0.11.2) (2026-10-19)


### Bug Fixes

* recover polling from stale keep-alive connections  ([#268](https://github.com/growthbook/growthbook-sdk-java/issues/268)) ([235a874](https://github.com/growthbook/growthbook-sdk-java/commit/235a874ed6bcf16fdd2d02d184452e264edcf666))

## [0.11.1](https://github.com/growthbook/growthbook-sdk-java/compare/0.11.0...0.11.1) (2026-10-14)


### Features

* add feature refresh listeners and align condition evaluation with the JS SDK ([#215](https://github.com/growthbook/growthbook-sdk-java/issues/215)) ([a228e1a](https://github.com/growthbook/growthbook-sdk-java/commit/a228e1a1c1edf12eb5b11c77d9c6ab38d2d00faf))
* add Map-based attributes overload to UserContextBuilder ([#233](https://github.com/growthbook/growthbook-sdk-java/issues/233)) ([7d5d881](https://github.com/growthbook/growthbook-sdk-java/commit/7d5d8818c0de76cf2836ae9e7b53eeee5060c675))
* Implement evalFeatures() for optimized batch evaluation ([#185](https://github.com/growthbook/growthbook-sdk-java/issues/185)) ([fc8c081](https://github.com/growthbook/growthbook-sdk-java/commit/fc8c0814fccbadf1a93b7ed72610ee33ffd8f682))
* support saved group references (v1) in GBContext ([#245](https://github.com/growthbook/growthbook-sdk-java/issues/245)) ([6f62492](https://github.com/growthbook/growthbook-sdk-java/commit/6f62492c5f9e5fbafe56609b63070f254a86cafe))


### Bug Fixes

* atomic cache writes and thread-safe repository lifecycle state ([#204](https://github.com/growthbook/growthbook-sdk-java/issues/204)) ([01fd716](https://github.com/growthbook/growthbook-sdk-java/commit/01fd716643a0c9958c617b912aaa28402302dbff))
* concurrency groundwork for the multi-user client and features repository ([#234](https://github.com/growthbook/growthbook-sdk-java/issues/234)) ([0c3631e](https://github.com/growthbook/growthbook-sdk-java/commit/0c3631eddfa948c3fc97b9f89ce82857eb270f9e))
* enable SSE reconnect in multi-user client ([#228](https://github.com/growthbook/growthbook-sdk-java/issues/228)) ([f52f193](https://github.com/growthbook/growthbook-sdk-java/commit/f52f1938125d314696d4b09c5a5a2632192175dd))
* guard against null Gson parse result in onResponseJson ([#241](https://github.com/growthbook/growthbook-sdk-java/issues/241)) ([d2fa0e3](https://github.com/growthbook/growthbook-sdk-java/commit/d2fa0e30146971f5d7cbfd0ea36ab4585fac3902))
* send tracking events to /track with the JS/Go wire contract ([#262](https://github.com/growthbook/growthbook-sdk-java/issues/262)) ([27b6e40](https://github.com/growthbook/growthbook-sdk-java/commit/27b6e4002e8c90e454076e05204543bc4c38c046))

## [0.11.0](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.10...0.11.0) (2026-08-04)


### ⚠ BREAKING CHANGES

* update OkHttp dependencies to version 5.4.0 ([#218](https://github.com/growthbook/growthbook-sdk-java/issues/218))

### Features

* add Caffeine cache adapter module ([#220](https://github.com/growthbook/growthbook-sdk-java/issues/220)) ([bee3e01](https://github.com/growthbook/growthbook-sdk-java/commit/bee3e010ac7b4a2be4c9df59ddbdda9c3470d44d))
* add configuration validation at client start-up ([#223](https://github.com/growthbook/growthbook-sdk-java/issues/223)) ([f0fb1ae](https://github.com/growthbook/growthbook-sdk-java/commit/f0fb1aecbfdf8f713a39b6e8ca0c44b6f9eda3c2))
* add custom fields ([#217](https://github.com/growthbook/growthbook-sdk-java/issues/217)) ([06c2b98](https://github.com/growthbook/growthbook-sdk-java/commit/06c2b98b68fd37695efc5ad9bd9fdf870707ff94))
* add diagnostics API ([#219](https://github.com/growthbook/growthbook-sdk-java/issues/219)) ([32925a6](https://github.com/growthbook/growthbook-sdk-java/commit/32925a6b9140808197424eb2aa26ce73d899ae3b))
* add JCache (JSR-107) cache adapter module ([#221](https://github.com/growthbook/growthbook-sdk-java/issues/221)) ([621121e](https://github.com/growthbook/growthbook-sdk-java/commit/621121e4d2fc84e2efa11213727601dc3e3cb044))
* add remote evaluation support ([#216](https://github.com/growthbook/growthbook-sdk-java/issues/216)) ([393fdc8](https://github.com/growthbook/growthbook-sdk-java/commit/393fdc8fd4eec5f346556192fe19ad936905ab7d))
* Typed feature access ([#224](https://github.com/growthbook/growthbook-sdk-java/issues/224)) ([45c57b4](https://github.com/growthbook/growthbook-sdk-java/commit/45c57b45fec74427c4acbae0e5de296d033e5d50))


### Bug Fixes

* apply 200 response payload when x-sse-support header is absent ([#231](https://github.com/growthbook/growthbook-sdk-java/issues/231)) ([e1e3b13](https://github.com/growthbook/growthbook-sdk-java/commit/e1e3b130fcf3abbe87c38c5e594f8f7141325407))
* correct sticky bucketing logic in single-user and multi-user modes ([#211](https://github.com/growthbook/growthbook-sdk-java/issues/211)) ([1ffd7dc](https://github.com/growthbook/growthbook-sdk-java/commit/1ffd7dc30de0fc5e2e56c80cdb69d9ff746aeda1))
* handle double forced variation values ([#213](https://github.com/growthbook/growthbook-sdk-java/issues/213)) ([0e5cb83](https://github.com/growthbook/growthbook-sdk-java/commit/0e5cb83fcb1126e7cdf4d6bf5fdf21bb37187a6f))
* prevent unhandled exceptions when processing empty SSE event payloads ([#214](https://github.com/growthbook/growthbook-sdk-java/issues/214)) ([c509792](https://github.com/growthbook/growthbook-sdk-java/commit/c509792a3492ac443f3685b07de7fcff8dbcbf24))
* update OkHttp dependencies to version 5.4.0 ([#218](https://github.com/growthbook/growthbook-sdk-java/issues/218)) ([72bb348](https://github.com/growthbook/growthbook-sdk-java/commit/72bb348765dc10cca78710dd1e1e6cd487ad4808))

## [0.10.10](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.9...0.10.10) (2026-05-08)


### Bug Fixes

* remove duplicate rollout check in force rule evaluation ([#208](https://github.com/growthbook/growthbook-sdk-java/issues/208)) ([4f76450](https://github.com/growthbook/growthbook-sdk-java/commit/4f764505f8581009f9828b5ad3a0e50c455de146))

## [0.10.9](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.8...0.10.9) (2026-04-07)


### Features

* add case-insensitive operators ini, nini, alli to condition evaluator ([#194](https://github.com/growthbook/growthbook-sdk-java/issues/194)) ([5e9b94c](https://github.com/growthbook/growthbook-sdk-java/commit/5e9b94cb831687f3147237157bcc76ef5cab11a6))

## [0.10.8](https://github.com/growthbook/growthbook-sdk-java/compare/0.10.7...0.10.8) (2026-03-30)


### Performance Improvements

* Reduce allocations in evalPath ([#199](https://github.com/growthbook/growthbook-sdk-java/issues/199)) ([44b08d9](https://github.com/growthbook/growthbook-sdk-java/commit/44b08d9d2f91f868b78a5ee5c0e28b9d36ae4ac2))
  - Remove merged-map allocation from forced feature & variation lookups
  - Normalize `UserContext` defaults
  - Avoid eager string work in override logging

## [0.10.7](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.6...0.10.7) (2026-03-17)


### Bug Fixes

* isOn() returns true for map/object and other missing types ([#195](https://github.com/growthbook/growthbook-sdk-java/issues/195)) ([30bf5e2](https://github.com/growthbook/growthbook-sdk-java/commit/30bf5e2fd03a498015aa82ac6f9707e60634d8c9))

## [0.10.6](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.5...0.10.6) (2026-01-29)


### Features

* add support for regexi operator ([#191](https://github.com/growthbook/growthbook-sdk-java/issues/191)) ([e65a514](https://github.com/growthbook/growthbook-sdk-java/commit/e65a514b858b5ea46ecf59f3e9025a49a11c75cb))
* Implement ETag caching ([#187](https://github.com/growthbook/growthbook-sdk-java/issues/187)) ([16ef464](https://github.com/growthbook/growthbook-sdk-java/commit/16ef4641e835c0f0279dc8c7d906bd63ed6a091f))

## [0.10.5](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.4...0.10.5) (2025-12-18)


### Features

* enable refresh time customization ([#186](https://github.com/growthbook/growthbook-sdk-java/issues/186)) ([63c97b0](https://github.com/growthbook/growthbook-sdk-java/commit/63c97b08f1f1b887472b7233d0729ff0be4cdcf6))


### Bug Fixes

* add proper client shutdown method ([#188](https://github.com/growthbook/growthbook-sdk-java/issues/188)) ([3486a61](https://github.com/growthbook/growthbook-sdk-java/commit/3486a6123ca03b377252e6240c2057be8af3ce36))

## [0.10.4](https://github.com/growthbook/growthbook-sdk-java/compare/0.10.3...0.10.4) (2025-11-10)


### Bug Fixes

* Optimized Sticky bucket generation ([#181](https://github.com/growthbook/growthbook-sdk-java/issues/181)) ([65f5ca9](https://github.com/growthbook/growthbook-sdk-java/commit/65f5ca97a136c33dde9daed8ff628c4f7fdaccc6))

## [0.10.3](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.2...0.10.3) (2025-11-10)


### Bug Fixes

* added manual `.builder()` method to `UserContext` to align to the documentation ([#172](https://github.com/growthbook/growthbook-sdk-java/issues/172)) ([987cb33](https://github.com/growthbook/growthbook-sdk-java/commit/987cb33c9a3a866ae7b260cfb6623b52829d208d))
* Performance and bug fixes ([#178](https://github.com/growthbook/growthbook-sdk-java/issues/178)) ([82bc58e](https://github.com/growthbook/growthbook-sdk-java/commit/82bc58e52fc1fd30b2617afbdce066e935afae38))

## [0.10.2](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.1...0.10.2) (2025-08-20)


### Bug Fixes

* ScheduledExecutorService for Feature Refresh, Cache updates and evalPath Optimization ([#168](https://github.com/growthbook/growthbook-sdk-java/issues/168)) ([be12839](https://github.com/growthbook/growthbook-sdk-java/commit/be128397ffa9e945f87ffdd298ac269a48116d9d))

## [0.10.1](https://github.com/growthbook/growthbook-sdk-java/compare/v0.10.0...0.10.1) (2025-05-12)


### Bug Fixes

* handle decryption for explicit features ([#157](https://github.com/growthbook/growthbook-sdk-java/issues/157)) ([76e5c38](https://github.com/growthbook/growthbook-sdk-java/commit/76e5c385b76eb6b6744f4a66f810288d5750a98b))

## [0.10.0](https://github.com/growthbook/growthbook-sdk-java/compare/v0.9.97...v0.10.0) (2025-04-04)


### ⚠ BREAKING CHANGES

* performance optimization & checks ([#144](https://github.com/growthbook/growthbook-sdk-java/issues/144))

### Bug Fixes

* performance optimization & checks ([#144](https://github.com/growthbook/growthbook-sdk-java/issues/144)) ([a58053f](https://github.com/growthbook/growthbook-sdk-java/commit/a58053ff62ca0a22ba5384e246338ba86a4364dc))
* release-type java-yoshi dep errors ([#138](https://github.com/growthbook/growthbook-sdk-java/issues/138)) ([6457ff0](https://github.com/growthbook/growthbook-sdk-java/commit/6457ff09e8a23ed243efceabced27d21e6880fc6))

## [0.9.97] - 2024-09-28

### Features

* Initial setup with Release-Please for automated versioning

### Bug Fixes

* Improved performance by using direct deserialization for feature objects
* Fixed memory issues with feature evaluation

### Documentation

* Added automated release documentation
