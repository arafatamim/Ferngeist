package com.tamimarafat.ferngeist.gateway.porthole

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructTimeval
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException

/** The parts of [Socket] OkHttp uses, over a connected descriptor from [open]. */
internal class PortholeSocket(
    private val open: (port: Int) -> ParcelFileDescriptor,
) : Socket() {
    private val lock = Any()
    private var stream: ParcelFileDescriptor? = null
    private var closed = false
    private var readTimeoutMs = 0
    private var inputShutdown = false
    private var outputShutdown = false

    override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)

    override fun connect(
        endpoint: SocketAddress?,
        timeout: Int,
    ) {
        val opened = open((endpoint as InetSocketAddress).port)
        synchronized(lock) {
            if (closed) {
                opened.close()
                throw SocketException("Socket closed")
            }
            stream = opened
        }
        soTimeout = readTimeoutMs
    }

    override fun isConnected(): Boolean = synchronized(lock) { stream != null }

    override fun isClosed(): Boolean = synchronized(lock) { closed }

    override fun isInputShutdown(): Boolean = inputShutdown

    override fun isOutputShutdown(): Boolean = outputShutdown

    override fun shutdownInput() {
        io { Os.shutdown(it, OsConstants.SHUT_RD) }
        inputShutdown = true
    }

    override fun shutdownOutput() {
        io { Os.shutdown(it, OsConstants.SHUT_WR) }
        outputShutdown = true
    }

    override fun getSoTimeout(): Int = readTimeoutMs

    /** OkHttp checks a pooled connection by reading with a 1 ms timeout, so this has to work. */
    override fun setSoTimeout(timeout: Int) {
        readTimeoutMs = timeout
        if (isConnected) {
            io {
                val limit = StructTimeval.fromMillis(timeout.toLong())
                Os.setsockoptTimeval(it, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO, limit)
            }
        }
    }

    override fun setTcpNoDelay(on: Boolean) = Unit

    override fun getInputStream(): InputStream = input

    override fun getOutputStream(): OutputStream = output

    override fun close() {
        synchronized(lock) {
            closed = true
            stream?.let {
                // Closing alone leaves a read on another thread blocked.
                val _ = runCatching { Os.shutdown(it.fileDescriptor, OsConstants.SHUT_RDWR) }
                it.close()
            }
        }
    }

    private val input =
        object : InputStream() {
            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE_MASK
            }

            override fun read(
                bytes: ByteArray,
                offset: Int,
                length: Int,
            ): Int {
                if (length == 0) return 0
                val count = io { Os.read(it, bytes, offset, length) }
                return if (count == 0) -1 else count
            }

            override fun close() = this@PortholeSocket.close()
        }

    private val output =
        object : OutputStream() {
            override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int,
            ) {
                var written = 0
                while (written < length) {
                    written += io { Os.write(it, bytes, offset + written, length - written) }
                }
            }

            override fun close() = this@PortholeSocket.close()
        }

    private inline fun <T> io(block: (FileDescriptor) -> T): T {
        val descriptor =
            synchronized(lock) { stream?.takeUnless { closed }?.fileDescriptor }
                ?: throw SocketException("Socket is closed or not connected")
        return try {
            block(descriptor)
        } catch (error: ErrnoException) {
            // SO_RCVTIMEO reports an elapsed timeout as EAGAIN.
            throw if (error.errno == OsConstants.EAGAIN) {
                SocketTimeoutException("Read timed out").apply { initCause(error) }
            } else {
                IOException(error.message, error)
            }
        }
    }

    private companion object {
        const val BYTE_MASK = 0xff
    }
}
