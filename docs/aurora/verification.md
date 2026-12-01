# Engineering verification

These records cover separate builds and verification scopes. Test counts may overlap.

## R3 publication candidate

R3 recorded **260 focused test passes** across the CLI, Pi fixtures, isolated Runner integration and Android JVM suites.

| Check | Result |
| --- | --- |
| Native releases | Verified publisher and extracted-executable SHA-256 digests for all 15 assets across the five build targets. Linux x64 ran ripgrep 14.1.1 with PCRE2 10.43 and Difftastic 0.64.0. Preparation repaired a deliberately corrupted local ripgrep cache entry. |
| Clean setup | A fresh source tree installed frozen Bun dependencies from cache, downloaded and verified the host tools, built web and Hub assets, and ran CLI help. |
| CLI | Typecheck passed. 46 focused native-tool, search RPC and startup tests passed. Four Pi fixture suites passed 155 tests. The isolated CLI integration suite passed 25 tests with its opt-in stress case skipped. |
| Web and standalone builds | Web and Hub built locally. Five standalone targets compiled: Linux x64 and arm64, macOS x64 and arm64, and Windows x64. The Linux x64 executable loaded the three pinned native tools into a fresh runtime directory and ran `runner list`. |
| Android | Gradle generated and merged 63 renderer assets and compiled app resources. All 63 paths and bytes matched the R2 renderer assets. 34 focused KaTeX, Mermaid and adaptive reading-layout JVM tests passed. The five Manrope weights preserve Unicode coverage and character advances. |

Standalone runtime verification was on **Linux x64**. Cross-builds checked selection and packaging for the four other targets. Android verification used local JVM tests and resource tasks.

## Historical R2 source staging

| Component | Reported passing tests |
| --- | ---: |
| Android JVM | 988 (219 app, 318 data, 451 protocol) |
| Hub | 256 |
| CLI | 361 (197 focused CLI and Pi tests, 164 ACP, peer and Kimi tests) |
| Web | 121 |
| **Total** | **1,726** |

R2 also reported a frozen Bun install, CLI, Hub, web and relay typechecks, builds of the web, Hub and documentation site, and regeneration of all 113 shared fixture paths without drift.

## Historical personal release

The historical personal build recorded **888 passing Android app JVM tests**. The owner reported acceptance on two physical devices, a phone and a tablet. Device acceptance covered daily use and native configuration changes within the tested provider on the personal deployment.
