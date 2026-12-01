import { beforeAll, describe, expect, it } from 'bun:test'
import { Hono } from 'hono'
import { SignJWT } from 'jose'
import { createAuthMiddleware, type WebAppEnv } from './auth'
import { createRequestLogger, sanitizedRequestPath } from './requestLogging'

// Synthetic credentials only. No production token or journal content is used.
const JWT_SECRET = new TextEncoder().encode('r16-synthetic-test-secret-0123456789abcdef')
const QUERY_CANARY = 'R16_QUERY_CANARY_DO_NOT_LOG'
const HEADER_CANARY = 'R16_HEADER_CANARY_DO_NOT_LOG'

let validToken: string
let expiredToken: string

beforeAll(async () => {
    validToken = await new SignJWT({ uid: 7, ns: 'r16-synthetic' })
        .setProtectedHeader({ alg: 'HS256' })
        .setExpirationTime('5m')
        .sign(JWT_SECRET)
    expiredToken = await new SignJWT({ uid: 7, ns: 'r16-synthetic' })
        .setProtectedHeader({ alg: 'HS256' })
        .setExpirationTime(Math.floor(Date.now() / 1000) - 60)
        .sign(JWT_SECRET)
})

type SeenRequest = {
    token: string | undefined
    authorization: string | undefined
    namespace: string
}

function buildApp(lines: string[], seen: SeenRequest[]) {
    const app = new Hono<WebAppEnv>()
    app.use('*', createRequestLogger((line) => lines.push(line)))
    app.use('/api/*', createAuthMiddleware(JWT_SECRET))

    app.get('/api/events', async (c) => {
        seen.push({
            token: c.req.query('token'),
            authorization: c.req.header('authorization'),
            namespace: c.get('namespace')
        })
        if (c.req.query('wait') === 'true') {
            await new Promise<void>((resolve) => {
                if (c.req.raw.signal.aborted) {
                    resolve()
                    return
                }
                const timer = setTimeout(resolve, 100)
                c.req.raw.signal.addEventListener('abort', () => {
                    clearTimeout(timer)
                    resolve()
                }, { once: true })
            })
        }
        return c.text('event: connected\n\n', 200, { 'content-type': 'text/event-stream' })
    })

    app.get('/api/rest', (c) => {
        seen.push({
            token: c.req.query('token'),
            authorization: c.req.header('authorization'),
            namespace: c.get('namespace')
        })
        return c.json({ ok: true })
    })

    app.get('/api/fail', () => {
        throw new Error(`synthetic route failure ${QUERY_CANARY}`)
    })

    app.onError((_error, c) => c.json({ error: 'synthetic failure' }, 500))
    return app
}

function expectNoQueryLeak(lines: string[], markers: string[]) {
    const text = lines.join('\n')
    for (const marker of markers) {
        expect(text).not.toContain(marker)
    }
    expect(text).not.toContain('token=')
    expect(text).not.toContain('visibility=')
    expect(text).not.toContain('lastEventId=')
    expect(text).not.toContain('?')
    expect(text).not.toContain('&')
}

describe('R16 request logging boundary', () => {
    it('logs authenticated SSE connect without retaining query credentials', async () => {
        const lines: string[] = []
        const seen: SeenRequest[] = []
        const app = buildApp(lines, seen)

        const response = await app.request(
            `/api/events?token=${encodeURIComponent(validToken)}&visibility=visible&lastEventId=${encodeURIComponent(QUERY_CANARY)}`,
            { headers: { 'Last-Event-ID': HEADER_CANARY } }
        )

        expect(response.status).toBe(200)
        expect(seen).toEqual([{ token: validToken, authorization: undefined, namespace: 'r16-synthetic' }])
        expect(lines).toHaveLength(2)
        expect(lines[0]).toBe('<-- GET /api/events')
        expect(lines[1]).toMatch(/^--> GET \/api\/events 200 \d+ms$/)
        expectNoQueryLeak(lines, [validToken, QUERY_CANARY, HEADER_CANARY])
    })

    it('accepts Authorization on SSE for clients that can set headers', async () => {
        const lines: string[] = []
        const seen: SeenRequest[] = []
        const app = buildApp(lines, seen)

        const response = await app.request('/api/events?all=true&visibility=hidden', {
            headers: { authorization: `Bearer ${validToken}` }
        })

        expect(response.status).toBe(200)
        expect(seen).toEqual([{ token: undefined, authorization: `Bearer ${validToken}`, namespace: 'r16-synthetic' }])
        expect(lines).toHaveLength(2)
        expect(lines[0]).toBe('<-- GET /api/events')
        expect(lines[1]).toMatch(/^--> GET \/api\/events 200 \d+ms$/)
        expectNoQueryLeak(lines, [validToken])
    })

    it('logs rejected and expired SSE authentication without retaining credentials', async () => {
        const lines: string[] = []
        const seen: SeenRequest[] = []
        const app = buildApp(lines, seen)

        const response = await app.request(
            `/api/events?token=${encodeURIComponent(expiredToken)}&visibility=visible&lastEventId=${QUERY_CANARY}`
        )

        expect(response.status).toBe(401)
        expect(seen).toHaveLength(0)
        expect(lines).toHaveLength(2)
        expect(lines[0]).toBe('<-- GET /api/events')
        expect(lines[1]).toMatch(/^--> GET \/api\/events 401 \d+ms$/)
        expectNoQueryLeak(lines, [expiredToken, QUERY_CANARY])
    })

    it('sanitizes SSE reconnects and header-authenticated REST requests', async () => {
        const lines: string[] = []
        const seen: SeenRequest[] = []
        const app = buildApp(lines, seen)

        const first = await app.request(
            `/api/events?token=${encodeURIComponent(validToken)}&all=true&lastEventId=${encodeURIComponent(QUERY_CANARY)}`,
            { headers: { 'Last-Event-ID': HEADER_CANARY } }
        )
        const reconnect = await app.request(
            `/api/events?token=${encodeURIComponent(validToken)}&all=true&lastEventId=${encodeURIComponent(QUERY_CANARY)}`,
            { headers: { 'Last-Event-ID': HEADER_CANARY } }
        )
        const rest = await app.request(
            `/api/rest?query=${encodeURIComponent(`${QUERY_CANARY} /+= &?`)}&limit=20&empty=`,
            { headers: { authorization: `Bearer ${validToken}` } }
        )

        expect([first.status, reconnect.status, rest.status]).toEqual([200, 200, 200])
        expect(seen.map((request) => request.namespace)).toEqual([
            'r16-synthetic', 'r16-synthetic', 'r16-synthetic'
        ])
        expect(lines).toHaveLength(6)
        expect(lines.filter((line) => line.startsWith('<-- GET /api/events'))).toHaveLength(2)
        expect(lines.filter((line) => line.startsWith('--> GET /api/events 200 '))).toHaveLength(2)
        expect(lines.find((line) => line.startsWith('--> GET /api/rest 200 '))).toMatch(
            /^--> GET \/api\/rest 200 \d+ms$/
        )
        expectNoQueryLeak(lines, [validToken, QUERY_CANARY, HEADER_CANARY, 'query=', 'limit=20', 'empty='])
    })

    it('logs a disconnected SSE request and still strips its query', async () => {
        const lines: string[] = []
        const seen: SeenRequest[] = []
        const app = buildApp(lines, seen)
        const controller = new AbortController()

        const pending = Promise.resolve(app.request(
            `/api/events?token=${encodeURIComponent(validToken)}&wait=true&diagnostic=${encodeURIComponent(QUERY_CANARY)}`,
            { signal: controller.signal }
        ))
        await new Promise((resolve) => setTimeout(resolve, 0))
        controller.abort()
        const response = await pending.catch(() => null)
        await new Promise((resolve) => setTimeout(resolve, 5))

        expect(response?.status === 200 || response === null).toBe(true)
        expect(seen).toHaveLength(1)
        expect(lines).toHaveLength(2)
        expect(lines[0]).toBe('<-- GET /api/events')
        expect(lines[1]).toMatch(/^--> GET \/api\/events 200 \d+ms$/)
        expectNoQueryLeak(lines, [validToken, QUERY_CANARY])
    })

    it('logs a route failure as a sanitized 500 without the error text', async () => {
        const lines: string[] = []
        const seen: SeenRequest[] = []
        const app = buildApp(lines, seen)

        const response = await app.request(
            `/api/fail?diagnostic=${encodeURIComponent(QUERY_CANARY)}`,
            { headers: { authorization: `Bearer ${validToken}` } }
        )

        expect(response.status).toBe(500)
        expect(await response.json()).toEqual({ error: 'synthetic failure' })
        expect(lines).toHaveLength(2)
        expect(lines[0]).toBe('<-- GET /api/fail')
        expect(lines[1]).toMatch(/^--> GET \/api\/fail 500 \d+ms$/)
        expectNoQueryLeak(lines, [validToken, QUERY_CANARY, 'synthetic route failure'])
    })

    it('does not echo a malformed request target', () => {
        expect(sanitizedRequestPath(`not a url?token=${QUERY_CANARY}`)).toBe('/')
        expect(sanitizedRequestPath('https://hub.example/api/events?token=secret')).toBe('/api/events')
        expect(sanitizedRequestPath('https://hub.example/')).toBe('/')
    })
})
