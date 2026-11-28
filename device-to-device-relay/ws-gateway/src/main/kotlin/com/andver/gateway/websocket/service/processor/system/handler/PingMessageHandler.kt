package com.andver.gateway.websocket.service.processor.system.handler

import com.andver.gateway.websocket.model.InternalClientWebSocketEvent
import com.andver.gateway.websocket.service.DevicePresenceService
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

@Component
class PingMessageHandler(
  private val devicePresenceService: DevicePresenceService,
) : SystemMessageHandler {
  override val type = "PING"

  override fun handle(message: InternalClientWebSocketEvent): Mono<Void> {
    val userId = message.userId
    val deviceId = message.deviceId
    log.debug("---> Ping message from userId={} deviceId={}", userId, deviceId)
    if (userId == null || deviceId.isNullOrBlank()) {
      return Mono.empty()
    }
    return devicePresenceService.heartbeat(userId, deviceId)
  }

  private companion object {
    private val log: Logger = LogManager.getLogger()
  }
}
