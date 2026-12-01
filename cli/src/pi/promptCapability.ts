import { execFile } from 'node:child_process'
import { createHash } from 'node:crypto'
import { closeSync, existsSync, openSync, readdirSync, readFileSync, readSync, realpathSync, statSync } from 'node:fs'
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { basename, dirname, join } from 'node:path'
import { promisify } from 'node:util'
import { getAgentLaunchCommand, resolveExecutable } from '@/agent/agentLaunchCommand'
import { isBunCompiled } from '@/projectPath'

const run = promisify(execFile)

const PI_PACKAGE_NAME = '@earendil-works/pi-coding-agent'
const PI_PACKAGE_JSON = 'package.json'
const PI_BUNDLE_DIR = 'dist/bundle'
const PI_BUNDLE_ENTRY = 'dist/bundle/index.js'

/**
 * Environment flag that turns on the protected personal-assistant policy.
 *
 * Default is off so upstream-compatible deployments keep working with Pi
 * releases that predate the structured prompt contract. When on, HAPI refuses
 * to launch Pi unless it can prove the complete native extension-event contract
 * on the exact runtime it will start, and it launches that verified runtime by
 * canonical path instead of resolving `pi` again.
 */
export const REQUIRE_STRUCTURED_PROMPT_ENV = 'HAPI_REQUIRE_STRUCTURED_PROMPT'

export type PromptContractReason =
    | 'supported'
    | 'pi_not_found'
    | 'package_not_found'
    | 'runtime_not_found'
    | 'unsupported_shebang'
    | 'bundle_unavailable'
    | 'event_contract_missing'
    | 'event_options_missing'
    | 'context_files_detached'
    | 'context_filter_ineffective'
    | 'sections_unsupported'
    | 'forced_prompt_detected'
    | 'render_contract_mismatch'
    | 'probe_timeout'
    | 'probe_failed'
    | 'identity_changed'

export type ContractOrderEvidence = {
    order: 'hapi-first' | 'filter-first'
    optionsPresent: boolean
    contextFilesIsArray: boolean
    sectionsPresent: boolean
    excludedAbsent: boolean
    permittedPresent: boolean
    hapiCount: number
    forceAbsent: boolean
    mutatedContextExcludesPath: boolean
}

export type NativePromptContract = {
    supported: boolean
    reason: PromptContractReason
    bundleModule: string | null
    orders: ContractOrderEvidence[]
}

/**
 * The runtime that was verified and will be launched.
 *
 * `executable` is the canonical (realpath) CLI entry, never a PATH lookup or a
 * mutable symlink. `interpreter` records the resolved interpreter so an
 * `#!/usr/bin/env node` script cannot silently change interpreter between the
 * check and the spawn. `fingerprint` covers the Pi manifest and the complete
 * bundled runtime that implements the extension-event contract.
 */
export type VerifiedPiRuntime = {
    requestedCommand: string
    executable: string
    packageRoot: string
    packageVersion: string | null
    interpreter: { path: string; args: string[] } | null
    contract: NativePromptContract
    fingerprint: string
    verifiedAt: string
}

export function structuredPromptRequired(
    env: Record<string, string | undefined> = process.env
): boolean {
    const value = env[REQUIRE_STRUCTURED_PROMPT_ENV]?.trim().toLowerCase()
    return value === '1' || value === 'true' || value === 'yes'
}

function findPiPackageRoot(executablePath: string): string | null {
    let directory: string
    try {
        directory = dirname(realpathSync(executablePath))
    } catch {
        return null
    }
    for (let depth = 0; depth < 6; depth += 1) {
        const manifestPath = join(directory, PI_PACKAGE_JSON)
        if (existsSync(manifestPath)) {
            try {
                const manifest = JSON.parse(readFileSync(manifestPath, 'utf8')) as {
                    name?: unknown
                    version?: unknown
                }
                if (manifest.name === PI_PACKAGE_NAME) {
                    return directory
                }
            } catch {
                // An unreadable manifest is not a Pi package; keep walking.
            }
        }
        const parent = dirname(directory)
        if (parent === directory) break
        directory = parent
    }
    return null
}

function resolveAbsoluteExecutable(command: string, env: NodeJS.ProcessEnv): string | null {
    const candidate = command.includes('/') || command.includes('\\')
        ? (existsSync(command) ? command : null)
        : resolveExecutable(command, { pathValue: env.PATH })
    if (!candidate) return null
    try {
        const canonical = realpathSync(candidate)
        return statSync(canonical).isFile() ? canonical : null
    } catch {
        return null
    }
}

function readShebang(path: string): string | null {
    const buffer = Buffer.alloc(512)
    let descriptor: number | null = null
    try {
        descriptor = openSync(path, 'r')
        const bytes = readSync(descriptor, buffer, 0, buffer.length, 0)
        if (bytes < 2 || buffer[0] !== 0x23 || buffer[1] !== 0x21) return null
        const line = buffer.subarray(0, bytes).toString('utf8').split('\n', 1)[0]
        return line.slice(2).trim() || null
    } catch {
        return null
    } finally {
        if (descriptor !== null) closeSync(descriptor)
    }
}

/**
 * Resolve the interpreter once. `env` uses the controlled PATH captured for this
 * verification; the returned path is canonical and later PATH changes cannot
 * affect the launch.
 */
function resolveInterpreter(
    shebang: string,
    env: NodeJS.ProcessEnv
): { path: string; args: string[] } | null {
    const tokens = shebang.split(/\s+/).filter(Boolean)
    if (tokens.length === 0) return null

    let program = tokens[0]
    let args = tokens.slice(1)
    if (basename(program) === 'env') {
        let index = 0
        if (args[index] === '-S' || args[index] === '--split-string') index += 1
        program = args[index]
        if (!program) return null
        args = args.slice(index + 1)
    }
    const resolved = resolveAbsoluteExecutable(program, env)
    if (!resolved) return null
    return { path: resolved, args }
}

/** Prefer a real Node for the probe; Pi itself is a Node program. */
function resolveProbeRuntime(env: NodeJS.ProcessEnv): string | null {
    const bunVersion = (process.versions as NodeJS.ProcessVersions & { bun?: string }).bun
    if (!bunVersion) return process.execPath
    const node = resolveExecutable('node', { pathValue: env.PATH })
    if (node) {
        try {
            return realpathSync(node)
        } catch {
            return null
        }
    }
    return isBunCompiled() ? null : process.execPath
}

const PROBE_SOURCE = `import { join } from 'node:path'
import { pathToFileURL } from 'node:url'

const root = process.argv[2]
const EXCLUDED_PATH = '/synthetic-runtime-probe-parent/CLAUDE.md'
const EXCLUDED = 'SYNTHETIC_RUNTIME_PROBE_EXCLUDED_PARENT'
const PERMITTED_A = 'SYNTHETIC_RUNTIME_PROBE_PERMITTED_AGENTS'
const PERMITTED_B = 'SYNTHETIC_RUNTIME_PROBE_PERMITTED_CLAUDE'
const HAPI = 'SYNTHETIC_RUNTIME_PROBE_HAPI_INSTRUCTION'
const result = { bundleModule: null, orders: [], reason: 'probe_failed' }

function extension(path, handler) {
    return { path, handlers: new Map([['before_agent_start', [handler]]]) }
}

async function runOrder(ExtensionRunner, order) {
    const log = {
        optionsPresent: false,
        contextFilesIsArray: false,
        sectionsPresent: false,
        excludedAbsent: false,
        permittedPresent: false,
        hapiCount: 0,
        forceAbsent: false,
        mutatedContextExcludesPath: false,
        error: null
    }
    const hapi = extension('/synthetic/hapi', (event) => {
        const options = event.systemPromptOptions
        log.optionsPresent = Boolean(options)
        log.contextFilesIsArray = Boolean(options) && Array.isArray(options.contextFiles)
        log.sectionsPresent = Boolean(options) && Boolean(options.sections) && typeof options.sections === 'object'
        if (options && options.sections) options.sections.hapi = HAPI
    })
    const filter = extension('/synthetic/filter', (event) => {
        const files = event.systemPromptOptions && event.systemPromptOptions.contextFiles
        if (!Array.isArray(files)) return
        const kept = files.filter((file) => file.path !== EXCLUDED_PATH)
        if (kept.length !== files.length) files.splice(0, files.length, ...kept)
    })
    const observer = extension('/synthetic/observer', (event) => {
        log.rendered = String(event.systemPrompt || '')
    })
    const extensions = order === 'hapi-first' ? [hapi, filter, observer] : [filter, hapi, observer]
    const runner = {
        extensions,
        createContext: () => ({}),
        assertActive() {},
        emitError(error) { log.error = error && error.error ? error.error : 'extension_error' }
    }
    const options = {
        cwd: '/synthetic-runtime-probe',
        selectedTools: ['read', 'bash'],
        toolSnippets: { read: 'Read a file', bash: 'Run a shell command' },
        toolGuidelines: {},
        promptGuidelines: [],
        appendSystemPrompt: '',
        sections: {},
        contextFiles: [
            { path: EXCLUDED_PATH, content: EXCLUDED },
            { path: '/synthetic-runtime-probe/AGENTS.md', content: PERMITTED_A },
            { path: '/synthetic-runtime-probe/CLAUDE.md', content: PERMITTED_B }
        ],
        skills: []
    }
    const started = await ExtensionRunner.prototype.emitBeforeAgentStart.call(
        runner,
        { messageType: 'user', prompt: 'runtime-contract-probe' },
        options
    )
    const prompt = log.rendered || ''
    const finalContext = Array.isArray(started.systemPromptOptions.contextFiles)
        ? started.systemPromptOptions.contextFiles
        : []
    return {
        order,
        optionsPresent: log.optionsPresent,
        contextFilesIsArray: log.contextFilesIsArray,
        sectionsPresent: log.sectionsPresent,
        excludedAbsent: !prompt.includes(EXCLUDED),
        permittedPresent: prompt.includes(PERMITTED_A) && prompt.includes(PERMITTED_B),
        hapiCount: (prompt.match(new RegExp(HAPI, 'g')) || []).length,
        forceAbsent: started.systemPromptOptions.forceSystemPrompt === undefined,
        mutatedContextExcludesPath: !finalContext.some((file) => file.path === EXCLUDED_PATH)
    }
}

try {
    const modulePath = join(root, 'dist', 'bundle', 'index.js')
    const module = await import(pathToFileURL(modulePath).href)
    result.bundleModule = 'dist/bundle/index.js'
    if (typeof module.ExtensionRunner !== 'function') {
        result.reason = 'event_contract_missing'
    } else {
        result.orders.push(await runOrder(module.ExtensionRunner, 'hapi-first'))
        result.orders.push(await runOrder(module.ExtensionRunner, 'filter-first'))
        result.reason = 'supported'
    }
} catch (error) {
    result.reason = 'bundle_unavailable'
}
process.stdout.write(JSON.stringify(result))
`

function evaluateContract(probe: {
    bundleModule: string | null
    orders: ContractOrderEvidence[]
    reason: string
}): NativePromptContract {
    const orders = Array.isArray(probe.orders) ? probe.orders : []
    const failure = (reason: PromptContractReason): NativePromptContract => ({
        supported: false,
        reason,
        bundleModule: probe.bundleModule,
        orders
    })

    if (probe.reason === 'event_contract_missing') return failure('event_contract_missing')
    if (probe.reason === 'bundle_unavailable') return failure('bundle_unavailable')
    if (orders.length !== 2) return failure('probe_failed')
    if (orders.some((order) => !order.optionsPresent)) return failure('event_options_missing')
    if (orders.some((order) => !order.contextFilesIsArray || !order.mutatedContextExcludesPath)) {
        return failure('context_files_detached')
    }
    if (orders.some((order) => !order.sectionsPresent)) return failure('sections_unsupported')
    if (orders.some((order) => !order.forceAbsent)) return failure('forced_prompt_detected')
    if (orders.some((order) => !order.excludedAbsent)) return failure('context_filter_ineffective')
    if (orders.some((order) => order.hapiCount !== 1 || !order.permittedPresent)) {
        return failure('render_contract_mismatch')
    }
    return { supported: true, reason: 'supported', bundleModule: probe.bundleModule, orders }
}

/**
 * Exercise the actual bundled extension runner with synthetic context:
 * mutable `systemPromptOptions.contextFiles`, a filter that removes one path,
 * structured `sections`, an end-of-chain observer that reads the native
 * rendered prompt, and both extension orders.
 */
export async function probeNativePromptContract(packageRoot: string, options: {
    env?: NodeJS.ProcessEnv
    timeoutMs?: number
} = {}): Promise<NativePromptContract> {
    const env = options.env ?? process.env
    if (!existsSync(join(packageRoot, PI_BUNDLE_ENTRY))) {
        return { supported: false, reason: 'bundle_unavailable', bundleModule: null, orders: [] }
    }
    const runtime = resolveProbeRuntime(env)
    if (!runtime) {
        return { supported: false, reason: 'runtime_not_found', bundleModule: null, orders: [] }
    }

    const directory = await mkdtemp(join(tmpdir(), 'hapi-pi-runtime-probe-'))
    const probePath = join(directory, 'contract.mjs')
    const probeHome = join(directory, 'home')
    try {
        await mkdir(probeHome, { recursive: true })
        await writeFile(probePath, PROBE_SOURCE, 'utf8')
        const { stdout } = await run(runtime, [probePath, packageRoot], {
            timeout: options.timeoutMs ?? 15_000,
            // A private HOME keeps the probe out of the operator's Pi config.
            env: { PATH: env.PATH ?? '', HOME: probeHome, TMPDIR: directory, LANG: env.LANG ?? 'C' },
            encoding: 'utf8',
            windowsHide: true
        })
        const parsed = JSON.parse(stdout) as {
            bundleModule?: unknown
            orders?: unknown
            reason?: unknown
        }
        return evaluateContract({
            bundleModule: typeof parsed.bundleModule === 'string' ? parsed.bundleModule : null,
            orders: Array.isArray(parsed.orders) ? parsed.orders as ContractOrderEvidence[] : [],
            reason: typeof parsed.reason === 'string' ? parsed.reason : 'probe_failed'
        })
    } catch (error) {
        const timedOut = (error as { killed?: boolean; signal?: string }).killed === true
            || (error as { signal?: string }).signal === 'SIGTERM'
        return {
            supported: false,
            reason: timedOut ? 'probe_timeout' : 'probe_failed',
            bundleModule: null,
            orders: []
        }
    } finally {
        await rm(directory, { recursive: true, force: true }).catch(() => {})
    }
}

function listBundleFiles(packageRoot: string): string[] {
    const root = join(packageRoot, PI_BUNDLE_DIR)
    const files: string[] = []
    const visit = (directory: string) => {
        for (const entry of readdirSync(directory, { withFileTypes: true })) {
            const absolute = join(directory, entry.name)
            if (entry.isDirectory()) visit(absolute)
            else if (entry.isFile()) files.push(absolute)
        }
    }
    visit(root)
    return files.sort()
}

/**
 * Content fingerprint of the runtime that was verified: the Pi manifest, the
 * complete bundled CLI/runtime (the extension-event contract lives there) and
 * the resolved interpreter identity. The version string alone is not evidence.
 */
export function fingerprintVerifiedRuntime(runtime: VerifiedPiRuntime): string {
    const hash = createHash('sha256')
    hash.update('hapi-pi-runtime-v1\0')
    hash.update(`${runtime.packageRoot}\0${runtime.packageVersion ?? ''}\0${runtime.executable}\0`)

    const manifest = join(runtime.packageRoot, PI_PACKAGE_JSON)
    hash.update(`manifest\0${readFileSync(manifest)}\0`)
    for (const file of listBundleFiles(runtime.packageRoot)) {
        hash.update(`file\0${file.slice(runtime.packageRoot.length + 1)}\0`)
        hash.update(readFileSync(file))
        hash.update('\0')
    }
    if (runtime.interpreter) {
        const identity = statSync(runtime.interpreter.path)
        hash.update([
            'interpreter',
            runtime.interpreter.path,
            String(identity.dev),
            String(identity.ino),
            String(identity.size),
            String(identity.mtimeMs),
            runtime.interpreter.args.join(' ')
        ].join('\0'))
    }
    return hash.digest('hex')
}

/**
 * Re-check the exact identity immediately before spawning. This narrows, but
 * cannot eliminate, a same-user replacement race between the check and `exec`;
 * the trusted host user and installed runtime integrity remain outside the
 * workspace isolation guarantee.
 */
export function assertRuntimeIdentity(runtime: VerifiedPiRuntime): void {
    let executable: string
    try {
        executable = realpathSync(runtime.executable)
    } catch {
        throw identityError(runtime)
    }
    if (executable !== runtime.executable) {
        throw identityError(runtime)
    }
    if (runtime.interpreter) {
        try {
            if (realpathSync(runtime.interpreter.path) !== runtime.interpreter.path) {
                throw identityError(runtime)
            }
        } catch (error) {
            if (error instanceof RuntimeIdentityChangedError) throw error
            throw identityError(runtime)
        }
    }
    if (fingerprintVerifiedRuntime(runtime) !== runtime.fingerprint) {
        throw identityError(runtime)
    }
}

function identityError(runtime: VerifiedPiRuntime): RuntimeIdentityChangedError {
    return new RuntimeIdentityChangedError(runtime.packageRoot, runtime.packageVersion)
}

export class RuntimeIdentityChangedError extends Error {
    readonly code = 'HAPI_PI_RUNTIME_IDENTITY_CHANGED'

    constructor(packageRoot: string, packageVersion: string | null) {
        super(
            'The verified Pi runtime changed before launch; refusing to start it. '
            + `Re-run the protected verification for the new runtime (package=${packageRoot}`
            + `${packageVersion ? `, version=${packageVersion}` : ''}).`
        )
        this.name = 'RuntimeIdentityChangedError'
    }
}

function evaluateRuntime(
    requestedCommand: string,
    executable: string,
    packageRoot: string,
    packageVersion: string | null,
    interpreter: { path: string; args: string[] } | null,
    contract: NativePromptContract
): VerifiedPiRuntime | null {
    if (!contract.supported) return null
    const runtime: VerifiedPiRuntime = {
        requestedCommand,
        executable,
        packageRoot,
        packageVersion,
        interpreter,
        contract,
        fingerprint: '',
        verifiedAt: new Date().toISOString()
    }
    runtime.fingerprint = fingerprintVerifiedRuntime(runtime)
    return runtime
}

export type VerifyRuntimeResult =
    | { ok: true; runtime: VerifiedPiRuntime }
    | { ok: false; reason: PromptContractReason; packageRoot: string | null; version: string | null; contract: NativePromptContract | null }

/**
 * Resolve the protected runtime exactly once using a controlled policy:
 * command lookup -> canonical CLI entry -> Pi package root -> interpreter ->
 * complete bundled event-contract probe -> content fingerprint.
 */
export async function verifyProtectedPiRuntime(options: {
    command?: string
    env?: NodeJS.ProcessEnv
    timeoutMs?: number
} = {}): Promise<VerifyRuntimeResult> {
    const env = options.env ?? process.env
    const requestedCommand = options.command ?? getAgentLaunchCommand('pi', env)
    const executable = resolveAbsoluteExecutable(requestedCommand, env)
    if (!executable) {
        return { ok: false, reason: 'pi_not_found', packageRoot: null, version: null, contract: null }
    }

    const packageRoot = findPiPackageRoot(executable)
    if (!packageRoot) {
        return { ok: false, reason: 'package_not_found', packageRoot: null, version: null, contract: null }
    }

    let packageVersion: string | null = null
    try {
        const manifest = JSON.parse(readFileSync(join(packageRoot, PI_PACKAGE_JSON), 'utf8')) as { version?: unknown }
        packageVersion = typeof manifest.version === 'string' ? manifest.version : null
    } catch {
        packageVersion = null
    }

    const shebang = readShebang(executable)
    let interpreter: { path: string; args: string[] } | null = null
    if (shebang) {
        interpreter = resolveInterpreter(shebang, env)
        if (!interpreter) {
            return { ok: false, reason: 'unsupported_shebang', packageRoot, version: packageVersion, contract: null }
        }
    }

    const contract = await probeNativePromptContract(packageRoot, {
        env,
        timeoutMs: options.timeoutMs
    })
    if (!contract.supported) {
        return { ok: false, reason: contract.reason, packageRoot, version: packageVersion, contract }
    }

    const runtime = evaluateRuntime(
        requestedCommand,
        executable,
        packageRoot,
        packageVersion,
        interpreter,
        contract
    )
    if (!runtime) {
        return { ok: false, reason: 'render_contract_mismatch', packageRoot, version: packageVersion, contract }
    }
    return { ok: true, runtime }
}

/**
 * The exact command/args used for the transport launch. In protected mode this
 * never performs another PATH lookup: the canonical verified entry and its
 * resolved interpreter are used directly.
 */
export function runtimeLaunchCommand(
    runtime: VerifiedPiRuntime,
    args: string[]
): { command: string; args: string[] } {
    if (runtime.interpreter) {
        return {
            command: runtime.interpreter.path,
            args: [...runtime.interpreter.args, runtime.executable, ...args]
        }
    }
    return { command: runtime.executable, args }
}

export class StructuredPromptUnavailableError extends Error {
    readonly code = 'HAPI_STRUCTURED_PROMPT_UNAVAILABLE'

    constructor(
        readonly reason: PromptContractReason,
        readonly packageRoot: string | null,
        readonly packageVersion: string | null
    ) {
        super(
            `Protected prompt isolation is enabled, but the installed Pi runtime does not `
            + `satisfy the verified native contract (reason=${reason}). `
            + `Refusing to start Pi so no request can be sent with unenforced context isolation. `
            + `Install an approved Pi release, or unset ${REQUIRE_STRUCTURED_PROMPT_ENV} for an `
            + `unprotected deployment.`
        )
        this.name = 'StructuredPromptUnavailableError'
    }
}

/**
 * Startup gate and runtime binding for the protected deployment.
 *
 * Native Pi catches `before_agent_start` handler failures and continues
 * building a prompt, so a throw inside the extension is not an inference
 * boundary. This gate proves the complete bundled extension-event contract and
 * returns the exact runtime descriptor the caller must launch; when it cannot,
 * Pi is never started and no provider request can be made.
 *
 * With protection off the gate returns null: the upstream-compatible bare
 * `pi` launch stays unchanged, as does the documented legacy fallback.
 */
export async function enforcePromptIsolationPolicy(options: {
    env?: NodeJS.ProcessEnv
    command?: string
    timeoutMs?: number
} = {}): Promise<VerifiedPiRuntime | null> {
    const env = options.env ?? process.env
    if (!structuredPromptRequired(env)) {
        return null
    }
    const result = await verifyProtectedPiRuntime({ ...options, env })
    if (result.ok) {
        return result.runtime
    }
    process.stderr.write(
        `[hapi] R18 protected context isolation is not enforceable `
        + `(reason=${result.reason}); Pi will not be started.\n`
    )
    throw new StructuredPromptUnavailableError(result.reason, result.packageRoot, result.version)
}
