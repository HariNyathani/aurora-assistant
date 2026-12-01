# Build and run Aurora from source

These instructions use the source checkout and a new local state directory. The inherited `hapi` command grammar, `HAPI_*` settings and protocol are intentional. The other guides under `docs/guide` describe upstream HAPI. Their store, npm, Homebrew and hosted service references are for that project.

## Build the web frontend and Hub assets

From the checkout root with Git and Bun 1.4.5, run:

```sh
bun install --frozen-lockfile --ignore-scripts
bun run --cwd cli tools:unpack
bun run build:web
bun run --cwd hub generate:embedded-web-assets
bun cli/src/index.ts --help
```

The preparation command installs the pinned `rg` and `difft` into the ignored `cli/tools/unpacked` directory. It verifies both the upstream archive and the executable, including any cached copy. The pinned tools cover Linux and macOS on x64 and arm64 and Windows on x64. R3 standalone runtime verification was on Linux x64. Apple silicon ripgrep 14.1.1 requires Homebrew PCRE2 at `/opt/homebrew/opt/pcre2`. Linux Difftastic requires the GNU libc and C++ runtime. ZIP extraction uses Windows `tar.exe` or `unzip` when preparing a Windows target from Linux or macOS. [Verification details](verification.md)

`bun run build:single-exe` prepares the same native inputs plus the pinned tunwg helper for the build target. Add `:all` to the script name to compile all five targets. See the [third-party notices](../../THIRD_PARTY_NOTICES.md) and [corresponding-source inventory](./corresponding-source.md) before redistributing a build.

## Run a local Hub and Runner

Copy `docs/aurora/hub.env.example` from the source checkout to a private file outside it. Choose a new absolute `HAPI_HOME` that is separate from other installations. Run the two commands in separate terminals from the same checkout:

```sh
# Terminal 1
set -a
. /absolute/path/to/aurora.env
set +a
bun cli/src/index.ts hub --no-relay
```

```sh
# Terminal 2
set -a
. /absolute/path/to/aurora.env
set +a
bun cli/src/index.ts runner start
```

The loopback example is reachable at `http://127.0.0.1:3306`. The Hub generates a token in its new settings file. Keep the file readable only by the service account and enter the token locally for authentication. Use separate credentials for every unrelated deployment. The example disables native push and opts into protected structured prompt admission.

Install the supported native Pi runtime independently on the Runner host and configure its model provider there. Pi 1.7.0 was used in the historical acceptance run. Confirm the executable and models on your isolated host before pairing. Optional research and memory extensions run under that host account. Install them independently according to their maintainers' instructions and evaluate the privileges they need.

## Android source build

Install JDK 17 and Android SDK Platform 36 and use Android Gradle Plugin's compatible Build Tools. Set `ANDROID_HOME` to that SDK or set `sdk.dir` in the ignored `android/local.properties`. The first asset build downloads KaTeX and Mermaid from npm, checks the archives against the [renderer manifest](../../android/app/renderer-assets.json), and stages their assets under `app/build/generated/assets/prepareRendererAssets`. The runtime loads them from the app package.

```sh
cd android
./gradlew :app:testDebugUnitTest :core:data:testDebugUnitTest :core:protocol:test
./gradlew :app:assembleDebug
```

The local APK is at `app/build/outputs/apk/debug/app-debug.apk`. It uses the inherited package ID and a local debug certificate. Use a clean emulator or test profile with no copy of HAPI or the personal app installed. Pair manually to an HTTPS endpoint you control, then choose your Runner, workspace and Pi model. When using Cloudflare Access, use a service token scoped to that origin and provide the Hub's separate pairing token. The source checkout ships no Firebase service configuration. Inherited app-store, passkey association and push relay integrations are not offered as independent Aurora services.

## Trust boundaries

The Hub token grants access to its namespace and is sensitive. The configured TLS endpoint terminates network traffic. If an edge proxy is present, its operator also controls that trust boundary. The Runner and Pi extensions can access resources permitted to their process account. Configure least-privilege workspace access, suitable agent permissions and backups of the state directory. Treat provider and optional tool integrations as separately governed data recipients.

Keep `HAPI_HOME`, database files, push credentials and Pi config outside source control. The sample uses loopback. Before enabling remote access, configure TLS and a version-specific network source offer as described in [Corresponding source and distribution](./corresponding-source.md).
