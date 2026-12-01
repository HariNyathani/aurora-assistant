import { spawn } from 'node:child_process'
import { getAgentLaunchCommand } from '@/agent/agentLaunchCommand'
import { homedir } from 'node:os'
import { parse } from 'node:path'
import type { PiModelSummary, PiModelsResponse } from '@hapi/protocol/apiTypes'
import { parsePiModels } from '../../pi/schemas'
import { killProcessByChildProcess } from '../../utils/process'
import { getErrorMessage } from './rpcResponses'

export type ListPiModelsForMachineRequest = Record<string, never>

export type ListPiModelsForMachineResponse = PiModelsResponse

interface CacheEntry {
    expiresAt: number
    response: ListPiModelsForMachineResponse
}

const CACHE_TTL_MS = 60_000
const PROBE_TIMEOUT_MS = 15_000
const cache = new Map<string, CacheEntry>()
const inflight = new Map<string, Promise<ListPiModelsForMachineResponse>>()

/**
 * Machine-level Pi model discovery via a short-lived `pi --mode rpc` probe.
 *
 * The previous `pi --list-models` text-table probe lost every field the
 * table does not print — most importantly `thinkingLevelMap`, so the
 * create-session form could never offer model-accurate thinking levels
 * (xhigh/max are map-opt-in and were permanently hidden). The RPC probe
 * returns the same full model records as the session-scoped
 * `get_available_models` RPC and goes through the same `parsePiModels`
 * schema, so machine-level and session-level catalogs cannot drift.
 *
 * Extensions must stay enabled: `pi.registerProvider` lets an extension
 * contribute whole model providers, and the old `--list-models` probe listed
 * those models. Verified with a project-local `.pi/extensions` provider:
 * `--no-extensions` returned 29 models while the default run and the old table
 * probe both returned 30 (the extension's model present). Disabling them would
 * silently hide those models from the create-session form only.
 *
 * Discovery that cannot contribute models is still disabled (`--no-session`,
 * `--no-skills`, `--no-prompt-templates`, `--no-tools`): no session file is
 * written and no skill/prompt/tool loading is paid for. The probe still starts
 * faster than the old table probe (~2.1s vs ~1.6-2.4s measured, with a 60s
 * cache in front of it).
 *
 * The probe additionally issues a read-only `get_state` so the response's
 * `currentModelId` carries the workspace's authoritative Pi default (its
 * `.pi/settings.json` `defaultModel`, verified: probing from the workspace
 * root reports the configured default while probing from `$HOME` reports the
 * global fallback). Clients use it as the deterministic default-selection
 * source for new drafts instead of the catalog's first entry. When the runner
 * passes its primary workspace root the probe also sees that root's local
 * extension providers, matching what a session spawned there would see.
 */
const PI_PROBE_ARGS = [
    '--mode', 'rpc',
    '--no-session',
    '--no-skills',
    '--no-prompt-templates',
    '--no-tools',
] as const

const PROBE_RPC_ID = 'hapi-machine-models-probe'
const PROBE_STATE_RPC_ID = 'hapi-machine-models-probe-state'

/** Grace period for `get_state` after the catalog has already arrived. */
const PROBE_STATE_GRACE_MS = 2_000

/**
 * Result of scanning one RPC stdout line for the probe response.
 *
 * - `null`: unrelated traffic (events, other responses, non-JSON noise).
 * - `models`: successful get_available_models response for our probe id.
 * - `state`: the get_state response (success or explicit failure — a failed
 *   state read only means the default is unknown, never a probe failure).
 * - `error`: explicit failure response — surface Pi's own error text
 *   immediately instead of letting the probe run into the generic timeout
 *   (the RPC child is interactive and will not exit on its own).
 */
export type PiModelsProbeLineResult =
    | { kind: 'models'; models: PiModelSummary[] }
    | { kind: 'state'; modelId: string | null; provider: string | null }
    | { kind: 'error'; error: string }

/**
 * Extract the provider-qualified model from a native get_state payload.
 * Provider is optional in Pi's schema; when absent the caller may use a unique
 * bare id, but must never guess between duplicate ids.
 */
function currentModelOf(stateData: unknown): { modelId: string; provider: string | null } | null {
    if (typeof stateData !== 'object' || stateData === null) return null
    const model = (stateData as Record<string, unknown>).model
    if (typeof model !== 'object' || model === null) return null
    const id = (model as Record<string, unknown>).id ?? (model as Record<string, unknown>).modelId
    if (typeof id !== 'string' || !id.trim()) return null
    const rawProvider = (model as Record<string, unknown>).provider
    const provider = typeof rawProvider === 'string' && rawProvider.trim() ? rawProvider.trim() : null
    return { modelId: id.trim(), provider }
}

export function parsePiModelsProbeLine(line: string): PiModelsProbeLineResult | null {
    const trimmed = line.trim()
    if (!trimmed.startsWith('{')) return null
    let parsed: unknown
    try {
        parsed = JSON.parse(trimmed)
    } catch {
        return null
    }
    if (typeof parsed !== 'object' || parsed === null) return null
    const record = parsed as Record<string, unknown>
    if (record.type !== 'response') return null
    // Only accept responses to our own request ids so a future probe that
    // multiplexes RPCs cannot mis-attribute another call's response.
    if (record.id === PROBE_STATE_RPC_ID && record.command === 'get_state') {
        const model = record.success === true ? currentModelOf(record.data) : null
        return {
            kind: 'state',
            modelId: model?.modelId ?? null,
            provider: model?.provider ?? null,
        }
    }
    if (record.command !== 'get_available_models' || record.id !== PROBE_RPC_ID) return null
    if (record.success !== true) {
        const error = typeof record.error === 'string' && record.error.trim()
            ? record.error
            : 'Pi rejected the model probe request'
        return { kind: 'error', error }
    }
    return { kind: 'models', models: parsePiModels(record.data) }
}

/**
 * Working directory for the probe child.
 *
 * Normally the runner's primary workspace root when the caller provides one
 * (a machine catalog should see the models and the `defaultModel` of the
 * workspace new sessions spawn into), else the runner's own cwd. A runner
 * started inside a project must keep seeing that project's `.pi/extensions`
 * providers, which the replaced `--list-models` probe also surfaced
 * (verified: a project-local provider is present from the project dir and
 * absent from home).
 *
 * A filesystem root is the exception. Under launchd/systemd the runner cwd is
 * `/`, and starting Pi there is pathological — project discovery plus
 * extensions that scan from the working directory walk the entire tree.
 * Measured on macOS with 9 global extensions: 16.8s at `/` (past
 * PROBE_TIMEOUT_MS, so discovery failed on every call) versus 1.3s at home
 * and 2.8s in a real project. There is no project to discover at a root
 * anyway, so home loses nothing there.
 */
export function resolveProbeCwd(explicit?: string): string {
    const requested = explicit?.trim() || undefined
    let cwd: string
    try {
        cwd = requested ?? process.cwd()
    } catch {
        // cwd can be gone (deleted directory); home is always resolvable.
        return homedir()
    }
    return cwd === parse(cwd).root ? homedir() : cwd
}

function runPiModelsProbe(probeCwd?: string): Promise<ListPiModelsForMachineResponse> {
    return new Promise((resolve, reject) => {
        const child = spawn(getAgentLaunchCommand('pi'), [...PI_PROBE_ARGS], {
            env: process.env,
            // Probe from the caller's workspace (or the runner cwd), falling
            // back to home at a filesystem root (see resolveProbeCwd).
            cwd: resolveProbeCwd(probeCwd),
            stdio: ['pipe', 'pipe', 'pipe'],
            shell: process.platform === 'win32',
            windowsHide: process.platform === 'win32',
        })
        let stdoutBuffer = ''
        let stderr = ''
        let settled = false
        let models: PiModelSummary[] | null = null
        let currentModelId: string | null = null
        let currentProvider: string | null = null
        let stateArrived = false
        let stateGrace: ReturnType<typeof setTimeout> | null = null

        const settleWithCatalog = () => {
            // The catalog is the answer; get_state is a best-effort extra.
            // Once it arrives (or the short grace expires) resolve with
            // whatever default is known.
            if (stateGrace) clearTimeout(stateGrace)
            finish(() => resolve({
                success: true,
                availableModels: models ?? [],
                currentModelId,
                currentProvider,
            }))
        }

        const finish = (settle: () => void) => {
            if (settled) return
            settled = true
            clearTimeout(timeout)
            if (stateGrace) clearTimeout(stateGrace)
            // The probe child has no further use once the response (or a
            // failure) landed; never leave an interactive pi process behind.
            // killProcessByChildProcess tears down the whole tree (taskkill /T
            // on Windows, where shell:true makes `child` the shell; tree kill
            // on Unix) and returns false when something survived.
            //
            // A surviving process must not be ignored: the Windows graceful
            // path is `taskkill /T` without /F and escalates nothing on its
            // own, so a repeatedly-refused probe child would accumulate
            // interactive Pi processes. Escalate to the forced path, and only
            // settle once the tree is confirmed gone — the caller never
            // observes completion while a probe child is still alive.
            void (async () => {
                // No pid means the child never started (e.g. spawn ENOENT):
                // there is nothing to leak, and the real spawn error is
                // already on its way through the 'error' handler.
                if (!child.pid) {
                    settle()
                    return
                }
                let stopped = false
                try {
                    stopped = await killProcessByChildProcess(child, false)
                    if (!stopped) {
                        stopped = await killProcessByChildProcess(child, true)
                    }
                } catch {
                    stopped = false
                }
                if (!stopped) {
                    // Report the leak instead of caching a result that came
                    // with an orphaned child; the next call re-probes.
                    reject(new Error(
                        `Pi model probe could not be stopped (pid ${child.pid ?? 'unknown'}); refusing to report a result with a surviving probe process`
                    ))
                    return
                }
                settle()
            })()
        }

        const timeout = setTimeout(() => {
            finish(() => reject(new Error('Pi model discovery timed out')))
        }, PROBE_TIMEOUT_MS)

        child.stdout?.on('data', (chunk) => {
            stdoutBuffer += chunk.toString()
            // The RPC stream is line-delimited JSON; scan every complete line
            // for the probe responses and ignore the rest (lifecycle events,
            // unrelated responses).
            let newlineIndex = stdoutBuffer.indexOf('\n')
            while (newlineIndex !== -1 && !settled) {
                const line = stdoutBuffer.slice(0, newlineIndex)
                stdoutBuffer = stdoutBuffer.slice(newlineIndex + 1)
                newlineIndex = stdoutBuffer.indexOf('\n')
                const probeResult = parsePiModelsProbeLine(line)
                if (probeResult === null) continue
                if (probeResult.kind === 'error') {
                    // Explicit RPC failure: surface Pi's own error right away
                    // instead of degrading it into the generic timeout.
                    finish(() => reject(new Error(probeResult.error)))
                    return
                }
                if (probeResult.kind === 'state') {
                    currentModelId = probeResult.modelId
                    currentProvider = probeResult.provider
                    stateArrived = true
                    if (models !== null) settleWithCatalog()
                    continue
                }
                models = probeResult.models
                if (stateArrived) {
                    settleWithCatalog()
                } else if (stateGrace === null) {
                    // The catalog landed first: wait briefly for get_state so
                    // the authoritative default rides along, but never long
                    // enough to approach the probe timeout.
                    stateGrace = setTimeout(() => {
                        if (!settled) settleWithCatalog()
                    }, PROBE_STATE_GRACE_MS)
                }
            }
        })
        child.stderr?.on('data', (chunk) => {
            stderr += chunk.toString()
        })
        child.on('error', (error) => {
            finish(() => reject(error))
        })
        child.on('close', (code) => {
            finish(() => reject(new Error(
                stderr.trim() || `pi exited with code ${code ?? 'unknown'} before answering the model probe`
            )))
        })
        // pi exiting before the request lands must surface as the close-path
        // error, not an unhandled EPIPE crash.
        child.stdin?.on('error', () => { /* handled via close */ })
        child.stdin?.write(`${JSON.stringify({ id: PROBE_RPC_ID, type: 'get_available_models' })}\n`)
        child.stdin?.write(`${JSON.stringify({ id: PROBE_STATE_RPC_ID, type: 'get_state' })}\n`)
    })
}

/** Clear the module-level probe cache and in-flight map between tests. */
export function _resetPiModelsCacheForTests(): void {
    cache.clear()
    inflight.clear()
}

/** Cache key for one probe working directory. */
function probeCacheKey(probeCwd?: string): string {
    return probeCwd?.trim() || 'default'
}

export async function listPiModelsForMachine(probeCwd?: string): Promise<ListPiModelsForMachineResponse> {
    const key = probeCacheKey(probeCwd)
    const now = Date.now()
    const cached = cache.get(key)
    if (cached && cached.expiresAt > now) {
        return cached.response
    }

    const existing = inflight.get(key)
    if (existing) {
        return existing
    }

    const pending = runPiModelsProbe(probeCwd)
        .then((response) => {
            cache.set(key, { expiresAt: now + CACHE_TTL_MS, response })
            inflight.delete(key)
            return response
        })
        .catch((error) => {
            inflight.delete(key)
            throw new Error(getErrorMessage(error, 'Failed to list Pi models'))
        })
    inflight.set(key, pending)
    return pending
}
