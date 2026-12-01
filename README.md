# Aurora

**Your AI. Your models. Your infrastructure.**

Aurora is a self-hosted personal AI assistant for Android phones and tablets. Start a draft on the device, choose a model and reasoning effort on your Runner, and return to conversations stored on the Hub you operate. Aurora is an independently maintained derivative of [HAPI](https://github.com/tiann/hapi) with a Pi-focused Android workflow and the Aurora Glass design system.

## What you can do

- **Start locally.** Write and attach files before creating a remote session. First-send recovery protects the draft when setup or delivery needs attention.
- **Choose the effective model.** Configure the provider-qualified model and reasoning effort together. Aurora verifies what Pi applied before reopening message delivery.
- **Pick up a conversation.** Search the history drawer, open an archived conversation and continue on a phone or tablet. Aurora Glass gives wide screens a bounded reading column and keeps the composer within reach.
- **Work with tools and media.** Follow tool activity and source links, share images with a compatible model, and attach supported documents. Connect optional research or memory tools on the Runner you control.

## Demonstrations

| Surface | Planned synthetic demonstration |
| --- | --- |
| Phone | New Chat and model configuration in Aurora Glass |
| Tablet | Landscape conversation with a bounded transcript and composer |

Screenshot placeholders. The demonstrations will use generated conversations with fictional workspaces and attachments.

## Architecture

```mermaid
flowchart LR
    Android["Android client<br/>Compose and local drafts"]
    Web["Web and PWA"]
    Hub["Self-hosted Hub<br/>Bun, Hono, SQLite"]
    Runner["Runner on your machine"]
    Pi["Native Pi runtime"]
    Provider["Selected model provider"]
    Tools["Optional research, memory and media tools"]
    Android <-->|"Authenticated REST and SSE"| Hub
    Web <-->|"Authenticated REST and SSE"| Hub
    Hub <-->|"Socket.IO and RPC"| Runner
    Runner <-->|"Native RPC"| Pi
    Pi <--> Provider
    Pi <--> Tools
```

Android uses Kotlin, Jetpack Compose, Material 3, DataStore and OkHttp. The Hub and Runner use Bun and TypeScript, with Hono, SQLite, Socket.IO and Zod. The inherited web client uses React and Vite. Pi and model providers are separate installations.

## Engineering contributions

| Attribution | What it covers |
| --- | --- |
| **Inherited from HAPI** | Hub and Runner, shared protocol, authenticated REST and SSE, SQLite persistence, Android and web client foundations, Pi session integration, streaming, approvals and attachments. |
| **Implemented in Aurora** | Local New Chat drafts and first-send recovery, model and effort verification with delivery gates, Aurora Glass, the searchable Android history drawer, phone and tablet reading layouts, and optional origin-scoped Cloudflare Access credentials for Android. |
| **Extended in Aurora** | Session synchronization across refresh and streaming updates, provider-qualified model discovery and defaults, protected native Pi execution, and sanitized Hub request and error reporting. |
| **Integrated in the personal deployment** | Tool-based research and citations, ECC-backed memory and image or text-PDF workflows. Research and memory use separately installed tools and operator configuration. The repository does not include a private workspace or a new memory engine. |

## Build and self-host

Use [the source setup guide](docs/aurora/setup.md) and [the example environment](docs/aurora/hub.env.example). From this checkout with Bun 1.4.5:

```sh
bun install --frozen-lockfile --ignore-scripts
bun run --cwd cli tools:unpack
bun run build:web
bun run --cwd hub generate:embedded-web-assets
bun cli/src/index.ts --help
```

Android local development requires JDK 17 and the Android SDK Platform 36. Use the included wrapper from [android](android):

```sh
cd android
./gradlew :app:testDebugUnitTest :core:data:testDebugUnitTest :core:protocol:test
```

See the setup guide for the debug build, isolated Hub and Runner, and manual HTTPS pairing. The repository retains the inherited application ID for source compatibility. Install development builds only on a disposable test target. An independently signed Aurora APK with its own ID is a separate milestone.

## Verification

The R2 source staging runs reported **1,726 passing tests** across Android JVM (988 across app, data and protocol), Hub (256), CLI (361) and web (121). The earlier personal build separately recorded 888 Android JVM passes and owner acceptance on a phone and tablet. See [verification](docs/aurora/verification.md) for the focused checks on the publication candidate.

## Security and data

The Android client connects to a Hub chosen by the operator. The Hub stores session history and attachments. The Runner and enabled tools execute with the Runner account's permissions. Selected external providers or tools can receive messages, documents and other context needed for a request. Review each provider's data handling.

Optional Cloudflare Access headers are scoped to the paired HTTPS origin. Hub authentication remains separate. Keep the Hub token, edge credentials, per-provider keys and state directories private. See the [trust boundaries and deployment setup](docs/aurora/setup.md#trust-boundaries).

## Limitations and roadmap

Aurora's Android workflow centers on Pi. Model availability and supported reasoning levels depend on the Runner and provider. The accepted personal release has known gaps in launcher restoration, tablet portrait and some accessibility cases, network handover during streaming, and scanned PDF support. Memory retirement is a recall policy. Stored records can remain readable to an authorized operator.

Next steps include public demo screenshots, a device pairing rehearsal, coverage for remaining Android interactions, and a separately identified and signed Android distribution.

## License and upstream

Aurora's covered source is available under [AGPL-3.0-only](LICENSE). It derives from [HAPI v0.36.7](https://github.com/tiann/hapi/tree/4e36c995d9fb7fa31d966503a038ebd9798d698f). Thanks to weishu, the HAPI contributors and the Happy authors credited in the [inherited CLI NOTICE](cli/NOTICE).

See [provenance](PROVENANCE.md), [modifications](CHANGELOG.md), [third-party notices](THIRD_PARTY_NOTICES.md) and the [source distribution policy](docs/aurora/corresponding-source.md).
