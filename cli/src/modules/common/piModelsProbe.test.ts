import { EventEmitter } from 'node:events'
import { homedir } from 'node:os'
import { parse } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const { spawnMock, killMock } = vi.hoisted(() => ({
    spawnMock: vi.fn(),
    killMock: vi.fn(),
}))

vi.mock('node:child_process', async (importOriginal) => {
    const actual = await importOriginal<typeof import('node:child_process')>()
    return { ...actual, spawn: spawnMock }
})

vi.mock('../../utils/process', () => ({
    killProcessByChildProcess: killMock,
}))

import { _resetPiModelsCacheForTests, listPiModelsForMachine } from './piModels'

const PROBE_RPC_ID = 'hapi-machine-models-probe'
const PROBE_STATE_RPC_ID = 'hapi-machine-models-probe-state'

class FakeChild extends EventEmitter {
    stdout = new EventEmitter()
    stderr = new EventEmitter()
    stdin = Object.assign(new EventEmitter(), { write: vi.fn() })
    pid: number | undefined = 4242
    kill = vi.fn()
    stateWrites: string[] = []

    emitModelsResponse(models: Array<Record<string, unknown>>): void {
        this.stdout.emit('data', `${JSON.stringify({
            id: PROBE_RPC_ID,
            type: 'response',
            command: 'get_available_models',
            success: true,
            data: { models },
        })}\n`)
    }

    emitStateResponse(model: Record<string, unknown> | null): void {
        this.stdout.emit('data', `${JSON.stringify({
            id: PROBE_STATE_RPC_ID,
            type: 'response',
            command: 'get_state',
            success: true,
            data: model === null ? {} : { model },
        })}\n`)
    }

    emitStateFailure(): void {
        this.stdout.emit('data', `${JSON.stringify({
            id: PROBE_STATE_RPC_ID,
            type: 'response',
            command: 'get_state',
            success: false,
            error: 'no session',
        })}\n`)
    }

    /** State first, then models: both arrived, settle is immediate. */
    emitCatalog(models: Array<Record<string, unknown>>, stateModel: Record<string, unknown> | null = null): void {
        this.emitStateResponse(stateModel)
        this.emitModelsResponse(models)
    }
}

let child: FakeChild

beforeEach(() => {
    _resetPiModelsCacheForTests()
    child = new FakeChild()
    spawnMock.mockReset()
    spawnMock.mockImplementation(() => child)
    killMock.mockReset()
})

afterEach(() => {
    vi.useRealTimers()
})

describe('runPiModelsProbe spawn', () => {
    it('probes from the runner cwd so project-local providers stay visible', async () => {
        // A runner started inside a project must keep seeing that project's
        // .pi/extensions providers, which the replaced --list-models probe
        // also surfaced.
        killMock.mockResolvedValue(true)
        const cwdSpy = vi.spyOn(process, 'cwd').mockReturnValue('/work/project')

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        await pending

        expect(spawnMock).toHaveBeenCalledWith(
            'pi',
            expect.any(Array),
            expect.objectContaining({ cwd: '/work/project' }),
        )
        cwdSpy.mockRestore()
    })

    it('falls back to home when the runner cwd is a filesystem root', async () => {
        // Under launchd/systemd the runner cwd is `/`, where a Pi startup that
        // loads extensions took 16.8s locally and blew the 15s timeout on every
        // call (1.3s from home). No project exists at a root to lose.
        killMock.mockResolvedValue(true)
        const cwdSpy = vi.spyOn(process, 'cwd').mockReturnValue(parse(process.cwd()).root)

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        await pending

        expect(spawnMock).toHaveBeenCalledWith(
            'pi',
            expect.any(Array),
            expect.objectContaining({ cwd: homedir() }),
        )
        cwdSpy.mockRestore()
    })

    it('falls back to home when the runner cwd cannot be resolved', async () => {
        // A deleted working directory makes process.cwd() throw; home always
        // resolves, so discovery must not die with it.
        killMock.mockResolvedValue(true)
        const cwdSpy = vi.spyOn(process, 'cwd').mockImplementation(() => {
            throw new Error('ENOENT: uv_cwd')
        })

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        await pending

        expect(spawnMock).toHaveBeenCalledWith(
            'pi',
            expect.any(Array),
            expect.objectContaining({ cwd: homedir() }),
        )
        cwdSpy.mockRestore()
    })

    it('keeps extensions enabled so registered providers still surface', async () => {
        // pi.registerProvider lets an extension contribute whole providers, and
        // the replaced `--list-models` probe listed those models.
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        await pending

        const args = spawnMock.mock.calls[0]?.[1] as string[]
        expect(args).not.toContain('--no-extensions')
        expect(args).toEqual(expect.arrayContaining(['--mode', 'rpc', '--no-session']))
    })
})

describe('runPiModelsProbe teardown', () => {
    it('escalates to a forced kill when the graceful teardown reports survivors', async () => {
        killMock.mockResolvedValueOnce(false).mockResolvedValueOnce(true)

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        const response = await pending

        expect(response.availableModels).toEqual([{ provider: 'p1', modelId: 'm1' }])
        expect(killMock).toHaveBeenNthCalledWith(1, child, false)
        expect(killMock).toHaveBeenNthCalledWith(2, child, true)
    })

    it('rejects and caches nothing when even the forced teardown fails', async () => {
        killMock.mockResolvedValue(false)

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        await expect(pending).rejects.toThrow(/could not be stopped/)

        // A surviving probe child must not leave a cached catalog behind: the
        // next call has to re-probe rather than serve a result that came with
        // an orphan.
        killMock.mockReset()
        killMock.mockResolvedValue(true)
        const secondChild = new FakeChild()
        spawnMock.mockImplementation(() => secondChild)

        const second = listPiModelsForMachine()
        secondChild.emitCatalog([{ id: 'm2', provider: 'p2' }])
        await expect(second).resolves.toMatchObject({
            availableModels: [{ provider: 'p2', modelId: 'm2' }],
        })
        expect(spawnMock).toHaveBeenCalledTimes(2)
    })

    it('does not report a teardown failure when the child never started', async () => {
        child.pid = undefined
        killMock.mockResolvedValue(false)

        const pending = listPiModelsForMachine()
        child.emit('error', new Error('spawn pi ENOENT'))

        // The spawn failure must survive as-is instead of being replaced by a
        // misleading "could not be stopped" error.
        await expect(pending).rejects.toThrow(/ENOENT/)
        expect(killMock).not.toHaveBeenCalled()
    })

    it('tears the tree down once on the timeout path', async () => {
        vi.useFakeTimers()
        killMock.mockResolvedValue(true)

        // Attach the rejection assertion before advancing timers so the
        // rejection can never escape as an unhandled one.
        const assertion = expect(listPiModelsForMachine()).rejects.toThrow(/timed out/)
        await vi.advanceTimersByTimeAsync(15_000)
        await assertion
        expect(killMock).toHaveBeenCalledWith(child, false)
    })
})

describe('runPiModelsProbe authoritative default', () => {
    it('reports the workspace default from get_state as currentModelId', async () => {
        // The probe reads the workspace's .pi/settings.json defaultModel via a
        // read-only get_state so clients can seed a deterministic default
        // instead of the catalog's first entry.
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'codestral', provider: 'mistral' }], { id: 'deepseek-v4-1-flash-1017', provider: 'mistral' })
        const response = await pending

        expect(response.currentModelId).toBe('deepseek-v4-1-flash-1017')
        expect(response.currentProvider).toBe('mistral')
        expect(response.availableModels).toEqual([{ provider: 'mistral', modelId: 'codestral' }])
        // Both RPCs ride the same probe child.
        const writes = child.stdin.write.mock.calls.map((call) => String(call[0]))
        expect(writes).toHaveLength(2)
        expect(JSON.parse(writes[0])).toMatchObject({ id: PROBE_RPC_ID, type: 'get_available_models' })
        expect(JSON.parse(writes[1])).toMatchObject({ id: PROBE_STATE_RPC_ID, type: 'get_state' })
    })

    it('accepts modelId when get_state reports no id', async () => {
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }], { modelId: 'by-model-id', provider: 'p1' })
        const response = await pending

        expect(response.currentModelId).toBe('by-model-id')
        expect(response.currentProvider).toBe('p1')
    })

    it('resolves immediately when get_state already answered', async () => {
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine()
        child.emitStateResponse({ id: 'default-model', provider: 'p1' })
        child.emitModelsResponse([{ id: 'm1', provider: 'p1' }])
        const response = await pending

        expect(response.currentModelId).toBe('default-model')
        expect(response.currentProvider).toBe('p1')
    })

    it('waits a short grace for get_state after the catalog lands, then reports a null default', async () => {
        // A missing get_state must not fail the catalog; the default is
        // simply unknown and the probe resolves after a bounded grace.
        vi.useFakeTimers()
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine()
        child.emitModelsResponse([{ id: 'm1', provider: 'p1' }])
        const assertion = expect(pending).resolves.toMatchObject({
            availableModels: [{ provider: 'p1', modelId: 'm1' }],
            currentModelId: null,
            currentProvider: null,
        })
        await vi.advanceTimersByTimeAsync(2_000)
        await assertion
    })

    it('treats an explicit get_state failure as an unknown default, not a probe failure', async () => {
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine()
        child.emitStateFailure()
        child.emitModelsResponse([{ id: 'm1', provider: 'p1' }])
        const response = await pending

        expect(response.success).toBe(true)
        expect(response.currentModelId).toBeNull()
        expect(response.currentProvider).toBeNull()
    })

    it('reports no provider when get_state omits it', async () => {
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine()
        child.emitCatalog([{ id: 'm1', provider: 'p1' }], { id: 'bare-default' })
        const response = await pending

        expect(response.currentModelId).toBe('bare-default')
        expect(response.currentProvider).toBeNull()
    })

    it('probes from the provided workspace root', async () => {
        // The machine daemon passes its primary workspace root so the catalog
        // (and default) match the workspace new sessions spawn into.
        killMock.mockResolvedValue(true)

        const pending = listPiModelsForMachine('/ws/root')
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        await pending

        expect(spawnMock).toHaveBeenCalledWith(
            'pi',
            expect.any(Array),
            expect.objectContaining({ cwd: '/ws/root' }),
        )
    })

    it('caches per probe directory', async () => {
        killMock.mockResolvedValue(true)

        const first = listPiModelsForMachine('/ws/one')
        child.emitCatalog([{ id: 'm1', provider: 'p1' }])
        await first

        const second = listPiModelsForMachine('/ws/two')
        child.emitCatalog([{ id: 'm2', provider: 'p2' }])
        await second
        expect(spawnMock).toHaveBeenCalledTimes(2)

        // Same directory again inside the TTL: served from the cache.
        await listPiModelsForMachine('/ws/one')
        expect(spawnMock).toHaveBeenCalledTimes(2)
    })
})
