package com.omegas.prohub.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class UsbReaderListenerTest {
    private val lock = Any()
    private var errors = 0
    private var bytes = 0
    private val reader = UsbReaderListener(lock, { bytes += it.size }, { errors++ })

    @Test
    fun `porta aberta entrega dados e erro`() {
        reader.onNewData(byteArrayOf(1, 2))
        reader.onRunError(RuntimeException("x"))
        assertEquals(2, bytes)
        assertEquals(1, errors)
    }

    @Test
    fun `erro atrasado da porta antiga nao derruba a nova`() {
        reader.retire()
        reader.onNewData(byteArrayOf(1))
        reader.onRunError(RuntimeException("porta fechada"))
        assertEquals(0, bytes)
        assertEquals(0, errors)
    }

    @Test
    fun `erro que esperava a reabertura terminar tambem e descartado`() {
        lateinit var late: Thread
        synchronized(lock) {
            late = thread { reader.onRunError(RuntimeException("atrasado")) }
            while (late.state != Thread.State.BLOCKED) Thread.yield()
            reader.retire()
        }
        late.join()
        assertEquals(0, errors)
    }

    @Test
    fun `linha repetida do registro sai uma vez ate a situacao mudar`() {
        val once = UsbLogOnce()
        assertTrue(once.fresh("abrindo"))
        assertTrue(once.fresh("falhou"))
        assertFalse(once.fresh("abrindo"))
        assertFalse(once.fresh("falhou"))
        once.reset()
        assertTrue(once.fresh("falhou"))
    }
}
