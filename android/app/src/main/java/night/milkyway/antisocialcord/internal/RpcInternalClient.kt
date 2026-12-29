package night.milkyway.antisocialcord.internal

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.discord.socialsdk.rpc.IDiscordRpcCallback
import com.discord.socialsdk.rpc.IDiscordRpcConnection
import com.discord.socialsdk.rpc.IDiscordRpcService
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.ClassDiscriminatorMode
import kotlinx.serialization.json.Json
import night.milkyway.antisocialcord.api.AbstractRpcEventHandler
import night.milkyway.antisocialcord.internal.utils.FrameQueue
import night.milkyway.antisocialcord.internal.utils.SocialSdkConsts
import night.milkyway.antisocialcord.model.ActivityArguments
import night.milkyway.antisocialcord.model.RpcCommand
import night.milkyway.antisocialcord.model.RpcError
import night.milkyway.antisocialcord.model.RpcEvent
import night.milkyway.antisocialcord.model.RpcPayload
import night.milkyway.antisocialcord.model.exception.GenericSdkException

internal open class RpcInternalClient(
    private val context: Context,
    private val listeners: List<AbstractRpcEventHandler>?,
    private val discordPackages: List<String> = SocialSdkConsts.DISCORD_PACKAGES,
    channelCapacity: Int = 50,
) : AbstractRpcEventHandler() {
    private enum class RpcStateConnection {
        Connected,
        Disconnected
    }

    companion object {
        private const val TAG = "DiscordSocialSdk"

        @OptIn(ExperimentalSerializationApi::class)
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            classDiscriminatorMode = ClassDiscriminatorMode.NONE
        }
    }

    @Volatile
    private var connectionState: RpcStateConnection = RpcStateConnection.Disconnected

    @Volatile
    private var readyFlag: Boolean = false
    val isConnectionReady: Boolean
        get() {
            return rpcConnection != null && isBound && connectionState == RpcStateConnection.Connected && readyFlag
        }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val frameQueue = FrameQueue(channelCapacity)

    @Volatile
    private var readyTimeoutJob: Job? = null

    @Volatile
    private var isBound: Boolean = false

    @Volatile
    private var disconnecting: Boolean = false

    @Volatile
    private var pendingApplicationId: Long? = null

    @Volatile
    private var rpcService: IDiscordRpcService? = null

    @Volatile
    private var rpcConnection: IDiscordRpcConnection? = null


    private val serviceConnection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            rpcService = IDiscordRpcService.Stub.asInterface(service)
            val applicationId = pendingApplicationId ?: return

            startReadyTimeout()
            try {
                val connection = rpcService?.connect(
                    applicationId,
                    SocialSdkConsts.RPC_VERSION,
                    callback
                )
                if (connection == null) {
                    Log.e(TAG, "Discord rejected the RPC handshake")
                    disconnect(SocialSdkConsts.CLOSE_ABNORMAL)
                    return
                }

                rpcConnection = connection
                onConnected()
            } catch (e: RemoteException) {
                Log.e(TAG, "Failed to connect to Discord: $e")
                disconnect(SocialSdkConsts.CLOSE_ABNORMAL)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // The binding is still alive, so keep it and let Android reconnect us.
            onDisconnected(SocialSdkConsts.CLOSE_ABNORMAL)
            startReadyTimeout()
        }
    }
    private val callback: IDiscordRpcCallback = object : IDiscordRpcCallback.Stub() {
        override fun onFrame(str: String?) {
            if (str == null) {
                return
            }
            try {
                val frame = json.decodeFromString(RpcPayload.serializer(), str)

                when (frame.command) {
                    RpcCommand.DISPATCH -> onDispatch(frame) // this returns a mocked user, discord doesn't return the actual user
                    RpcCommand.SET_ACTIVITY -> if (frame.event == RpcEvent.ERROR) {
                        onSetActivityError(frame.data, frame.nonce)
                    } else {
                        onSetActivity(frame.args, frame.event, frame.nonce)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "onFrame: $e")
            }
        }

        override fun onClose(i: Int, str: String?) {
            Log.w(TAG, "Connection closed ($i): $str")
            listeners?.forEach { it.onClose(i, str) }
            disconnect(i)
        }
    }

    fun isDiscordInstalled(): Boolean = resolveServiceIntent() != null

    fun connect(applicationId: Long) {
        if (isBound) {
            pendingApplicationId = applicationId
            return
        }

        pendingApplicationId = applicationId
        val serviceResolution = resolveServiceIntent() ?: run {
            pendingApplicationId = null
            throw GenericSdkException(
                "Either the Discord app is not installed, or you forgot to add the intent-filter to AndroidManifest.xml",
                SocialSdkConsts.INVALID_CLIENT_ID
            )
        }

        isBound = try {
            context.bindService(
                serviceResolution,
                this@RpcInternalClient.serviceConnection,
                Context.BIND_AUTO_CREATE
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "bindService denied: $e")
            pendingApplicationId = null
            throw GenericSdkException(
                "bindService was denied: ${e.message}",
                SocialSdkConsts.CLOSE_ABNORMAL
            )
        }

        if (!isBound) {
            pendingApplicationId = null
            throw GenericSdkException(
                "isBound returned false (when trying to bind the application context to the service)",
                SocialSdkConsts.CLOSE_ABNORMAL
            )
        }

        startReadyTimeout()
    }

    private fun startReadyTimeout() {
        readyTimeoutJob?.cancel()
        readyTimeoutJob = scope.launch {
            delay(SocialSdkConsts.RPC_READY_TIMEOUT_MS)
            if (!readyFlag) {
                Log.w(TAG, "Timed out waiting for the RPC connection to become ready")
                disconnect(SocialSdkConsts.CLOSE_ABNORMAL)
            }
        }
    }

    private fun cancelReadyTimeout() {
        readyTimeoutJob?.cancel()
        readyTimeoutJob = null
    }

    fun disconnect() = disconnect(null)

    private fun disconnect(code: Int?) {
        if (disconnecting) return
        if (!isBound && rpcConnection == null && pendingApplicationId == null) return

        disconnecting = true
        try {
            val connection = rpcConnection
            try {
                connection?.disconnect()
            } catch (e: RemoteException) {
                Log.e(TAG, "Failed to disconnect from Discord: $e")
            }

            if (isBound) {
                try {
                    context.unbindService(serviceConnection)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Service connection was already unbound: $e")
                }
                isBound = false
            }

            val droppedFrames = frameQueue.clear()
            pendingApplicationId = null
            onDisconnected(code)
            droppedFrames.forEach { it.onDropped?.invoke() }
        } finally {
            disconnecting = false
        }
    }

    fun close() {
        disconnect()
        scope.cancel()
    }

    private fun sendFrame(frame: String): Boolean {
        if (!isConnectionReady) return false
        return try {
            rpcConnection?.sendFrame(frame)
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to send frame: $e")
            false
        }
    }

    fun sendSerializedFrame(framePayload: RpcPayload, onDropped: (() -> Unit)? = null) {
        val frame = try {
            json.encodeToString(framePayload)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to serialize frame: $e")
            onDropped?.invoke()
            return
        }

        val dropped = frameQueue.add(FrameQueue.Entry(frame, onDropped))
        if (dropped != null) {
            Log.w(TAG, "Frame queue is full, dropped the oldest frame")
            dropped.onDropped?.invoke()
        }
        scope.launch { frameQueue.drain(::sendFrame) }
    }

    private fun resolveServiceIntent(): Intent? {
        discordPackages.forEach {
            val intent = Intent(SocialSdkConsts.INTENT_ACTION).apply {
                setPackage(it)
            }
            if (context.packageManager.resolveService(intent, 0) != null) {
                return intent
            }
        }
        return null
    }

    override fun onReady(payload: RpcPayload) {
        readyFlag = true
        cancelReadyTimeout()
        listeners?.forEach { it.onReady(payload) }

        scope.launch { frameQueue.drain(::sendFrame) }
    }

    override fun onDispatch(payload: RpcPayload) {
        listeners?.forEach { it.onDispatch(payload) }

        if (payload.event == RpcEvent.READY) {
            onReady(payload)
        }
    }

    override fun onSetActivity(arguments: ActivityArguments?, event: RpcEvent?, nonce: String?) {
        listeners?.forEach { it.onSetActivity(arguments, event, nonce) }
    }

    override fun onSetActivityError(error: RpcError?, nonce: String?) {
        listeners?.forEach { it.onSetActivityError(error, nonce) }
    }

    override fun onConnected() {
        connectionState = RpcStateConnection.Connected
        listeners?.forEach { it.onConnected() }
    }

    override fun onDisconnected(code: Int?) {
        cancelReadyTimeout()
        rpcService = null
        rpcConnection = null
        readyFlag = false
        connectionState = RpcStateConnection.Disconnected
        listeners?.forEach { it.onDisconnected(code) }
    }
}

