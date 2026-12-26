package com.tamimarafat.ferngeist.gateway.porthole

import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Sockets that reach the local gateway through Porthole's descriptors. There is no loopback
 * proxy on purpose: any app on the phone could connect to one.
 */
internal class PortholeSocketFactory(
    private val context: Context,
    private val workspace: PortholeWorkspace,
) : SocketFactory() {
    override fun createSocket(): Socket = PortholeSocket(::open)

    override fun createSocket(
        host: String?,
        port: Int,
    ): Socket = connected(port)

    override fun createSocket(
        host: String?,
        port: Int,
        localHost: InetAddress?,
        localPort: Int,
    ): Socket = connected(port)

    override fun createSocket(
        host: InetAddress?,
        port: Int,
    ): Socket = connected(port)

    override fun createSocket(
        address: InetAddress?,
        port: Int,
        localAddress: InetAddress?,
        localPort: Int,
    ): Socket = connected(port)

    private fun connected(port: Int) =
        createSocket().apply { connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port)) }

    private fun open(port: Int): ParcelFileDescriptor =
        try {
            workspace.openStream(port)
        } catch (error: FileNotFoundException) {
            throw IOException(context.getString(unreachableMessage()), error)
        } catch (error: SecurityException) {
            throw IOException(context.getString(unreachableMessage()), error)
        }

    /** A failed stream alone never proves lost access, so ask Porthole which it is. */
    private fun unreachableMessage(): Int {
        val status = workspace.status()
        return when {
            status == null -> R.string.porthole_unavailable
            !status.granted -> R.string.porthole_access_lost
            else -> R.string.porthole_gateway_stopped
        }
    }
}
