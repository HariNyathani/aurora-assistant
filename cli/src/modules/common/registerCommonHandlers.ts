import type { RpcHandlerManager } from '@/api/rpc/RpcHandlerManager'
import { registerAgyModelHandlers } from './handlers/agyModels'
import { registerBashHandlers } from './handlers/bash'
import { registerClaudeModelHandlers } from './handlers/claudeModels'
import { registerCodexModelHandlers } from './handlers/codexModels'
import { registerCursorModelHandlers } from './handlers/cursorModels'
import { registerOpencodeModelHandlers } from './handlers/opencodeModels'
import { registerOpencodeModelVariantsHandlers } from './handlers/opencodeModelVariants'
import { registerPiModelHandlers } from './handlers/piModels'
import { registerGrokModelHandlers } from './handlers/grokModels'
import { registerCopilotModelHandlers } from './handlers/copilotModels'
import { registerKimiModelHandlers } from './handlers/kimiModels'
import { registerDirectoryHandlers } from './handlers/directories'
import { registerDifftasticHandlers } from './handlers/difftastic'
import { registerFileHandlers } from './handlers/files'
import { registerGitHandlers } from './handlers/git'
import { registerRipgrepHandlers } from './handlers/ripgrep'
import { registerSlashCommandHandlers } from './handlers/slashCommands'
import { registerSkillsHandlers } from './handlers/skills'
import { registerUploadHandlers } from './handlers/uploads'

/** Optional machine-level handler context. */
export interface CommonHandlerOptions {
    /**
     * Primary workspace root for the machine-level Pi model probe: the catalog
     * (and its `currentModelId` default) is read from the workspace new
     * sessions spawn into. Absent ⇒ the runner's own cwd is probed.
     */
    piProbeCwd?: string
}

export function registerCommonHandlers(
    rpcHandlerManager: RpcHandlerManager,
    workingDirectory: string,
    options?: CommonHandlerOptions
): void {
    registerAgyModelHandlers(rpcHandlerManager)
    registerBashHandlers(rpcHandlerManager, workingDirectory)
    registerClaudeModelHandlers(rpcHandlerManager)
    registerCodexModelHandlers(rpcHandlerManager)
    registerCursorModelHandlers(rpcHandlerManager)
    registerOpencodeModelHandlers(rpcHandlerManager)
    registerOpencodeModelVariantsHandlers(rpcHandlerManager)
    registerPiModelHandlers(rpcHandlerManager, options?.piProbeCwd)
    registerGrokModelHandlers(rpcHandlerManager)
    registerCopilotModelHandlers(rpcHandlerManager)
    registerKimiModelHandlers(rpcHandlerManager)
    registerFileHandlers(rpcHandlerManager, workingDirectory)
    registerDirectoryHandlers(rpcHandlerManager, workingDirectory)
    registerRipgrepHandlers(rpcHandlerManager, workingDirectory)
    registerDifftasticHandlers(rpcHandlerManager, workingDirectory)
    registerSlashCommandHandlers(rpcHandlerManager, workingDirectory)
    registerSkillsHandlers(rpcHandlerManager, workingDirectory)
    registerGitHandlers(rpcHandlerManager, workingDirectory)
    registerUploadHandlers(rpcHandlerManager)
}
