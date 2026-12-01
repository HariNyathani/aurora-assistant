/**
 * R16 error-boundary probe.
 *
 * Runs the *real* `createWebApp()` application in a child process so the
 * regression can inspect the process stdout/stderr that Hono and the
 * application actually produce. The probe never installs its own `app.onError`:
 * that is the production path under test.
 *
 * Synthetic markers arrive through the environment. Results (status, safe
 * headers and body) are written to a JSON file so stdout/stderr stay reserved
 * for operational output.
 */
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname } from 'node:path'
import { randomBytes } from 'node:crypto'
import { SignJWT } from 'jose'
import { HTTPException } from 'hono/http-exception'

const markers = {
    generic: process.env.PROBE_GENERIC ?? '',
    token: process.env.PROBE_TOKEN ?? '',
    url: process.env.PROBE_URL ?? '',
    path: process.env.PROBE_PATH ?? '',
    query: process.env.PROBE_QUERY ?? ''
}
const home = process.env.PROBE_HOME
const distDir = process.env.PROBE_DIST
const outFile = process.env.PROBE_OUT
if (!home || !distDir || !outFile) {
    throw new Error('PROBE_HOME, PROBE_DIST and PROBE_OUT are required')
}

process.env.HAPI_HOME = home
mkdirSync(distDir, { recursive: true })
writeFileSync(`${distDir}/index.html`, '<!doctype html><html><body>probe</body></html>')

const { createConfiguration } = await import('../../configuration')
const { Store } = await import('../../store')
const { createWebApp } = await import('../server')

await createConfiguration()

const jwtSecret = new Uint8Array(randomBytes(32))
const validToken = await new SignJWT({ uid: 1, ns: 'r16-probe' })
    .setProtectedHeader({ alg: 'HS256' })
    .setExpirationTime('5m')
    .sign(jwtSecret)
const expiredToken = await new SignJWT({ uid: 1, ns: 'r16-probe' })
    .setProtectedHeader({ alg: 'HS256' })
    .setExpirationTime(Math.floor(Date.now() / 1000) - 60)
    .sign(jwtSecret)

type Failure = { message: string } | { exception: HTTPException } | null
let failure: Failure = null
const store = new Store(':memory:')

const app = createWebApp({
    getSyncEngine: () => {
        if (failure && 'exception' in failure) throw failure.exception
        if (failure && 'message' in failure) throw new Error(failure.message)
        return null
    },
    getSseManager: () => null,
    getVisibilityTracker: () => null,
    jwtSecret,
    store,
    vapidPublicKey: 'probe-vapid-public-key',
    embeddedAssetMap: null,
    distDir
})

type CaseResult = {
    name: string
    status: number
    statusText: string
    contentType: string | null
    cacheControl: string | null
    headers: Record<string, string>
    body: string
}

async function run(name: string, path: string, init: RequestInit = {}): Promise<CaseResult> {
    const response = await app.request(path, init)
    const body = await response.text()
    return {
        name,
        status: response.status,
        statusText: response.statusText,
        contentType: response.headers.get('content-type'),
        cacheControl: response.headers.get('cache-control'),
        headers: Object.fromEntries(response.headers.entries()),
        body
    }
}

const cases: CaseResult[] = []

const authenticated = { headers: { authorization: `Bearer ${validToken}` } }

failure = { message: markers.generic }
cases.push(await run('generic-exception', '/api/sessions', authenticated))

failure = { message: `authorization failed for Bearer ${markers.token}` }
cases.push(await run('token-exception', '/api/sessions', authenticated))

failure = { message: `upstream sync failed for https://sync.invalid/v1/items?token=${markers.url}&cursor=opaque` }
cases.push(await run('credential-url-exception', `/api/sessions?lastEventId=${markers.query}`, authenticated))

failure = { message: `ENOENT: no such file or directory, open '${markers.path}'` }
cases.push(await run('private-path-exception', '/api/sessions', authenticated))

// Explicit exception responses must never become a diagnostic transport. The
// current implementation forwards body/statusText/headers verbatim, so every
// marker below is expected to reach the client before the correction.
failure = {
    exception: new HTTPException(429, {
        res: new Response(markers.generic, {
            status: 429,
            statusText: markers.token,
            headers: {
                'retry-after': '5',
                'x-diagnostic': markers.token,
                'x-private-path': markers.path
            }
        })
    })
}
cases.push(await run('explicit-429-sensitive', '/api/sessions', authenticated))

failure = {
    exception: new HTTPException(429, {
        res: new Response(markers.generic, {
            status: 429,
            statusText: 'Too Many Requests',
            headers: { 'retry-after': markers.token }
        })
    })
}
cases.push(await run('explicit-429-invalid-retry-after', '/api/sessions', authenticated))

failure = {
    exception: new HTTPException(400, {
        res: new Response(JSON.stringify({
            error: markers.generic,
            token: markers.token,
            upstream: `https://sync.invalid/callback?token=${markers.url}`
        }), {
            status: 400,
            headers: { 'content-type': 'application/json', 'x-private-path': markers.path }
        })
    })
}
cases.push(await run('explicit-json-diagnostics', '/api/sessions', authenticated))

failure = {
    exception: new HTTPException(401, {
        res: new Response('denied', {
            status: 401,
            headers: {
                'www-authenticate': `Bearer realm="${markers.token}"`,
                'location': `https://sync.invalid/callback?token=${markers.url}`,
                'set-cookie': `session=${markers.token}; Path=/`,
                'x-diagnostic': markers.path
            }
        })
    })
}
cases.push(await run('explicit-auth-redirect-headers', '/api/sessions', authenticated))

failure = {
    exception: new HTTPException(413, {
        res: new Response('Payload Too Large', {
            status: 413,
            headers: { 'retry-after': '5' }
        })
    })
}
cases.push(await run('explicit-413-body-limit', '/api/sessions', authenticated))

failure = {
    exception: new HTTPException(403, { res: new Response(null, { status: 403 }) })
}
cases.push(await run('explicit-empty-403', '/api/sessions', authenticated))

failure = {
    exception: new HTTPException(401, { message: `denied for ${markers.token} ${markers.url}` })
}
cases.push(await run('message-only-401', '/api/sessions', authenticated))

// R16-SF3: Retry-After wire compatibility. A decimal-only value is always a
// delay (padding must not change it), a magnitude overflow is dropped rather
// than reinterpreted, and dates are accepted only in the HTTP-date wire
// formats with valid calendar values.
const retryAfterValues: ReadonlyArray<readonly [string, string]> = [
    ['retry-after-delay-zero', '0'],
    ['retry-after-delay-five', '5'],
    ['retry-after-delay-padded-zero', '0000000000'],
    ['retry-after-delay-padded-five', '0000000005'],
    ['retry-after-delay-padded-small', `${'0'.repeat(40)}30`],
    ['retry-after-delay-boundary', '31536000'],
    ['retry-after-delay-padded-boundary', '00031536000'],
    ['retry-after-delay-over-boundary', '31536001'],
    ['retry-after-delay-padded-over-boundary', '00031536001'],
    ['retry-after-delay-huge', '9'.repeat(200)],
    ['retry-after-date-imf-fixdate', 'Wed, 21 Oct 2015 07:28:00 GMT'],
    ['retry-after-date-rfc850', 'Sunday, 06-Nov-94 08:49:37 GMT'],
    ['retry-after-date-asctime', 'Sun Nov  6 08:49:37 1994'],
    ['retry-after-date-invalid-calendar', 'Sun, 31 Feb 2026 00:00:00 GMT'],
    ['retry-after-date-only', '2026-11-29'],
    ['retry-after-negative', '-5'],
    ['retry-after-fraction', '5.0'],
    ['retry-after-scientific', '5e2'],
    ['retry-after-diagnostic', markers.token]
]
for (const [name, value] of retryAfterValues) {
    failure = {
        exception: new HTTPException(429, {
            res: new Response(null, { status: 429, headers: { 'retry-after': value } })
        })
    }
    cases.push(await run(name, '/api/sessions', authenticated))
}
failure = null

cases.push(await run('expired-authentication', `/api/events?token=${encodeURIComponent(expiredToken)}&lastEventId=${markers.query}`))
cases.push(await run('invalid-authentication', '/api/sessions', {
    headers: { authorization: `Bearer ${markers.token}` }
}))
cases.push(await run('sse-query-authenticated', `/api/events?token=${encodeURIComponent(validToken)}&visibility=visible&lastEventId=${markers.query}`))
cases.push(await run('sse-header-authenticated', `/api/events?all=true&visibility=hidden&lastEventId=${markers.query}`, {
    headers: { authorization: `Bearer ${validToken}` }
}))
cases.push(await run('sse-reconnect', `/api/events?token=${encodeURIComponent(validToken)}&all=true&lastEventId=${markers.query}`, {
    headers: { 'Last-Event-ID': markers.path }
}))
cases.push(await run('rest-normal', '/api/features', {
    headers: { authorization: `Bearer ${validToken}` }
}))
cases.push(await run('rest-unauthenticated', '/api/features'))
cases.push(await run('health', '/health'))

store.close()
mkdirSync(dirname(outFile), { recursive: true })
writeFileSync(outFile, JSON.stringify({ cases }, null, 2))
