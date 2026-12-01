import { describe, expect, it, spyOn } from 'bun:test'
import { Hono } from 'hono'
import { HTTPException } from 'hono/http-exception'
import { createSafeErrorHandler, safeErrorCategory, safeRetryAfter } from './errorHandling'
import type { WebAppEnv } from './auth'

const TOKEN_CANARY = 'R16_HTTP_EXCEPTION_TOKEN_CANARY_31ab'
const URL_CANARY = 'https://upstream.invalid/callback?token=R16_HTTP_EXCEPTION_URL_CANARY'
const PATH_CANARY = '/home/demo/synthetic-private/R16_HTTP_EXCEPTION_PATH/state.db'

function buildApp(lines: string[], handler: () => Response | Promise<Response>) {
    const app = new Hono<WebAppEnv>()
    app.onError(createSafeErrorHandler((line) => lines.push(line)))
    app.get('/probe', async () => handler())
    return app
}

describe('safe error handler', () => {
    it('preserves an expected HTTPException status without forwarding its message', async () => {
        const lines: string[] = []
        const app = buildApp(lines, () => {
            throw new HTTPException(401, { message: `denied for ${TOKEN_CANARY} ${URL_CANARY} ${PATH_CANARY}` })
        })

        const response = await app.request('/probe?token=QUERY_CANARY')

        expect(response.status).toBe(401)
        const body = await response.text()
        expect(body).toBe('Unauthorized')
        expect(body).not.toContain(TOKEN_CANARY)
        expect(body).not.toContain('upstream.invalid')
        expect(body).not.toContain(PATH_CANARY)
        expect(lines).toEqual([])
    })

    it('rebuilds an explicit 413 with the trusted body and validated Retry-After', async () => {
        const lines: string[] = []
        const app = buildApp(lines, () => {
            throw new HTTPException(413, {
                res: new Response('Payload Too Large', {
                    status: 413,
                    headers: { 'retry-after': '5' }
                })
            })
        })

        const response = await app.request('/probe')

        expect(response.status).toBe(413)
        expect(response.statusText).toBe('Payload Too Large')
        expect(await response.text()).toBe('Payload Too Large')
        expect(response.headers.get('retry-after')).toBe('5')
        expect(lines).toEqual([])
    })

    it('never forwards exception-supplied bodies, status text, cookies or auth headers', async () => {
        const lines: string[] = []
        const app = buildApp(lines, () => {
            throw new HTTPException(429, {
                res: new Response(`diagnostic ${TOKEN_CANARY}`, {
                    status: 429,
                    statusText: TOKEN_CANARY,
                    headers: {
                        'retry-after': '10',
                        'set-cookie': `session=${TOKEN_CANARY}`,
                        'www-authenticate': `Bearer ${TOKEN_CANARY}`,
                        'location': URL_CANARY,
                        'x-diagnostic': PATH_CANARY
                    }
                })
            })
        })

        const response = await app.request('/probe')
        const body = await response.text()

        expect(response.status).toBe(429)
        expect(response.statusText).toBe('Too Many Requests')
        expect(body).toBe('Too Many Requests')
        expect(response.headers.get('retry-after')).toBe('10')
        for (const header of ['set-cookie', 'www-authenticate', 'location', 'x-diagnostic']) {
            expect(response.headers.get(header)).toBeNull()
        }
        expect(JSON.stringify(Object.fromEntries(response.headers.entries()))).not.toContain(TOKEN_CANARY)
        expect(lines).toEqual([])
    })

    it('rejects a malformed Retry-After and canonicalises an HTTP date', async () => {
        const malformed = buildApp([], () => {
            throw new HTTPException(429, {
                res: new Response(null, { status: 429, headers: { 'retry-after': TOKEN_CANARY } })
            })
        })
        const malformedResponse = await malformed.request('/probe')
        expect(malformedResponse.status).toBe(429)
        expect(malformedResponse.headers.get('retry-after')).toBeNull()
        expect(await malformedResponse.text()).toBe('')

        const dated = buildApp([], () => {
            throw new HTTPException(503, {
                res: new Response(null, {
                    status: 503,
                    headers: { 'retry-after': 'Wed, 21 Oct 2015 07:28:00 GMT' }
                })
            })
        })
        const datedResponse = await dated.request('/probe')
        expect(datedResponse.status).toBe(503)
        expect(datedResponse.headers.get('retry-after')).toBe('Wed, 21 Oct 2015 07:28:00 GMT')
    })

    it('keeps an empty HTTPException body empty, matching the framework default', async () => {
        const app = buildApp([], () => {
            throw new HTTPException(403)
        })

        const response = await app.request('/probe')

        expect(response.status).toBe(403)
        expect(await response.text()).toBe('')
    })

    it('classifies unexpected failures without echoing the exception', async () => {
        const lines: string[] = []
        const app = buildApp(lines, () => {
            throw new Error(`synthetic failure ${TOKEN_CANARY} ${URL_CANARY} ${PATH_CANARY}`)
        })

        const response = await app.request('/probe?token=QUERY_CANARY&lastEventId=MORE')

        expect(response.status).toBe(500)
        expect(await response.text()).toBe('Internal Server Error')
        const requestId = response.headers.get('x-request-id')
        expect(requestId).toMatch(/^[0-9a-f-]{36}$/)
        expect(lines).toEqual([
            `[Web] request error category=internal status=500 request_id=${requestId} method=GET path=/probe`
        ])
        const joined = lines.join('\n')
        expect(joined).not.toContain(TOKEN_CANARY)
        expect(joined).not.toContain('upstream.invalid')
        expect(joined).not.toContain(PATH_CANARY)
        expect(joined).not.toContain('QUERY_CANARY')
    })

    it('refuses to log a caller-controlled error name', () => {
        const spoofed = new Error('x')
        spoofed.name = `leak-${TOKEN_CANARY}`

        expect(safeErrorCategory(spoofed)).toBe('internal')
        expect(safeErrorCategory(new TypeError('x'))).toBe('type_error')
        expect(safeErrorCategory(new Error('x'))).toBe('internal')
        expect(safeErrorCategory('plain string throw')).toBe('non_error')
        expect(safeErrorCategory(undefined)).toBe('non_error')
    })
})

/**
 * R16-SF3: `Retry-After` is `HTTP-date / delay-seconds` (RFC 9110 §10.2.3).
 * A decimal-only value is always a delay, padding must not change its value,
 * and only the three HTTP-date wire formats are accepted. The assertions use
 * exact header values, because the release blocker was a plausible-looking
 * absolute date substituted for a five-second delay.
 */
describe('Retry-After compatibility (RFC 9110 §10.2.3 and §5.6.7)', () => {
    const LEADING_ZERO_PADS = [0, 1, 2, 9, 40, 400] as const

    it.each([
        ['0', '0'],
        ['5', '5'],
        ['30', '30'],
        ['0000000000', '0'],
        ['0000000005', '5'],
        ['0'.repeat(1000), '0'],
        [`${'0'.repeat(40)}7`, '7'],
        [`${'0'.repeat(400)}12`, '12'],
        ['31536000', '31536000'],
        ['00031536000', '31536000'],
        [`${'0'.repeat(40)}31536000`, '31536000'],
        [' 5 ', '5'],
        ['\t0012\n', '12']
    ])('canonicalises the delay-seconds value %p as %p', (raw, expected) => {
        expect(safeRetryAfter(raw)).toBe(expected)
    })

    it('never changes a supported delay when it is padded with leading zeroes', () => {
        for (const seconds of [0, 5, 12, 60, 3600, 86_400, 31_536_000]) {
            for (const pad of LEADING_ZERO_PADS) {
                expect(safeRetryAfter(`${'0'.repeat(pad)}${seconds}`)).toBe(String(seconds))
            }
        }
    })

    it.each([
        '31536001',
        '031536001',
        '00031536001',
        `000${'0'.repeat(40)}31536001`,
        '999999999',
        '9999999999',
        '9'.repeat(64),
        '9'.repeat(400),
        '9'.repeat(10_000),
        '-5',
        '-0',
        '+5',
        '5.0',
        '0.5',
        '5e2',
        '1E3',
        '0x10',
        'Infinity',
        'NaN',
        '1_000',
        '5 seconds'
    ])('rejects the out-of-contract delay-seconds value %p', (raw) => {
        expect(safeRetryAfter(raw)).toBeNull()
    })

    it.each([
        ['Wed, 21 Oct 2015 07:28:00 GMT', 'Wed, 21 Oct 2015 07:28:00 GMT'],
        ['Sun, 06 Nov 1994 08:49:37 GMT', 'Sun, 06 Nov 1994 08:49:37 GMT'],
        ['Wednesday, 21-Oct-15 07:28:00 GMT', 'Wed, 21 Oct 2015 07:28:00 GMT'],
        ['Sunday, 06-Nov-94 08:49:37 GMT', 'Sun, 06 Nov 1994 08:49:37 GMT'],
        ['Sun Nov  6 08:49:37 1994', 'Sun, 06 Nov 1994 08:49:37 GMT'],
        ['Wed, 29 Feb 2012 00:00:00 GMT', 'Wed, 29 Feb 2012 00:00:00 GMT']
    ])('canonicalises the HTTP-date %p as IMF-fixdate %p', (raw, expected) => {
        expect(safeRetryAfter(raw)).toBe(expected)
    })

    it.each([
        // ISO / free-form text is not an HTTP-date wire format.
        '2026-11-29',
        '2026-11-29T00:00:00Z',
        '2026-11-29 00:00:00',
        'November 29, 2026',
        // Malformed calendar values must not be silently normalised.
        'Sun, 31 Feb 2026 00:00:00 GMT',
        'Sun, 31 Apr 2026 00:00:00 GMT',
        'Sun, 29 Feb 2025 00:00:00 GMT',
        'Sun, 00 Nov 1994 08:49:37 GMT',
        'Sun, 32 Nov 1994 08:49:37 GMT',
        'Sun, 06 Nov 1994 24:00:00 GMT',
        'Sun, 06 Nov 1994 08:60:00 GMT',
        'Sun, 06 Nov 1994 08:49:60 GMT',
        'Sun, 06 Nov 0000 00:00:00 GMT',
        'Sunday, 31-Feb-94 08:49:37 GMT',
        // Wrong wire format or missing fields.
        'Sun, 06 Nov 1994 08:49:37 UTC',
        'Sun, 06 Nov 1994 08:49:37',
        'Sun, 6 Nov 1994 08:49:37 GMT',
        'sun, 06 nov 1994 08:49:37 GMT',
        'Sun Nov 6 08:49:37 1994',
        'Sun Nov  6 08:49:37 94',
        'Sun, 06-Nov-1994 08:49:37 GMT',
        'Wednesday, 06-Nov-94 08:49:37 UTC',
        // Diagnostic text must never be canonicalised into a header value.
        TOKEN_CANARY,
        `${TOKEN_CANARY} 5`,
        `Wed, 21 Oct 2015 07:28:00 GMT ${TOKEN_CANARY}`,
        `Wed, 21 Oct 2015 07:28:00 GMT\r\n${TOKEN_CANARY}`,
        `${URL_CANARY}`,
        `${PATH_CANARY}`,
        ''
    ])('rejects the malformed or diagnostic-bearing date value %p', (raw) => {
        expect(safeRetryAfter(raw)).toBeNull()
    })

    it('never hands a rejected numeric value to the date parser', () => {
        const parse = spyOn(Date, 'parse')
        try {
            for (const value of [
                '31536001',
                '00031536001',
                '9999999999',
                '9'.repeat(400),
                `${'0'.repeat(400)}31536001`
            ]) {
                expect(safeRetryAfter(value)).toBeNull()
            }
            // The accepted date branch is parsed by field validation, not by
            // the permissive `Date.parse` fallback.
            expect(safeRetryAfter('Wed, 21 Oct 2015 07:28:00 GMT')).toBe('Wed, 21 Oct 2015 07:28:00 GMT')
            expect(parse).toHaveBeenCalledTimes(0)
        } finally {
            parse.mockRestore()
        }
    })

    it('returns null for an absent header value', () => {
        expect(safeRetryAfter(null)).toBeNull()
        expect(safeRetryAfter('')).toBeNull()
        expect(safeRetryAfter('   ')).toBeNull()
    })
})

