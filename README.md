<div align="center">
  <img src="assets/aurora/mark.svg" width="112" height="112" alt="Aurora ribbon mark">
  <h1>Aurora</h1>
  <p><strong>Your AI. Your models. Your infrastructure.</strong></p>
</div>

Aurora is a self-hosted personal AI assistant for Android phones and tablets. Draft a message on your device, choose a model and reasoning effort, and run a native Pi session on your own machine. Your Hub stores the conversation and streams updates to your devices.

Aurora builds on HAPI's remote-agent stack with a Pi-focused Android experience and the Aurora Glass design system. [Original Aurora artwork](assets/aurora/README.md)

[Build from source](#build-from-source) · [Engineering contributions](#engineering-contributions) · [Verification](#verification)

## What you can do

- **Start on your device.** Draft a message and add attachments before creating a remote session. The app preserves the draft through first-send failures.
- **Configure the model that actually runs.** Choose a provider-qualified Pi model and a supported reasoning level. Aurora reads back the effective settings before resuming delivery.
- **Return to your work.** Search conversation history, reopen an archived session, and follow streamed replies, tool activity and citations. On tablets, Aurora Glass keeps the transcript at a readable width and the composer within reach.
- **Bring your own tools.** Send images to compatible models and attach supported documents. Optional research and memory tools run on your Runner.

## Demonstrations

| Phone | Tablet |
| --- | --- |
| *Demo placeholder*<br>New Chat and native Pi configuration | *Demo placeholder*<br>Landscape conversation and composer |

## Architecture

```mermaid
flowchart TD
    Android["Android<br/>Compose · local drafts"]
    Web["Web / PWA<br/>React"]
    Hub["Self-hosted Hub<br/>Hono · SQLite"]
    Runner["Runner<br/>Bun · TypeScript"]
    Pi["Native Pi"]
    Provider["Model provider"]
    Tools["Optional research<br/>and memory tools"]

    Android <-->|"Authenticated REST / SSE"| Hub
    Web <-->|"Authenticated REST / SSE"| Hub
    Hub <-->|"Socket.IO / RPC"| Runner
    Runner <-->|"Native RPC"| Pi
    Pi <--> Provider
    Pi <--> Tools
```

The Hub brokers authenticated access, persists sessions and streams updates. The Runner starts Pi in the selected workspace, and Pi calls the configured provider and tools. [Client API contract](docs/api/client-contract/index.md)

## Engineering contributions

1. **Local-first message delivery and recovery.** Aurora implements the Android draft-to-session handoff. A durable first-send journal tracks session creation, configuration, attachment upload and message delivery. When a response is lost, the app retains the draft and avoids an automatic re-spawn or resend until the outcome is known. [First-send state model](android/app/src/main/kotlin/app/hapi/companion/feature/newchat/FirstSend.kt)
2. **Verified native model and reasoning configuration.** Aurora implements a journaled Android transaction for model and effort changes and extends provider-qualified discovery through the inherited Pi integration. It reads back the effective pair from Pi, surfaces partial application and keeps delivery blocked while the outcome is uncertain. [Android configuration transaction](android/app/src/main/kotlin/app/hapi/companion/feature/chat/PiConfigurationTransaction.kt)
3. **Protected remote execution and synchronization.** Aurora extends HAPI's Pi launcher and session synchronization. With the protected policy enabled, startup probes the native structured-prompt contract and binds launch to the verified runtime. Android reconciles session state across refreshes and streamed updates. Aurora also implements optional origin-scoped Cloudflare Access headers and extends sanitized Hub diagnostics. [Runtime verification](cli/src/pi/promptCapability.ts) · [Android sync routing](android/core/data/src/main/kotlin/app/hapi/data/sse/SyncEventRouter.kt)

HAPI provides the Hub and Runner, authenticated REST and SSE, shared protocol, Android and web foundations, and the streaming, approvals and attachment infrastructure. Aurora independently implements the Android workflows above and the Aurora Glass experience, including the searchable history drawer and adaptive reading layout. The personal deployment integrated separately installed research and memory tools, including ECC. Tool and provider configuration are operator-supplied.

## Technology stack

| Layer | Technology |
| --- | --- |
| Android | Kotlin, Jetpack Compose, Material 3, DataStore, OkHttp |
| Hub and Runner | Bun, TypeScript, Hono, SQLite, Socket.IO, Zod |
| Web and PWA | React, Vite |
| Agent | Native Pi with operator-configured model providers |

## Build from source

From the repository root with Git and Bun 1.4.5:

```sh
bun install --frozen-lockfile --ignore-scripts
bun run --cwd cli tools:unpack
bun run build:web
bun run --cwd hub generate:embedded-web-assets
bun cli/src/index.ts --help
```

For local Android development, use JDK 17 and Android SDK Platform 36:

```sh
cd android
./gradlew :app:assembleDebug
```

The setup guide covers an isolated loopback Hub and Runner, separate Pi installation and manual HTTPS pairing. The debug build uses the inherited application ID, so use a disposable test target. [Source setup guide](docs/aurora/setup.md) · [Example environment](docs/aurora/hub.env.example)

## Verification

| Milestone | Recorded evidence |
| --- | --- |
| Personal release | **888 passing Android app JVM tests** and owner acceptance on two physical devices, a phone and a tablet. |
| R2 source staging | **1,726 reported component test passes** across Android JVM, Hub, CLI and web. |
| R3 publication candidate | **260 focused test passes** and **five standalone targets compiled**. Standalone runtime verification was performed on **Linux x64**. Gradle generated **63 renderer assets** that matched the R2 files byte for byte. |

The numbers describe separate builds and verification scopes and may overlap. [Verification details](docs/aurora/verification.md)

## Security boundaries

- **Hub and edge.** Your Hub stores conversation history and attachments. The Hub token grants access to its namespace. A TLS-terminating edge can see the traffic.
- **Runner.** Pi and extensions execute with the Runner account's filesystem and process permissions. Protected prompt admission verifies a runtime capability. Operating-system permissions define the execution boundary.
- **Provider and tools.** The selected provider and enabled tools can receive messages, documents and context required for a request.
- **Pairing.** Optional Cloudflare Access credentials are sent only to the paired HTTPS origin. Hub authentication uses its own credentials.

[Deployment trust boundaries](docs/aurora/setup.md#trust-boundaries)

## Known limitations

- The primary Android workflow is Pi. Model availability and reasoning levels depend on the provider. Personal-release device acceptance covered in-provider switching.
- Known Android gaps include launcher restoration, tablet portrait and some accessibility cases, network handover during streaming, and scanned PDF support.
- Memory retirement governs recall. Stored records may remain accessible to an authorized operator.
- This is a source preview. Public APK signing and application identity, standalone binary distribution, and runtime checks on the other compiled platforms are separate milestones.

## Support and reporting

Use this repository's **Issues** tab for Aurora bugs, feature requests and reproducible setup problems. Include the source revision, affected component, platform and a synthetic reproduction. Omit credentials, private Hub URLs, workspace paths, and conversation data. [Contribution guide](CONTRIBUTING.md)

Use GitHub's private reporting form for vulnerabilities. [Security policy](SECURITY.md)

## License and upstream

Aurora is an independently maintained derivative of HAPI v0.36.7. Its covered source is licensed under AGPL-3.0-only. Credit goes to weishu, the HAPI contributors, and Kirill Dubovitskiy and the Happy authors. Third-party components retain their respective terms. [License](LICENSE) · [Upstream HAPI source](https://github.com/tiann/hapi/tree/4e36c995d9fb7fa31d966503a038ebd9798d698f) · [Inherited CLI NOTICE](cli/NOTICE)

[Source provenance](PROVENANCE.md) · [Modification history](CHANGELOG.md) · [Third-party notices](THIRD_PARTY_NOTICES.md) · [Corresponding source and distribution](docs/aurora/corresponding-source.md)
