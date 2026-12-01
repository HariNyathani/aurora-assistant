import { spawnSync } from 'node:child_process'
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, renameSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { delimiter, dirname, join } from 'node:path'
import { afterAll, afterEach, describe, expect, it, vi } from 'vitest'
import {
    REQUIRE_STRUCTURED_PROMPT_ENV,
    RuntimeIdentityChangedError,
    StructuredPromptUnavailableError,
    assertRuntimeIdentity,
    enforcePromptIsolationPolicy,
    fingerprintVerifiedRuntime,
    runtimeLaunchCommand,
    structuredPromptRequired,
    verifyProtectedPiRuntime
} from './promptCapability'

const FIXTURES: string[] = []

type BundleMode = 'supported' | 'no-options' | 'detached' | 'ignores-context' | 'no-sections'

/**
 * Minimal bundled extension runner used as a synthetic Pi runtime.
 *
 * The "supported" mode mirrors the native contract exercised by the independent
 * verifier: a mutable `systemPromptOptions.contextFiles` array shared with the
 * final renderer, structured `sections`, and both handler orders.
 */
function bundleSource(mode: BundleMode): string {
    return `
export class ExtensionRunner {
    async emitBeforeAgentStart(trigger, options) {
        const mode = ${JSON.stringify(mode)}
        const current = {
            ...options,
            sections: { ...(options.sections ?? {}) },
            contextFiles: [...(options.contextFiles ?? [])]
        }
        if (mode === 'no-sections') delete current.sections
        const snapshot = [...current.contextFiles]
        const render = (files, sections) => [
            'BASE SYNTHETIC NATIVE PROMPT',
            ...files.map((file) => file.content),
            ...Object.entries(sections).map(([name, value]) => '<' + name + '>\\n' + value + '\\n</' + name + '>')
        ].join('\\n')
        for (const ext of this.extensions) {
            for (const handler of ext.handlers.get('before_agent_start') ?? []) {
                const renderedFiles = mode === 'ignores-context' ? snapshot : current.contextFiles
                const renderedSections = mode === 'no-sections' ? {} : current.sections
                const systemPromptOptions = mode === 'detached'
                    ? { ...current, contextFiles: [...current.contextFiles] }
                    : current
                const event = mode === 'no-options'
                    ? {
                        ...trigger,
                        type: 'before_agent_start',
                        get systemPrompt() { return render(renderedFiles, renderedSections) }
                    }
                    : {
                        ...trigger,
                        type: 'before_agent_start',
                        systemPromptOptions,
                        get systemPrompt() { return render(renderedFiles, renderedSections) }
                    }
                const result = await handler(event, {})
                if (result && result.systemPrompt !== undefined) current.forceSystemPrompt = result.systemPrompt
            }
        }
        return { messages: [], systemPromptOptions: current }
    }
}
`
}

function createFixture(options: {
    mode?: BundleMode
    version?: string
    packageName?: string
    bundle?: boolean
    binSource?: string
} = {}): {
    root: string
    bin: string
    marker: string
    entry: string
} {
    const root = mkdtempSync(join(tmpdir(), 'hapi-pi-runtime-fixture-'))
    FIXTURES.push(root)
    mkdirSync(join(root, 'dist', 'bundle'), { recursive: true })
    mkdirSync(join(root, 'bin'), { recursive: true })
    writeFileSync(join(root, 'package.json'), JSON.stringify({
        name: options.packageName ?? '@earendil-works/pi-coding-agent',
        version: options.version ?? '9.9.9-fixture'
    }))
    if (options.bundle !== false) {
        writeFileSync(join(root, 'dist', 'bundle', 'index.js'), bundleSource(options.mode ?? 'supported'))
    }
    const marker = join(root, 'launch.marker')
    const entry = join(root, 'bin', 'pi')
    writeFileSync(entry, options.binSource ?? `#!/usr/bin/env node
require('node:fs').appendFileSync(${JSON.stringify(marker)}, 'launch\\n')
`)
    chmodSync(entry, 0o755)
    return { root, bin: entry, marker, entry }
}

function readMarker(marker: string): number {
    return existsSync(marker) ? readFileSync(marker, 'utf8').split('\n').filter(Boolean).length : 0
}

function pathWith(...entries: string[]): string {
    return [...entries, dirname(process.execPath), '/usr/bin', '/bin'].join(delimiter)
}

afterEach(() => {
    vi.unstubAllEnvs()
    vi.restoreAllMocks()
})

afterAll(() => {
    for (const root of FIXTURES.splice(0)) {
        rmSync(root, { recursive: true, force: true })
    }
})

describe('protected runtime resolution', () => {
    it('verifies the complete bundled event contract in both extension orders', async () => {
        const fixture = createFixture()

        const result = await verifyProtectedPiRuntime({
            command: fixture.bin,
            env: { PATH: pathWith(dirname(fixture.bin)) }
        })

        expect(result.ok).toBe(true)
        if (!result.ok) return
        expect(result.runtime.executable).toBe(realpathSync(fixture.entry))
        expect(result.runtime.packageRoot).toBe(fixture.root)
        expect(result.runtime.packageVersion).toBe('9.9.9-fixture')
        expect(result.runtime.interpreter).toMatchObject({ args: [] })
        expect(result.runtime.interpreter?.path).toBe(realpathSync(process.execPath))
        expect(result.runtime.contract.supported).toBe(true)
        expect(result.runtime.contract.orders).toEqual([
            expect.objectContaining({
                order: 'hapi-first',
                optionsPresent: true,
                contextFilesIsArray: true,
                sectionsPresent: true,
                excludedAbsent: true,
                permittedPresent: true,
                hapiCount: 1,
                forceAbsent: true,
                mutatedContextExcludesPath: true
            }),
            expect.objectContaining({
                order: 'filter-first',
                optionsPresent: true,
                contextFilesIsArray: true,
                sectionsPresent: true,
                excludedAbsent: true,
                permittedPresent: true,
                hapiCount: 1,
                forceAbsent: true,
                mutatedContextExcludesPath: true
            })
        ])
        expect(result.runtime.fingerprint).toMatch(/^[0-9a-f]{64}$/)
        expect(fingerprintVerifiedRuntime(result.runtime)).toBe(result.runtime.fingerprint)
        expect(readMarker(fixture.marker)).toBe(0)
    })

    it.each([
        ['no-options', 'event_options_missing'],
        ['detached', 'context_files_detached'],
        ['ignores-context', 'context_filter_ineffective'],
        ['no-sections', 'sections_unsupported']
    ] as const)('rejects the %s event contract with %s', async (mode, reason) => {
        const fixture = createFixture({ mode, version: '1.7.0' })

        const result = await verifyProtectedPiRuntime({
            command: fixture.bin,
            env: { PATH: pathWith(dirname(fixture.bin)) }
        })

        expect(result.ok).toBe(false)
        if (result.ok) return
        expect(result.reason).toBe(reason)
        expect(result.version).toBe('1.7.0')
    })

    it('does not trust a version string for a runtime that fails the contract', async () => {
        const spoofed = createFixture({ mode: 'detached', version: '1.7.0' })

        const result = await verifyProtectedPiRuntime({
            command: spoofed.bin,
            env: { PATH: pathWith(dirname(spoofed.bin)) }
        })

        expect(result.ok).toBe(false)
        if (result.ok) return
        expect(result.reason).toBe('context_files_detached')
    })

    it('reports missing executable, non-Pi package and missing bundle distinctly', async () => {
        expect(await verifyProtectedPiRuntime({
            command: '/nonexistent/pi',
            env: { PATH: pathWith() }
        })).toMatchObject({ ok: false, reason: 'pi_not_found' })

        const notPi = createFixture({ packageName: 'other-package' })
        expect(await verifyProtectedPiRuntime({
            command: notPi.bin,
            env: { PATH: pathWith(dirname(notPi.bin)) }
        })).toMatchObject({ ok: false, reason: 'package_not_found' })

        const noBundle = createFixture({ bundle: false })
        expect(await verifyProtectedPiRuntime({
            command: noBundle.bin,
            env: { PATH: pathWith(dirname(noBundle.bin)) }
        })).toMatchObject({ ok: false, reason: 'bundle_unavailable' })
    })

    it('is a no-op in compatibility mode', async () => {
        const fixture = createFixture({ mode: 'no-options' })

        expect(await enforcePromptIsolationPolicy({
            env: {},
            command: fixture.bin
        })).toBeNull()
    })

    it('returns the descriptor in protected mode and refuses unsupported contracts', async () => {
        const supported = createFixture()
        const runtime = await enforcePromptIsolationPolicy({
            env: { [REQUIRE_STRUCTURED_PROMPT_ENV]: '1', PATH: pathWith(dirname(supported.bin)) },
            command: supported.bin
        })
        expect(runtime).toMatchObject({ packageVersion: '9.9.9-fixture' })

        const unsupported = createFixture({ mode: 'no-sections' })
        const stderr = vi.spyOn(process.stderr, 'write').mockImplementation(() => true)
        const failure = await enforcePromptIsolationPolicy({
            env: { [REQUIRE_STRUCTURED_PROMPT_ENV]: '1', PATH: pathWith(dirname(unsupported.bin)) },
            command: unsupported.bin
        }).catch((error: unknown) => error)
        expect(failure).toBeInstanceOf(StructuredPromptUnavailableError)
        expect((failure as StructuredPromptUnavailableError).reason).toBe('sections_unsupported')
        expect(stderr.mock.calls.map((call) => String(call[0])).join('')).toContain('reason=sections_unsupported')
    })

    it('parses the protected flag safely', () => {
        for (const value of ['1', 'true', 'TRUE', 'yes', ' Yes ']) {
            expect(structuredPromptRequired({ [REQUIRE_STRUCTURED_PROMPT_ENV]: value })).toBe(true)
        }
        for (const value of ['', '0', 'false', 'no', 'perhaps', undefined]) {
            expect(structuredPromptRequired({ [REQUIRE_STRUCTURED_PROMPT_ENV]: value })).toBe(false)
        }
    })
})

describe('verified runtime launch binding', () => {
    async function verified(fixture: ReturnType<typeof createFixture>) {
        const result = await verifyProtectedPiRuntime({
            command: fixture.bin,
            env: { PATH: pathWith(dirname(fixture.bin)) }
        })
        if (!result.ok) throw new Error(`fixture not verified: ${result.reason}`)
        return result.runtime
    }

    function launch(runtime: Awaited<ReturnType<typeof verified>>, args: string[]) {
        const command = runtimeLaunchCommand(runtime, args)
        return spawnSync(command.command, command.args, {
            encoding: 'utf8',
            env: { PATH: pathWith() },
            timeout: 20_000
        })
    }

    it('launches the verified canonical entry after PATH changes', async () => {
        const a = createFixture()
        const b = createFixture()
        const runtime = await verified(a)

        const result = launch(runtime, ['--version'])
        expect(result.status).toBe(0)
        expect(readMarker(a.marker)).toBe(1)
        expect(readMarker(b.marker)).toBe(0)

        // A later PATH change cannot redirect the recorded launch.
        const switched = spawnSync(runtimeLaunchCommand(runtime, ['--version']).command, [
            ...runtimeLaunchCommand(runtime, ['--version']).args
        ], {
            encoding: 'utf8',
            env: { PATH: pathWith(dirname(b.bin)) },
            timeout: 20_000
        })
        expect(switched.status).toBe(0)
        expect(readMarker(a.marker)).toBe(2)
        expect(readMarker(b.marker)).toBe(0)
    })

    it('is stable when the resolving symlink is repointed', async () => {
        const a = createFixture()
        const b = createFixture()
        const link = join(a.root, 'linked-pi')
        symlinkSync(a.entry, link)
        const result = await verifyProtectedPiRuntime({
            command: link,
            env: { PATH: pathWith() }
        })
        if (!result.ok) throw new Error(result.reason)

        renameSync(link, `${link}.old`)
        symlinkSync(b.entry, link)

        const launched = launch(result.runtime, ['--version'])
        expect(launched.status).toBe(0)
        expect(readMarker(a.marker)).toBe(1)
        expect(readMarker(b.marker)).toBe(0)
    })

    it('resolves a relative PATH entry against the verification working directory', async () => {
        const fixtureA = createFixture()
        const fixtureB = createFixture()
        const dirA = fixtureA.root
        const dirB = fixtureB.root
        mkdirSync(join(dirA, 'relbin'), { recursive: true })
        mkdirSync(join(dirB, 'relbin'), { recursive: true })
        writeFileSync(join(dirA, 'relbin', 'pi'), readFileSync(fixtureA.entry))
        chmodSync(join(dirA, 'relbin', 'pi'), 0o755)
        writeFileSync(join(dirB, 'relbin', 'pi'), readFileSync(fixtureB.entry))
        chmodSync(join(dirB, 'relbin', 'pi'), 0o755)

        const previousCwd = process.cwd()
        try {
            process.chdir(dirA)
            const result = await verifyProtectedPiRuntime({
                command: 'pi',
                env: { PATH: `relbin${delimiter}${dirname(process.execPath)}` }
            })
            if (!result.ok) throw new Error(result.reason)
            expect(result.runtime.executable).toBe(realpathSync(join(dirA, 'relbin', 'pi')))

            process.chdir(dirB)
            const launched = launch(result.runtime, ['--version'])
            expect(launched.status).toBe(0)
            expect(readMarker(fixtureA.marker)).toBe(1)
            expect(readMarker(fixtureB.marker)).toBe(0)
        } finally {
            process.chdir(previousCwd)
        }
    })

    it('rejects a runtime whose identity changes between verification and launch', async () => {
        const fixture = createFixture()
        const runtime = await verified(fixture)

        const bundle = join(fixture.root, 'dist', 'bundle', 'index.js')
        writeFileSync(bundle, `${readFileSync(bundle, 'utf8')}\n// modified after verification\n`)

        expect(() => assertRuntimeIdentity(runtime)).toThrow(RuntimeIdentityChangedError)
        expect(() => assertRuntimeIdentity(runtime)).toThrow(/changed before launch/)
        expect(readMarker(fixture.marker)).toBe(0)
    })

    it('refuses a runtime whose canonical entry disappears', async () => {
        const fixture = createFixture()
        const runtime = await verified(fixture)
        rmSync(fixture.entry)

        expect(() => assertRuntimeIdentity(runtime)).toThrow(RuntimeIdentityChangedError)
    })

    it('builds interpreter-prefixed launch arguments from the shebang', async () => {
        const fixture = createFixture({
            binSource: `#!/usr/bin/env -S node --no-warnings
require('node:fs').appendFileSync(${JSON.stringify(join(tmpdir(), 'sf2-unused-marker'))}, 'x')
`
        })
        const runtime = await verified(fixture)

        expect(runtimeLaunchCommand(runtime, ['--mode', 'rpc'])).toEqual({
            command: realpathSync(process.execPath),
            args: ['--no-warnings', realpathSync(fixture.entry), '--mode', 'rpc']
        })
    })

    it('rejects an unresolvable env shebang program', async () => {
        const fixture = createFixture({
            binSource: '#!/usr/bin/env definitely-not-a-real-interpreter\n'
        })

        const result = await verifyProtectedPiRuntime({
            command: fixture.bin,
            env: { PATH: '/usr/bin:/bin' }
        })

        expect(result).toMatchObject({ ok: false, reason: 'unsupported_shebang' })
    })
})
