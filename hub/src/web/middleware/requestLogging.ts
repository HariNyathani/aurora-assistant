import type { MiddlewareHandler } from 'hono'
import { HTTPException } from 'hono/http-exception'

type LogLine = (line: string) => void

function formatDuration(startedAt: number): string {
    const elapsedMs = Date.now() - startedAt
    if (elapsedMs < 1_000) {
        return `${elapsedMs}ms`
    }
    return `${Math.round(elapsedMs / 1_000)}s`
}

/**
 * Return only the pathname of an absolute request URL.
 *
 * Hono's built-in logger derives its request target with `url.slice(...)`,
 * which retains the query string. HAPI accepts a bearer token in the
 * `/api/events` query for EventSource clients, so that target must never reach
 * an access log. Parsing the URL also drops credentials, fragments and the
 * origin. A malformed value is not echoed back.
 */
export function sanitizedRequestPath(url: string): string {
    try {
        return new URL(url).pathname || '/'
    } catch {
        return '/'
    }
}

function errorStatus(error: unknown): number {
    return error instanceof HTTPException ? error.status : 500
}

/**
 * Request access logger for the Hub.
 *
 * Keep the useful fields of Hono's logger (method, path, status, duration)
 * while deliberately excluding the raw URL and every query parameter. The
 * boundary must remain safe even when older EventSource/Android clients send
 * their JWT as `?token=`.
 */
export function createRequestLogger(log: LogLine = console.log): MiddlewareHandler {
    return async function requestLogger(c, next) {
        const method = c.req.method
        const path = sanitizedRequestPath(c.req.url)
        const startedAt = Date.now()

        log(`<-- ${method} ${path}`)

        try {
            await next()
        } catch (error) {
            // Hono handles the thrown error after this middleware unwinds. Log
            // only method/path/status/duration; the error object may contain
            // upstream request details and must not become an access log.
            log(`--> ${method} ${path} ${errorStatus(error)} ${formatDuration(startedAt)}`)
            throw error
        }

        log(`--> ${method} ${path} ${c.res.status} ${formatDuration(startedAt)}`)
    }
}
