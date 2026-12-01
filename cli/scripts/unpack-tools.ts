import { createHash, randomUUID } from 'node:crypto'
import { chmod, mkdir, mkdtemp, readFile, rename, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { basename, dirname, join } from 'node:path'
import * as tar from 'tar'
import releases from '../tools/native-releases.json'

type Tool = keyof (typeof releases)['x64-linux']
type Release = { url: string; sha256: string; binarySha256: string; member?: string }

const toolsDir = join(import.meta.dir, '..', 'tools')
const tunwgDir = join(import.meta.dir, '..', '..', 'shared', 'tools', 'tunwg')
const binaryNames = { ripgrep: 'rg', difftastic: 'difft', tunwg: 'tunwg' }

function sha256(data: Uint8Array): string {
    return createHash('sha256').update(data).digest('hex')
}

async function readCachedBinary(path: string): Promise<Buffer | undefined> {
    try {
        return await readFile(path)
    } catch (error) {
        if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error
    }
}

async function extractBinary(archive: Uint8Array, url: string, member: string): Promise<Uint8Array> {
    const dir = await mkdtemp(join(tmpdir(), 'aurora-native-'))
    try {
        const file = join(dir, basename(new URL(url).pathname))
        await writeFile(file, archive)

        if (file.endsWith('.zip')) {
            const command = process.platform === 'win32'
                ? ['tar.exe', '-xOf', file, member]
                : ['unzip', '-p', file, member]
            const child = Bun.spawn(command, { stdout: 'pipe', stderr: 'inherit' })
            const bytes = new Uint8Array(await new Response(child.stdout).arrayBuffer())
            if (await child.exited !== 0) throw new Error(`Could not extract ${member} from ${url}`)
            return bytes
        }

        await tar.extract({ file, cwd: dir, strict: true, filter: (path) => path === member })
        return await readFile(join(dir, member))
    } finally {
        await rm(dir, { recursive: true, force: true })
    }
}

async function prepareTool(tool: Tool, release: Release, path: string): Promise<void> {
    const cached = await readCachedBinary(path)
    if (cached && sha256(cached) === release.binarySha256) {
        await chmod(path, 0o755)
        return
    }

    console.log(`Downloading ${tool} from ${release.url}`)
    const response = await fetch(release.url, { signal: AbortSignal.timeout(120_000) })
    if (!response.ok) throw new Error(`Download failed (${response.status}): ${release.url}`)
    const artifact = new Uint8Array(await response.arrayBuffer())
    if (sha256(artifact) !== release.sha256) throw new Error(`SHA-256 mismatch: ${release.url}`)
    const binary = release.member ? await extractBinary(artifact, release.url, release.member) : artifact
    if (sha256(binary) !== release.binarySha256) throw new Error(`Executable SHA-256 mismatch: ${release.url}`)

    await mkdir(dirname(path), { recursive: true })
    const tempPath = `${path}.${randomUUID()}.tmp`
    try {
        await writeFile(tempPath, binary, { mode: 0o755, flag: 'wx' })
        await rename(tempPath, path)
    } finally {
        await rm(tempPath, { force: true })
    }
}

export async function prepareNativeTools(platformDir: string, mode: 'source' | 'standalone' | 'tunwg'): Promise<void> {
    if (!Object.hasOwn(releases, platformDir)) throw new Error(`Unsupported platform: ${platformDir}`)
    const platformReleases = releases[platformDir as keyof typeof releases]
    const dir = mode === 'standalone' ? join(toolsDir, 'native', platformDir) : join(toolsDir, 'unpacked')
    const suffix = platformDir.endsWith('-win32') ? '.exe' : ''
    const tools: Tool[] = mode === 'source' ? ['ripgrep', 'difftastic']
        : mode === 'tunwg' ? ['tunwg'] : ['ripgrep', 'difftastic', 'tunwg']

    const results = await Promise.allSettled(tools.map((tool) => {
        const path = mode === 'tunwg'
            ? join(tunwgDir, `tunwg-${platformDir}${suffix}`)
            : join(dir, binaryNames[tool] + suffix)
        return prepareTool(tool, platformReleases[tool], path)
    }))
    for (const result of results) {
        if (result.status === 'rejected') throw result.reason
    }
}

if (import.meta.main) {
    try {
        if (process.argv[2] === '--tunwg') {
            for (const platformDir of Object.keys(releases)) await prepareNativeTools(platformDir, 'tunwg')
        } else {
            await prepareNativeTools(`${process.arch}-${process.platform}`, 'source')
        }
    } catch (error) {
        console.error('Failed to prepare native tools:', error instanceof Error ? error.message : String(error))
        process.exitCode = 1
    }
}
