package com.andver.ddr.relay.handler

import com.andver.client.notification.handler.AbstractClientNotificationEventHandler
import com.andver.client.notification.model.client.payload.CompanionCommandPayload
import com.andver.ddr.relay.companion.CompanionService
import com.andver.ddr.relay.model.CompanionCommandRequest
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

@Component
class CompanionCommandHandler(
  private val companionService: CompanionService,
) : AbstractClientNotificationEventHandler<CompanionCommandPayload>() {
  override val eventType: String = "companion.command"
  override val payloadType = CompanionCommandPayload::class.java

  override fun handle(userId: Long, deviceId: String?, payload: CompanionCommandPayload?): Mono<Unit> {
    if (payload == null || deviceId.isNullOrBlank()) {
      return Mono.empty()
    }
    return companionService.command(
      CompanionCommandRequest(
        userId = userId,
        deviceId = deviceId,
        sessionId = payload.sessionId,
        command = payload.command,
        value = payload.value,
      )
    )
  }
}
