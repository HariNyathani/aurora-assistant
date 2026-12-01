import { afterAll, beforeAll, describe, expect, it } from 'bun:test'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

/**
 * R16 residual condition: `createWebApp()` must not let raw exceptions reach
 * stdout/stderr through Hono's default error handler.
 *
 * These cases drive the real application in a separate process, so the
 * assertions cover the process output a service manager captures — not just an
 * injected logger. The probe deliberately does not install `app.onError`.
 */
const PROBE = join(import.meta.dir, 'testHelpers', 'errorBoundaryProbe.ts')

const MARKERS = {
    generic: 'R16_GENERIC_EXCEPTION_CANARY',
    token: 'R16_SYNTHETIC_TOKEN_CANARY_9f3a72',
    url: 'R16_URL_TOKEN_CANARY_4c81',
    path: '/home/demo/synthetic-private/R16_PRIVATE_PATH_CANARY/notes.md',
    query: 'R16_QUERY_CANARY_7d20'
} as const

type CaseResult = {
    name: string
    status: number
    statusText: string
    contentType: string | null
    cacheControl: string | null
    headers: Record<string, string>
    body: string
}

type ProbeOutput = {
    exitCode: number | null
    stdout: string
    stderr: string
    cases: CaseResult[]
    caseMap: Map<string, CaseResult>
    resultsDir: string
}

let probe: ProbeOutput

function spawnProbe(): ProbeOutput {
    const resultsDir = mkdtempSync(join(tmpdir(), 'hapi-r16-error-boundary-'))
    const outFile = join(resultsDir, 'results.json')
    const home = join(resultsDir, 'home')
    const dist = join(resultsDir, 'dist')
    const result = Bun.spawnSync([process.execPath, PROBE], {
        env: {
            ...process.env,
            HAPI_HOME: home,
            PROBE_HOME: home,
            PROBE_DIST: dist,
            PROBE_OUT: outFile,
            PROBE_GENERIC: MARKERS.generic,
            PROBE_TOKEN: MARKERS.token,
            PROBE_URL: MARKERS.url,
            PROBE_PATH: MARKERS.path,
            PROBE_QUERY: MARKERS.query
        },
        timeout: 30_000
    })
    const stdout = result.stdout.toString()
    const stderr = result.stderr.toString()
    let cases: CaseResult[] = []
    if (result.exitCode === 0) {
        cases = (JSON.parse(readFileSync(outFile, 'utf8')) as { cases: CaseResult[] }).cases
    }
    return {
        exitCode: result.exitCode,
        stdout,
        stderr,
        cases,
        caseMap: new Map(cases.map((entry) => [entry.name, entry])),
        resultsDir
    }
}

beforeAll(() => {
    probe = spawnProbe()
})

afterAll(() => {
    if (probe?.resultsDir) rmSync(probe.resultsDir, { recursive: true, force: true })
})

function expectNoMarker(text: string) {
    for (const marker of [MARKERS.generic, MARKERS.token, MARKERS.url, MARKERS.path, MARKERS.query]) {
        expect(text).not.toContain(marker)
    }
    expect(text).not.toContain('Bearer ')
    expect(text).not.toContain('?token=')
    expect(text).not.toContain('cursor=opaque')
}

describe('R16 application error boundary', () => {
    it('runs the real application without a custom errors masking the production path', () => {
        expect({ exitCode: probe.exitCode, stderr: probe.stderr }).toMatchObject({ exitCode: 0 })
        expect(probe.cases.map((entry) => entry.name)).toEqual([
            'generic-exception',
            'token-exception',
            'credential-url-exception',
            'private-path-exception',
            'explicit-429-sensitive',
            'explicit-429-invalid-retry-after',
            'explicit-json-diagnostics',
            'explicit-auth-redirect-headers',
            'explicit-413-body-limit',
            'explicit-empty-403',
            'message-only-401',
            'retry-after-delay-zero',
            'retry-after-delay-five',
            'retry-after-delay-padded-zero',
            'retry-after-delay-padded-five',
            'retry-after-delay-padded-small',
            'retry-after-delay-boundary',
            'retry-after-delay-padded-boundary',
            'retry-after-delay-over-boundary',
            'retry-after-delay-padded-over-boundary',
            'retry-after-delay-huge',
            'retry-after-date-imf-fixdate',
            'retry-after-date-rfc850',
            'retry-after-date-asctime',
            'retry-after-date-invalid-calendar',
            'retry-after-date-only',
            'retry-after-negative',
            'retry-after-fraction',
            'retry-after-scientific',
            'retry-after-diagnostic',
            'expired-authentication',
            'invalid-authentication',
            'sse-query-authenticated',
            'sse-header-authenticated',
            'sse-reconnect',
            'rest-normal',
            'rest-unauthenticated',
            'health'
        ])
    })

    it.each([
        'generic-exception',
        'token-exception',
        'credential-url-exception',
        'private-path-exception'
    ])('returns the framework 500 body for %s without echoing diagnostics', (name) => {
        const result = probe.caseMap.get(name)
        expect(result).toBeDefined()
        expect(result!.status).toBe(500)
        expect(result!.body).toBe('Internal Server Error')
        expect(result!.contentType).toContain('text/plain')
        expectNoMarker(result!.body)
    })

    it('replaces an explicit exception response with a bounded public error', () => {
        const result = probe.caseMap.get('explicit-429-sensitive')!
        expect(result.status).toBe(429)
        expect(result.statusText).toBe('Too Many Requests')
        expect(result.body).toBe('Too Many Requests')
        expect(result.headers['retry-after']).toBe('5')
        expect(result.headers['content-type']).toContain('text/plain')
        expect(result.headers['x-diagnostic']).toBeUndefined()
        expect(result.headers['x-private-path']).toBeUndefined()
        expectNoMarker(result.body)
        expectNoMarker(result.statusText)
        expectNoMarker(JSON.stringify(result.headers))
    })

    it('drops a diagnostic-bearing Retry-After value', () => {
        const result = probe.caseMap.get('explicit-429-invalid-retry-after')!
        expect(result.status).toBe(429)
        expect(result.headers['retry-after']).toBeUndefined()
        expectNoMarker(JSON.stringify(result.headers))
        expectNoMarker(result.body)
    })

    it('does not forward explicit JSON diagnostics or authentication/redirect headers', () => {
        const json = probe.caseMap.get('explicit-json-diagnostics')!
        expect(json.status).toBe(400)
        expect(json.body).toBe('Bad Request')
        expect(json.headers['x-private-path']).toBeUndefined()
        expect(json.headers['content-type']).toContain('text/plain')
        expectNoMarker(json.body)
        expectNoMarker(JSON.stringify(json.headers))

        const auth = probe.caseMap.get('explicit-auth-redirect-headers')!
        expect(auth.status).toBe(401)
        expect(auth.body).toBe('Unauthorized')
        for (const header of ['www-authenticate', 'location', 'set-cookie', 'x-diagnostic']) {
            expect(auth.headers[header]).toBeUndefined()
        }
        expectNoMarker(JSON.stringify(auth.headers))
        expectNoMarker(auth.body)
    })

    it('preserves the intentional 413 contract and valid empty bodies', () => {
        const bodyLimit = probe.caseMap.get('explicit-413-body-limit')!
        expect(bodyLimit.status).toBe(413)
        expect(bodyLimit.statusText).toBe('Payload Too Large')
        expect(bodyLimit.body).toBe('Payload Too Large')
        expect(bodyLimit.headers['retry-after']).toBe('5')

        const empty = probe.caseMap.get('explicit-empty-403')!
        expect(empty.status).toBe(403)
        expect(empty.body).toBe('')
        expect(empty.headers['content-type']).toBeUndefined()
    })

    it('keeps the bounded message-only HTTPException form', () => {
        const result = probe.caseMap.get('message-only-401')!
        expect(result.status).toBe(401)
        expect(result.statusText).toBe('Unauthorized')
        expect(result.body).toBe('Unauthorized')
        expectNoMarker(result.body)
    })

    const retryAfterExpectations: ReadonlyArray<readonly [string, string | null]> = [
        ['retry-after-delay-zero', '0'],
        ['retry-after-delay-five', '5'],
        ['retry-after-delay-padded-zero', '0'],
        ['retry-after-delay-padded-five', '5'],
        ['retry-after-delay-padded-small', '30'],
        ['retry-after-delay-boundary', '31536000'],
        ['retry-after-delay-padded-boundary', '31536000'],
        ['retry-after-delay-over-boundary', null],
        ['retry-after-delay-padded-over-boundary', null],
        ['retry-after-delay-huge', null],
        ['retry-after-date-imf-fixdate', 'Wed, 21 Oct 2015 07:28:00 GMT'],
        ['retry-after-date-rfc850', 'Sun, 06 Nov 1994 08:49:37 GMT'],
        ['retry-after-date-asctime', 'Sun, 06 Nov 1994 08:49:37 GMT'],
        ['retry-after-date-invalid-calendar', null],
        ['retry-after-date-only', null],
        ['retry-after-negative', null],
        ['retry-after-fraction', null],
        ['retry-after-scientific', null],
        ['retry-after-diagnostic', null]
    ]

    for (const [name, expected] of retryAfterExpectations) {
        it(`emits the exact RFC 9110 Retry-After for ${name}`, () => {
            const result = probe.caseMap.get(name)!
            expect(result.status).toBe(429)
            expect(result.statusText).toBe('Too Many Requests')
            expect(result.body).toBe('')
            const retryAfter: string | null = result.headers['retry-after'] ?? null
            expect<string | null>(retryAfter).toBe(expected)
            expectNoMarker(JSON.stringify(result.headers))
        })
    }

    it('preserves authentication rejection and unauthenticated REST behaviour', () => {
        for (const name of ['expired-authentication', 'invalid-authentication', 'rest-unauthenticated']) {
            const result = probe.caseMap.get(name)!
            expect(result.status).toBe(401)
            expect(JSON.parse(result.body)).toEqual({ error: expect.any(String) })
            expectNoMarker(result.body)
        }
    })

    it('preserves query and header authenticated SSE and REST routing', () => {
        for (const name of ['sse-query-authenticated', 'sse-header-authenticated', 'sse-reconnect']) {
            const result = probe.caseMap.get(name)!
            expect(result.status).toBe(503)
            expect(JSON.parse(result.body)).toEqual({ error: 'Not connected' })
        }
        const rest = probe.caseMap.get('rest-normal')!
        expect(rest.status).toBe(200)
        expect(JSON.parse(rest.body)).toMatchObject({ githubPrAwareness: { enabled: expect.any(Boolean) } })
        expect(probe.caseMap.get('health')!.status).toBe(200)
    })

    it('keeps access logging useful without retaining query values', () => {
        expect(probe.stdout).toContain('<-- GET /api/sessions')
        expect(probe.stdout).toMatch(/--> GET \/api\/sessions 500 \d+ms/)
        expect(probe.stdout).toMatch(/--> GET \/api\/events 503 \d+ms/)
        expect(probe.stdout).toMatch(/--> GET \/api\/features 200 \d+ms/)
        expect(probe.stdout).not.toContain('?')
        expectNoMarker(probe.stdout)
    })

    it('keeps raw exception diagnostics out of process stderr', () => {
        expectNoMarker(probe.stderr)
        expect(probe.stderr).not.toMatch(/^\s+at /m)
        expect(probe.stderr).not.toContain('Error:')
    })

    it('logs a bounded sanitized error category with a correlation id', () => {
        const lines = probe.stderr.split('\n').filter((line) => line.includes('request error'))
        expect(lines.length).toBeGreaterThanOrEqual(4)
        for (const line of lines) {
            expect(line).toMatch(/^\[Web\] request error category=[a-z_]+ status=\d{3} request_id=[0-9a-f-]{36} method=[A-Z]+ path=\/[^\s?]*$/)
        }
        expect(lines.some((line) => line.includes('category=internal') && line.includes('status=500'))).toBe(true)
    })
})
