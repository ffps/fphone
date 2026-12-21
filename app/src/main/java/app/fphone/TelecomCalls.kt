package app.fphone

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/**
 * Connects Kukukha calls to Android Telecom so Bluetooth headsets and other system
 * calling surfaces can answer, reject and disconnect them.
 */
object TelecomCalls {
    private const val ACCOUNT_ID = "kukukha"
    private const val EXTRA_CALL_ID = "app.fphone.telecom.CALL_ID"
    private const val EXTRA_CALLER = "app.fphone.telecom.CALLER"
    private const val EXTRA_VIDEO = "app.fphone.telecom.VIDEO"

    private var accountHandle: PhoneAccountHandle? = null
    private val connections = LinkedHashMap<String, KukukhaConnection>()

    fun register(context: Context) {
        try {
            val component = ComponentName(context, KukukhaConnectionService::class.java)
            val handle = PhoneAccountHandle(component, ACCOUNT_ID)
            val account = PhoneAccount.builder(handle, context.getString(R.string.app_name))
                .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                .build()
            context.getSystemService(TelecomManager::class.java).registerPhoneAccount(account)
            accountHandle = handle
            MessageLog.add(context, "TELECOM", "self-managed phone account registered")
        } catch (e: Exception) {
            MessageLog.add(context, "TELECOM", "phone account registration failed: $e")
        }
    }

    fun createIncomingConnection(request: ConnectionRequest): Connection {
        val context = AppContextHolder.app
        val extras = request.extras
        val id = extras?.getString(EXTRA_CALL_ID).orEmpty()
        val name = extras?.getString(EXTRA_CALLER).orEmpty()
        val connection = KukukhaConnection(context, id, name)
        val call = context.calls.call
        if (id.isNotEmpty() && call?.id == id && context.calls.state == CallManager.State.INCOMING) {
            connections[id] = connection
            MessageLog.add(context, "TELECOM", "incoming Telecom connection created id=$id")
        } else {
            connection.setDisconnected(DisconnectCause(DisconnectCause.CANCELED))
            connection.destroy()
            MessageLog.add(context, "TELECOM", "stale incoming Telecom connection discarded id=$id")
        }
        return connection
    }

    fun showIncoming(context: Context, callId: String, caller: String, video: Boolean) {
        try {
            val handle = accountHandle ?: run {
                register(context)
                accountHandle
            } ?: return
            val extras = Bundle().apply {
                putString(EXTRA_CALL_ID, callId)
                putString(EXTRA_CALLER, caller)
                putBoolean(EXTRA_VIDEO, video)
            }
            context.getSystemService(TelecomManager::class.java).addNewIncomingCall(handle, extras)
            MessageLog.add(context, "TELECOM", "incoming call announced to Telecom id=$callId")
        } catch (e: Exception) {
            MessageLog.add(context, "TELECOM", "cannot announce incoming call: $e")
        }
    }

    fun setDialing(callId: String) {
        connections[callId]?.setDialing()
    }

    fun setActive(callId: String) {
        connections[callId]?.setActive()
    }

    fun finish(callId: String, cause: Int) {
        val connection = connections.remove(callId) ?: return
        try {
            connection.setDisconnected(DisconnectCause(cause))
            connection.destroy()
        } catch (_: Exception) {
        }
    }

    internal fun answer(callId: String) {
        MessageLog.add(AppContextHolder.app, "TELECOM", "headset/system requested answer id=$callId")
        val calls = AppContextHolder.app.calls
        if (calls.call?.id == callId && calls.state == CallManager.State.INCOMING) {
            // Headset answer is audio-only: the phone may be in the user's pocket.
            calls.accept(false)
        } else {
            finish(callId, DisconnectCause.CANCELED)
        }
    }

    internal fun reject(callId: String) {
        MessageLog.add(AppContextHolder.app, "TELECOM", "headset/system requested reject id=$callId")
        val calls = AppContextHolder.app.calls
        if (calls.call?.id == callId && calls.state == CallManager.State.INCOMING) {
            calls.reject()
        } else {
            finish(callId, DisconnectCause.REJECTED)
        }
    }

    internal fun disconnect(callId: String) {
        MessageLog.add(AppContextHolder.app, "TELECOM", "headset/system requested disconnect id=$callId")
        val calls = AppContextHolder.app.calls
        if (calls.call?.id == callId) calls.hangup() else finish(callId, DisconnectCause.LOCAL)
    }

    private object AppContextHolder {
        lateinit var app: App
    }

    fun initialize(context: Context) {
        AppContextHolder.app = context.applicationContext as App
        register(context)
    }

}

class KukukhaConnectionService : ConnectionService() {
    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle,
        request: ConnectionRequest
    ): Connection = TelecomCalls.createIncomingConnection(request)

    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle,
        request: ConnectionRequest
    ) {
        val id = request.extras?.getString("app.fphone.telecom.CALL_ID").orEmpty()
        MessageLog.add(this, "TELECOM", "incoming Telecom connection failed id=$id")
        super.onCreateIncomingConnectionFailed(connectionManagerPhoneAccount, request)
    }
}

private class KukukhaConnection(
    context: Context,
    private val callId: String,
    caller: String
) : Connection() {
    init {
        setConnectionProperties(PROPERTY_SELF_MANAGED)
        setAudioModeIsVoip(true)
        setCallerDisplayName(caller, TelecomManager.PRESENTATION_ALLOWED)
        setRinging()
    }

    override fun onAnswer() {
        TelecomCalls.answer(callId)
    }

    override fun onAnswer(videoState: Int) {
        TelecomCalls.answer(callId)
    }

    override fun onReject() {
        TelecomCalls.reject(callId)
    }

    override fun onReject(rejectReason: Int) {
        TelecomCalls.reject(callId)
    }

    override fun onDisconnect() {
        TelecomCalls.disconnect(callId)
    }

    override fun onAbort() {
        TelecomCalls.disconnect(callId)
    }
}
