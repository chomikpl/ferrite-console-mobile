package com.rt950pro.transport.mock

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MockTransportFaultTest {
    @Test
    fun `partial writes are recorded and passed to responder`() = runTest {
        var observed = byteArrayOf()
        val transport = MockTransport(
            faultPlan = MockFaultPlan(partialWriteBytes = 2),
            responder = { bytes -> observed = bytes; null },
        )
        transport.connect()
        transport.write(byteArrayOf(1, 2, 3, 4))
        assertContentEquals(byteArrayOf(1, 2), observed)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), transport.writes.single())
    }

    @Test
    fun `disconnect fault emits a close event and drops connection`() = runTest {
        val transport = MockTransport(faultPlan = MockFaultPlan(disconnectOnWrite = 1))
        transport.connect()
        transport.write(byteArrayOf(1))
        val event = transport.incoming.first()
        assertTrue(event is com.rt950pro.transport.TransportEvent.Closed)
        assertFalse(transport.connected)
    }
}
