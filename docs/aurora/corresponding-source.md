# Corresponding source and distribution

Aurora inherits AGPL-3.0-only licensing. Preserve the root license, upstream CLI license and NOTICE, other legal notices, and the dated modification record. Sections 1 and 4–6 cover source and object-code conveyance. Section 13 addresses network interaction with modified versions. Refer to the [GNU AGPL v3 text](https://www.gnu.org/licenses/agpl-3.0.en.html).

## Inventory

| Component | Build and preferred editable inputs |
| --- | --- |
| Android | `android/app`, both `android/core` modules, Gradle scripts, version catalog, wrapper and JAR, resource XML, icon masters and exporter, and locked shared protocol fixtures. The renderer manifest and Gradle task select exact npm release assets. Manrope has editable Glyphs inputs and a pinned static export recipe. See the [third-party notices](../../THIRD_PARTY_NOTICES.md) for source revisions. |
| CLI, Hub and protocol | `cli`, `hub`, `shared`, Bun workspaces, `bun.lock`, build scripts, embedded asset generator, shared protocol and fixtures, and example configuration. The generated Pi extension has its editable implementation in `cli/src/pi/hapiExtension.ts`. Pi and provider credentials are separately supplied. |
| Web and public site | `web`, `website`, `docs`, locked dependencies, Vite configs, the PWA service worker and web pipeline fixture generator, VitePress, and source branding assets. |
| Other inherited clients and relay | `ios` with its project and Swift package locks, `relay` with its container recipe and modules, and contract and integration tests. Aurora does not distribute iOS or relay binaries. |
| Native helper inputs | The [native manifest](../../cli/tools/native-releases.json), preparation script, and Bun build and asset loader select the official target executables. The notice ledger links the exact release sources, lockfiles, build workflows and Difftastic parser sources. Include the full inputs and notices for the target build when conveying a standalone executable. |
| Generated browser and APK assets | Preserve build scripts and dependency locks. Use the renderer tarballs and their editable source revisions for Android, including the Mermaid standalone source map and dependency lock. Account for licenses and any source obligations of bundled modules and font data in the artifact-specific inventory. |

Before distributing a binary, link an immutable Corresponding Source archive for that exact binary beside the download. Include scripts and inputs needed to generate, build, install and run that version, including Installation Information when Section 6 requires it. Use operator-owned local config and keys. Keep the full notices with the artifact and make the source available at no additional charge. The staged source does not include the personal debug APK or backend executable.

## Network offer for a distributed Hub

For an operationally deployed modified Hub, make the exact running version's Corresponding Source available at no charge to every remote user. The Hub operator should link it prominently from the served web client and the setup or pairing surface, and expose the same destination in the API contract for API-only users. Use a versioned, immutable public source archive or a network source location available to all those users. The offer should identify the Hub version, source commit, artifact hash and all necessary source components. An Android source offer identifies the installed Android version separately.

Before each deployment, test that an ordinary remote user can discover the source offer and download the archive. A repository homepage can move, and a sanitized source preview can differ from the exact deployed sources. This document specifies the future offer. The staging exercise does not activate the offer for any existing service.
