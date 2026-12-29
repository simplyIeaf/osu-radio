package night.milkyway.antisocialcord.api

import night.milkyway.antisocialcord.model.ActivityArguments
import night.milkyway.antisocialcord.model.RpcError
import night.milkyway.antisocialcord.model.RpcEvent
import night.milkyway.antisocialcord.model.RpcPayload

/**
 * Abstract RPC event handler. Should be implemented by event consumers.
 *
 * Callbacks can be invoked from a binder thread, so switch to the main thread before touching UI.
 */
abstract class AbstractRpcEventHandler {
    /**
     * Emitted when the connection is ready (often as soon as Discord sends the DISPATCH frame)
     */
    open fun onReady(payload: RpcPayload) {}
    /**
     * Emitted when Discord sends the first frame after connecting to the IPC service
     */
    open fun onDispatch(payload: RpcPayload) {}

    /**
     * @param arguments Activity arguments
     * @param event Event type (might be null on most cases)
     */
    open fun onSetActivity(arguments: ActivityArguments?, event: RpcEvent?, nonce: String?) {}

    /**
     * Emitted when Discord rejects a request
     *
     * @param error Error code and message returned by Discord
     * @param nonce Nonce of the failed request
     */
    open fun onSetActivityError(error: RpcError?, nonce: String?) {}

    /**
     * Emitted when the RPC client has successfully connected to Discord
     */
    open fun onConnected() {}

    /**
     * Emitted when Discord closes the RPC connection
     *
     * @param code Close code (1006 abnormal, 4000 invalid application id)
     * @param reason Close reason, if Discord provided one
     */
    open fun onClose(code: Int, reason: String?) {}

    /**
     * Emitted when the RPC client has disconnected from Discord
     */
    open fun onDisconnected(code: Int? = null) {}
}