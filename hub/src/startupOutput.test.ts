import { describe, expect, it } from 'bun:test'
import {
    PRINT_PAIRING_CREDENTIALS_ENV,
    pairingCredentialsPrintable,
    suppressedPairingNotice
} from './startupOutput'

const TOKEN_CANARY = 'R16_STARTUP_TOKEN_CANARY_5e91'

describe('startup pairing output policy', () => {
    it('keeps interactive first-run pairing working', () => {
        expect(pairingCredentialsPrintable({ env: {}, isTTY: true })).toBe(true)
    })

    it('suppresses reusable credentials when stdout is a service journal', () => {
        expect(pairingCredentialsPrintable({ env: {}, isTTY: false })).toBe(false)
    })

    it('honours an explicit opt-in and opt-out', () => {
        expect(pairingCredentialsPrintable({
            env: { [PRINT_PAIRING_CREDENTIALS_ENV]: '1' },
            isTTY: false
        })).toBe(true)
        expect(pairingCredentialsPrintable({
            env: { [PRINT_PAIRING_CREDENTIALS_ENV]: 'true' },
            isTTY: false
        })).toBe(true)
        expect(pairingCredentialsPrintable({
            env: { [PRINT_PAIRING_CREDENTIALS_ENV]: '0' },
            isTTY: true
        })).toBe(false)
        expect(pairingCredentialsPrintable({
            env: { [PRINT_PAIRING_CREDENTIALS_ENV]: 'false' },
            isTTY: true
        })).toBe(false)
    })

    it('treats an unrecognised override as the safe TTY default', () => {
        expect(pairingCredentialsPrintable({
            env: { [PRINT_PAIRING_CREDENTIALS_ENV]: 'perhaps' },
            isTTY: false
        })).toBe(false)
    })

    it('points the operator at the file without printing the credential', () => {
        const notice = suppressedPairingNotice('/home/demo/.hapi/settings.json')
        const text = notice.join('\n')

        expect(text).toContain('/home/demo/.hapi/settings.json')
        expect(text).toContain(PRINT_PAIRING_CREDENTIALS_ENV)
        expect(text).not.toContain(TOKEN_CANARY)
    })
})
