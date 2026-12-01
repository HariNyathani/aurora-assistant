import { feature } from 'bun:bundle';

import difftasticArchiveLicense from '../../tools/archives/difftastic-LICENSE' assert { type: 'file' };
import ripgrepArchiveLicense from '../../tools/archives/ripgrep-LICENSE' assert { type: 'file' };
import difftasticLicense from '../../tools/licenses/difftastic-LICENSE' assert { type: 'file' };
import ripgrepLicense from '../../tools/licenses/ripgrep-LICENSE' assert { type: 'file' };
import tunwgLicense from '../../../shared/tools/tunwg/LICENSE' assert { type: 'file' };

export interface EmbeddedAsset {
    relativePath: string;
    sourcePath: string;
}

function asset(relativePath: string, sourcePath: string): EmbeddedAsset {
    return {
        relativePath,
        sourcePath
    };
}

const COMMON_ASSETS: EmbeddedAsset[] = [
    asset('tools/archives/difftastic-LICENSE', difftasticArchiveLicense),
    asset('tools/archives/ripgrep-LICENSE', ripgrepArchiveLicense),
    asset('tools/licenses/difftastic-LICENSE', difftasticLicense),
    asset('tools/licenses/ripgrep-LICENSE', ripgrepLicense),
    asset('tools/tunwg/LICENSE', tunwgLicense)
];

async function selectEmbeddedAssets(): Promise<EmbeddedAsset[]> {
    if (feature('HAPI_TARGET_DARWIN_ARM64')) {
        const [
            { default: difftasticArm64Darwin },
            { default: ripgrepArm64Darwin },
            { default: tunwgArm64Darwin }
        ] = await Promise.all([
            import('../../tools/native/arm64-darwin/difft', { assert: { type: 'file' } }),
            import('../../tools/native/arm64-darwin/rg', { assert: { type: 'file' } }),
            import('../../tools/native/arm64-darwin/tunwg', { assert: { type: 'file' } })
        ]);
        return [
            ...COMMON_ASSETS,
            asset('tools/unpacked/difft', difftasticArm64Darwin),
            asset('tools/unpacked/rg', ripgrepArm64Darwin),
            asset('tools/tunwg/tunwg', tunwgArm64Darwin)
        ];
    }

    if (feature('HAPI_TARGET_DARWIN_X64')) {
        const [
            { default: difftasticX64Darwin },
            { default: ripgrepX64Darwin },
            { default: tunwgX64Darwin }
        ] = await Promise.all([
            import('../../tools/native/x64-darwin/difft', { assert: { type: 'file' } }),
            import('../../tools/native/x64-darwin/rg', { assert: { type: 'file' } }),
            import('../../tools/native/x64-darwin/tunwg', { assert: { type: 'file' } })
        ]);
        return [
            ...COMMON_ASSETS,
            asset('tools/unpacked/difft', difftasticX64Darwin),
            asset('tools/unpacked/rg', ripgrepX64Darwin),
            asset('tools/tunwg/tunwg', tunwgX64Darwin)
        ];
    }

    if (feature('HAPI_TARGET_LINUX_ARM64')) {
        const [
            { default: difftasticArm64Linux },
            { default: ripgrepArm64Linux },
            { default: tunwgArm64Linux }
        ] = await Promise.all([
            import('../../tools/native/arm64-linux/difft', { assert: { type: 'file' } }),
            import('../../tools/native/arm64-linux/rg', { assert: { type: 'file' } }),
            import('../../tools/native/arm64-linux/tunwg', { assert: { type: 'file' } })
        ]);
        return [
            ...COMMON_ASSETS,
            asset('tools/unpacked/difft', difftasticArm64Linux),
            asset('tools/unpacked/rg', ripgrepArm64Linux),
            asset('tools/tunwg/tunwg', tunwgArm64Linux)
        ];
    }

    if (feature('HAPI_TARGET_LINUX_X64')) {
        const [
            { default: difftasticX64Linux },
            { default: ripgrepX64Linux },
            { default: tunwgX64Linux }
        ] = await Promise.all([
            import('../../tools/native/x64-linux/difft', { assert: { type: 'file' } }),
            import('../../tools/native/x64-linux/rg', { assert: { type: 'file' } }),
            import('../../tools/native/x64-linux/tunwg', { assert: { type: 'file' } })
        ]);
        return [
            ...COMMON_ASSETS,
            asset('tools/unpacked/difft', difftasticX64Linux),
            asset('tools/unpacked/rg', ripgrepX64Linux),
            asset('tools/tunwg/tunwg', tunwgX64Linux)
        ];
    }

    if (feature('HAPI_TARGET_WIN32_X64')) {
        const [
            { default: difftasticX64Win32 },
            { default: ripgrepX64Win32 },
            { default: tunwgX64Win32 }
        ] = await Promise.all([
            import('../../tools/native/x64-win32/difft.exe', { assert: { type: 'file' } }),
            import('../../tools/native/x64-win32/rg.exe', { assert: { type: 'file' } }),
            import('../../tools/native/x64-win32/tunwg.exe', { assert: { type: 'file' } })
        ]);
        return [
            ...COMMON_ASSETS,
            asset('tools/unpacked/difft.exe', difftasticX64Win32),
            asset('tools/unpacked/rg.exe', ripgrepX64Win32),
            asset('tools/tunwg/tunwg.exe', tunwgX64Win32)
        ];
    }

    throw new Error('No build target feature flag set. Build with --feature=HAPI_TARGET_*.');
}

export async function loadEmbeddedAssets(): Promise<EmbeddedAsset[]> {
    return selectEmbeddedAssets();
}
