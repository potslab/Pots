package com.pusios.pots.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Резолвер выбора провайдера/модели для разового запроса (перевод диктофонной
// заметки): явный инстанс, локальный on-device или роутинг чата по умолчанию.
class AskOnceTargetTest {

    private val polza = ServiceInstance(instanceId = "inst-polza", serviceId = Service.Polza.id)
    private val local = ServiceInstance(instanceId = "inst-litert", serviceId = Service.LiteRT.id)

    @Test
    fun nullInstanceUsesChatFallbackSelection() {
        val target = resolveAskOnceTarget(
            instanceId = null,
            chatFallback = "chat-inst" to Service.Polza,
            configured = listOf(polza),
        )
        assertEquals("chat-inst" to Service.Polza, target)
    }

    @Test
    fun explicitInstanceResolvesToThatProvider() {
        val target = resolveAskOnceTarget(
            instanceId = "inst-litert",
            chatFallback = "chat-inst" to Service.Polza,
            configured = listOf(polza, local),
        )
        assertEquals("inst-litert" to Service.LiteRT, target)
    }

    @Test
    fun unknownInstanceReturnsNullWithoutFallbackToAnotherProvider() {
        assertNull(
            resolveAskOnceTarget(
                instanceId = "missing",
                chatFallback = "chat-inst" to Service.Polza,
                configured = listOf(polza, local),
            ),
        )
    }

    @Test
    fun configuredInstanceWithUnknownServiceIdReturnsNull() {
        assertNull(
            resolveAskOnceTarget(
                instanceId = "gone",
                chatFallback = "chat-inst" to Service.Polza,
                configured = listOf(ServiceInstance(instanceId = "gone", serviceId = "removed-provider")),
            ),
        )
    }
}
