package com.andver.ddr.relay.handler

import com.andver.client.notification.handler.AbstractClientNotificationEventHandler
import com.andver.client.notification.model.client.payload.CompanionDeclarePayload
import com.andver.ddr.relay.companion.CompanionService
import com.andver.ddr.relay.model.CompanionDeclareRequest
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

@Component
class CompanionDeclareHandler(
  private val companionService: CompanionService,
) : AbstractClientNotificationEventHandler<CompanionDeclarePayload>() {
  override val eventType: String = "companion.declare"
  override val payloadType = CompanionDeclarePayload::class.java

  override fun handle(userId: Long, deviceId: String?, payload: CompanionDeclarePayload?): Mono<Unit> {
    if (payload == null || deviceId.isNullOrBlank()) {
      return Mono.empty()
    }
    return companionService.declare(
      CompanionDeclareRequest(
        userId = userId,
        deviceId = deviceId,
        sessionId = payload.sessionId,
        role = payload.role,
        deviceName = payload.deviceName,
      )
    ).thenReturn(Unit)
  }
}
