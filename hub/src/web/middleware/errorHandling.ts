import { randomUUID } from 'node:crypto'
import { STATUS_CODES } from 'node:http'
import type { ErrorHandler } from 'hono'
import { HTTPException } from 'hono/http-exception'
import type { ContentfulStatusCode } from 'hono/utils/http-status'
import type { WebAppEnv } from './auth'
import { sanitizedRequestPath } from './requestLogging'

type LogLine = (line: string) => void

/**
 * Bounded diagnostic categories.
 *
 * Operational logs may name what class of failure happened, but must never
 * interpolate the exception message, stack, request URL, headers or body: an
 * upstream client can put a bearer token, a credential-bearing URL or a
 * private path into any of them. Only an allowlisted `Error.name` is
 * translated, so a caller-supplied name cannot smuggle text into the log
 * either.
 */
const SAFE_ERROR_NAMES: ReadonlyMap<string, string> = new Map([
    ['AbortError', 'aborted'],
    ['TimeoutError', 'timeout'],
    ['BodyLimitError', 'body_limit'],
    ['SyntaxError', 'syntax_error'],
    ['TypeError', 'type_error'],
    ['RangeError', 'range_error']
])

export function safeErrorCategory(error: unknown): string {
    if (!(error instanceof Error)) {
        return 'non_error'
    }
    return SAFE_ERROR_NAMES.get(error.name) ?? 'internal'
}

function boundedStatus(status: unknown): number {
    return typeof status === 'number' && Number.isInteger(status) && status >= 400 && status <= 599
        ? status
        : 500
}

/**
 * Preserve the wire status of an expected `HTTPException` without forwarding
 * exception-supplied content.
 *
 * Hono's default handler returns the exception's own response: its body,
 * status text and headers. Any of those can carry a token, a credential URL or
 * a private path, so this boundary treats them as untrusted. The public
 * response is rebuilt from bounded application tables:
 *
 * - status is preserved (bounded to a valid error status);
 * - reason phrase is the IANA status text, never `res.statusText`;
 * - the body is the trusted status text for a non-empty failure, or empty when
 *   the thrower supplied an empty response (`null` body / `content-length: 0`)
 *   or an empty message;
 * - the only exception-supplied header that survives is a strictly validated
 *   `Retry-After` (delta-seconds or an HTTP date, canonicalised), because it is
 *   protocol metadata rather than diagnostic text. Every other header is
 *   dropped.
 *
 * The exception body is never read or buffered. A caller that needs a custom
 * public error body should return that response from the route (as the Hub's
 * `body-limit` handlers do); routes and middleware that return normal
 * responses are untouched by this handler.
 */
function httpExceptionResponse(error: HTTPException, c: Parameters<ErrorHandler<WebAppEnv>>[1]): Response {
    const status = boundedStatus(error.status)
    const safeText = statusTextFor(status)
    const headers: Record<string, string> = {}

    const retryAfter = safeRetryAfter(error.res?.headers.get('retry-after') ?? null)
    if (retryAfter !== null) {
        headers['retry-after'] = retryAfter
    }

    let body: string | null
    if (error.res) {
        body = emptyExplicitResponse(error.res) ? null : safeText
    } else {
        const message = typeof error.message === 'string' ? error.message : ''
        body = message === '' ? null : safeText
    }
    if (body !== null) {
        headers['content-type'] = 'text/plain; charset=UTF-8'
    }

    // Hono's `newResponse()` merges middleware-prepared headers (for example
    // the CORS Vary entry) but drops `statusText`. Rebuild from the trusted body
    // and merged headers so the public reason phrase is the bounded status text.
    const merged = c.newResponse(body, {
        status: status as ContentfulStatusCode,
        headers
    })
    return new Response(merged.body, {
        status: merged.status,
        statusText: safeText,
        headers: merged.headers
    })
}

/**
 * Only structurally empty responses keep an empty body. The body stream itself
 * is never read.
 */
function emptyExplicitResponse(response: Response): boolean {
    return response.body === null || response.headers.get('content-length') === '0'
}

const RETRY_AFTER_MAX_SECONDS = 31_536_000
const RETRY_AFTER_MAX_DIGITS = String(RETRY_AFTER_MAX_SECONDS).length

const MONTH_INDEX: ReadonlyMap<string, number> = new Map(
    ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
        .map((name, index) => [name, index] as const)
)

// RFC 9110 §5.6.7 wire formats. IMF-fixdate is the only form a sender may
// generate; the obsolete RFC 850 and asctime forms are still formats every
// recipient is required to accept. Field widths are part of each grammar.
const IMF_FIXDATE = /^(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun), (\d{2}) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) (\d{4}) (\d{2}):(\d{2}):(\d{2}) GMT$/
const RFC850_DATE = /^(?:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday), (\d{2})-(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)-(\d{2}) (\d{2}):(\d{2}):(\d{2}) GMT$/
const ASCTIME_DATE = /^(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) ( \d|\d{2}) (\d{2}):(\d{2}):(\d{2}) (\d{4})$/

function monthNumber(name: string): number {
    return MONTH_INDEX.get(name) ?? -1
}

/**
 * RFC 850 carries a two-digit year. RFC 9110 §5.6.7 requires interpreting a
 * timestamp that appears more than 50 years in the future as the most recent
 * past year with the same last two digits.
 */
function expandTwoDigitYear(twoDigitYear: number): number {
    const currentYear = new Date().getUTCFullYear()
    const candidate = Math.floor(currentYear / 100) * 100 + twoDigitYear
    return candidate > currentYear + 50 ? candidate - 100 : candidate
}

/**
 * Validate every date field and re-serialise it as IMF-fixdate.
 *
 * `Date` silently normalises out-of-range values (31 February becomes
 * 3 March, 24:00 becomes the next day), so each field is compared again after
 * construction. Only a value that round-trips unchanged is emitted; the
 * canonical form therefore cannot carry arbitrary input text.
 */
function canonicalHttpDate(
    year: number,
    monthIndex: number,
    day: number,
    hour: number,
    minute: number,
    second: number
): string | null {
    if (monthIndex < 0 || monthIndex > 11) return null
    if (day < 1 || day > 31) return null
    if (hour > 23 || minute > 59 || second > 59) return null
    const time = Date.UTC(year, monthIndex, day, hour, minute, second)
    if (!Number.isFinite(time)) return null
    const date = new Date(time)
    if (
        date.getUTCFullYear() !== year
        || date.getUTCMonth() !== monthIndex
        || date.getUTCDate() !== day
        || date.getUTCHours() !== hour
        || date.getUTCMinutes() !== minute
        || date.getUTCSeconds() !== second
    ) {
        return null
    }
    return date.toUTCString()
}

/**
 * Canonicalise `delay-seconds` (`1*DIGIT`, RFC 9110 §10.2.3).
 *
 * Leading zeroes are part of the grammar and must not change the value, so
 * they are stripped before the magnitude check. The digit-length check keeps
 * an arbitrarily long string out of `Number` entirely: it prevents overflow
 * (and an `Infinity` comparison) and guarantees an oversized delay is dropped
 * rather than reinterpreted as a date.
 */
function canonicalDelaySeconds(digits: string): string | null {
    const significant = digits.replace(/^0+/, '')
    if (significant.length > RETRY_AFTER_MAX_DIGITS) return null
    const seconds = significant === '' ? 0 : Number(significant)
    if (!Number.isSafeInteger(seconds) || seconds > RETRY_AFTER_MAX_SECONDS) return null
    return String(seconds)
}

/**
 * Accept only a well-formed `Retry-After` value and return its canonical form.
 *
 * RFC 9110 §10.2.3 defines the field as `HTTP-date / delay-seconds`. A
 * decimal-only value is therefore always a delay and is handled before any
 * date parsing; the magnitude cap can drop it but can never turn it into an
 * absolute date. Dates are matched against the RFC 9110 §5.6.7 wire formats
 * and validated field by field instead of through the permissive `Date.parse`
 * fallback, which accepts ISO strings, date-only strings and values it
 * silently normalises. The emitted header is either the bounded decimal value
 * or an IMF-fixdate string, so it can never contain diagnostic text.
 */
export function safeRetryAfter(raw: string | null): string | null {
    const value = raw?.trim()
    if (!value) return null

    if (/^[0-9]+$/.test(value)) {
        return canonicalDelaySeconds(value)
    }

    const imf = IMF_FIXDATE.exec(value)
    if (imf) {
        return canonicalHttpDate(
            Number(imf[3]), monthNumber(imf[2]), Number(imf[1]),
            Number(imf[4]), Number(imf[5]), Number(imf[6])
        )
    }

    const rfc850 = RFC850_DATE.exec(value)
    if (rfc850) {
        return canonicalHttpDate(
            expandTwoDigitYear(Number(rfc850[3])), monthNumber(rfc850[2]), Number(rfc850[1]),
            Number(rfc850[4]), Number(rfc850[5]), Number(rfc850[6])
        )
    }

    const asctime = ASCTIME_DATE.exec(value)
    if (asctime) {
        return canonicalHttpDate(
            Number(asctime[6]), monthNumber(asctime[1]), Number(asctime[2].trim()),
            Number(asctime[3]), Number(asctime[4]), Number(asctime[5])
        )
    }

    return null
}

function statusTextFor(status: number): string {
    return STATUS_CODES[status] ?? 'Error'
}

/**
 * Application-level error handler for the Hub.
 *
 * Hono's default handler prints the raw exception object with `console.error`,
 * so any thrown message/stack reaches stdout/stderr (the systemd journal in
 * production). This handler logs one bounded line per unexpected failure with
 * a correlation id that also identifies the response, and keeps the framework
 * response shapes: `Internal Server Error` for an uncaught failure, the
 * intended status for `HTTPException`.
 *
 * Expected `HTTPException`s keep their status and are not converted to 500 and
 * are not logged differently from Hono's default (which does not log them).
 */
export function createSafeErrorHandler(log: LogLine = console.error): ErrorHandler<WebAppEnv> {
    return (error, c) => {
        if (error instanceof HTTPException) {
            return httpExceptionResponse(error, c)
        }

        const requestId = randomUUID()
        const method = c.req.method
        const path = sanitizedRequestPath(c.req.url)
        log(
            `[Web] request error category=${safeErrorCategory(error)} status=500 `
            + `request_id=${requestId} method=${method} path=${path}`
        )

        c.header('x-request-id', requestId)
        return c.text('Internal Server Error', 500)
    }
}
