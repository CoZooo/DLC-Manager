package com.cozooo.dlc_manager.server

import io.netty.buffer.ByteBuf
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DlcPortMultiplexerHandler : ChannelInboundHandlerAdapter() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val toBackend = Channel<ByteArray>(Channel.UNLIMITED)
    private val closed = AtomicBoolean(false)
    private val backendRef = AtomicReference<Socket?>(null)
    private var mode: Mode = Mode.Probing()

    override fun channelRead(context: ChannelHandlerContext, message: Any) {
        if (message !is ByteBuf) {
            context.fireChannelRead(message)
            return
        }
        try {
            when (val current = mode) {
                Mode.Minecraft -> context.fireChannelRead(message.retain())
                is Mode.Probing -> {
                    if (!current.consume(message)) return
                    if (!current.probe.contentEquals(PREFACE)) {
                        mode = Mode.Minecraft
                        removeSelf(context)
                        val replay = context.alloc().buffer(current.probe.size + message.readableBytes())
                        replay.writeBytes(current.probe)
                        replay.writeBytes(message, message.readerIndex(), message.readableBytes())
                        context.fireChannelRead(replay)
                        return
                    }
                    mode = Mode.Dlc
                    startBackend(context)
                    enqueueReadable(message)
                }
                Mode.Dlc -> enqueueReadable(message)
            }
        } finally {
            message.release()
        }
    }

    private fun enqueueReadable(message: ByteBuf) {
        if (closed.get() || !message.isReadable) return
        val bytes = ByteArray(message.readableBytes())
        message.readBytes(bytes)
        if (bytes.isNotEmpty()) toBackend.trySend(bytes)
    }

    private fun startBackend(context: ChannelHandlerContext) {
        scope.launch {
            var listener: ServerSocket? = null
            var client: Socket? = null
            var accepted: Socket? = null
            try {
                val serverSocket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
                listener = serverSocket
                val openedClient = Socket()
                client = openedClient
                runInterruptible {
                    openedClient.connect(
                        InetSocketAddress(InetAddress.getLoopbackAddress(), serverSocket.localPort),
                        CONNECT_TIMEOUT_MILLIS,
                    )
                }
                val acceptedSocket = runInterruptible { serverSocket.accept() }
                accepted = acceptedSocket
                serverSocket.close()
                listener = null
                if (closed.get() || !isActive || !backendRef.compareAndSet(null, openedClient)) {
                    return@launch
                }
                val serverJob = launch { runInterruptible { DlcServerService.handleClient(acceptedSocket) } }
                val writerJob = launch { writeBackendLoop(openedClient) }
                readBackendLoop(context, openedClient)
                writerJob.cancel()
                serverJob.cancel()
            } catch (_: IOException) {
                closeChannel(context)
            } finally {
                try { listener?.close() } catch (_: IOException) {}
                try { accepted?.close() } catch (_: IOException) {}
                try { client?.close() } catch (_: IOException) {}
                closeBackend()
            }
        }
    }

    private suspend fun writeBackendLoop(socket: Socket) {
        try {
            val output = socket.getOutputStream()
            for (bytes in toBackend) {
                runInterruptible {
                    output.write(bytes)
                    output.flush()
                }
            }
        } catch (_: IOException) {
        }
    }

    private suspend fun readBackendLoop(context: ChannelHandlerContext, socket: Socket) {
        try {
            socket.getInputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                while (!closed.get()) {
                    val count = runInterruptible { input.read(buffer) }
                    if (count < 0) break
                    if (count == 0) continue
                    val bytes = buffer.copyOf(count)
                    context.executor().execute { writeRaw(context, bytes) }
                }
            }
        } catch (_: IOException) {
        } finally {
            closeChannel(context)
        }
    }

    private fun removeSelf(context: ChannelHandlerContext) {
        if (context.pipeline().context(this) != null) context.pipeline().remove(this)
    }

    private fun closeChannel(context: ChannelHandlerContext) {
        context.executor().execute {
            if (context.channel().isOpen) context.close()
        }
    }

    private fun writeRaw(context: ChannelHandlerContext, bytes: ByteArray) {
        if (!context.channel().isActive) return
        context.channel().unsafe().write(Unpooled.wrappedBuffer(bytes), context.newPromise())
        context.channel().unsafe().flush()
    }

    private fun closeBackend() {
        if (!closed.compareAndSet(false, true)) return
        toBackend.close()
        try { backendRef.getAndSet(null)?.close() } catch (_: IOException) {}
        scope.cancel()
    }

    override fun channelInactive(context: ChannelHandlerContext) {
        closeBackend()
        super.channelInactive(context)
    }

    override fun handlerRemoved(context: ChannelHandlerContext) {
        closeBackend()
        super.handlerRemoved(context)
    }

    override fun exceptionCaught(context: ChannelHandlerContext, cause: Throwable) {
        closeBackend()
        context.close()
    }

    private sealed interface Mode {
        class Probing : Mode {
            val probe = ByteArray(PREFACE.size)
            var size = 0

            fun consume(input: ByteBuf): Boolean {
                val count = minOf(PREFACE.size - size, input.readableBytes())
                input.readBytes(probe, size, count)
                size += count
                return size == PREFACE.size
            }
        }

        object Minecraft : Mode
        object Dlc : Mode
    }

    companion object {
        @JvmField val PREFACE = byteArrayOf('D'.code.toByte(), 'L'.code.toByte(), 'C'.code.toByte(), 'M'.code.toByte(), 1)
        private const val CONNECT_TIMEOUT_MILLIS = 5000
    }
}
