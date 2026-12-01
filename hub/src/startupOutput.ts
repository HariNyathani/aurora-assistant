/**
 * Startup pairing output policy.
 *
 * A freshly generated `CLI_API_TOKEN` and the relay direct-access/companion
 * URLs embed a live, reusable pairing credential. Under a service manager
 * stdout is the journal, so printing them persists the credential in
 * operational logs. Interactive pairing still needs the value, therefore the
 * decision is TTY-based, with an explicit override for operators who capture
 * first-run output on purpose.
 */
export const PRINT_PAIRING_CREDENTIALS_ENV = 'HAPI_PRINT_PAIRING_CREDENTIALS'

export function pairingCredentialsPrintable(options: {
    env?: Record<string, string | undefined>
    isTTY?: boolean
} = {}): boolean {
    const env = options.env ?? process.env
    const isTTY = options.isTTY ?? Boolean(process.stdout.isTTY)
    const override = env[PRINT_PAIRING_CREDENTIALS_ENV]?.trim().toLowerCase()
    if (override === '1' || override === 'true' || override === 'yes') {
        return true
    }
    if (override === '0' || override === 'false' || override === 'no') {
        return false
    }
    return isTTY
}

/** Lines printed instead of the credential when stdout is not interactive. */
export function suppressedPairingNotice(settingsFile: string): string[] {
    return [
        '  The pairing credential is not printed because stdout is not an interactive terminal.',
        `  Read it from ${settingsFile} when pairing a client.`,
        `  Set ${PRINT_PAIRING_CREDENTIALS_ENV}=1 only for a deliberate one-time capture.`
    ]
}
