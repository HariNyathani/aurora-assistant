import { logger } from '@/ui/logger';
import { RPC_METHODS } from '@hapi/protocol/rpcMethods';
import type { RpcHandlerManager } from '@/api/rpc/RpcHandlerManager';
import {
    listPiModelsForMachine,
    type ListPiModelsForMachineRequest,
    type ListPiModelsForMachineResponse
} from '../piModels';
import { getErrorMessage, rpcError } from '../rpcResponses';

/**
 * @param probeCwd the machine's primary workspace root: the catalog (and its
 * authoritative `currentModelId` default) is probed there, matching the
 * workspace new sessions spawn into. Falls back to the runner's cwd.
 */
export function registerPiModelHandlers(
    rpcHandlerManager: RpcHandlerManager,
    probeCwd?: string
): void {
    rpcHandlerManager.registerHandler<ListPiModelsForMachineRequest, ListPiModelsForMachineResponse>(
        RPC_METHODS.ListPiModelsForMachine,
        async () => {
            logger.debug('List Pi models request');

            try {
                return await listPiModelsForMachine(probeCwd);
            } catch (error) {
                logger.debug('Failed to list Pi models:', error);
                return rpcError(getErrorMessage(error, 'Failed to list Pi models'));
            }
        }
    );
}
