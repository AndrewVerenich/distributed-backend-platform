package com.andver.gateway.websocket.handler

import com.andver.gateway.websocket.model.InternalClientWebSocketEvent
import com.andver.gateway.websocket.model.OutboundServerEvent
import com.andver.gateway.websocket.service.DevicePresenceService
import com.andver.gateway.websocket.service.UserSubscriptionService
import com.andver.gateway.websocket.service.dispatcher.ClientMessageDispatcher
import com.fasterxml.jackson.databind.ObjectMapper
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import org.springframework.stereotype.Component
import org.springframework.web.reactive.socket.WebSocketHandler
import org.springframework.web.reactive.socket.WebSocketMessage
import org.springframework.web.reactive.socket.WebSocketSession
import reactor.core.publisher.Mono

@Component
class UserChannelHandler(
  private val userSubscriptionService: UserSubscriptionService,
  private val clientMessageDispatcher: ClientMessageDispatcher,
  private val devicePresenceService: DevicePresenceService,
  private val objectMapper: ObjectMapper,
) : WebSocketHandler {

  override fun handle(session: WebSocketSession): Mono<Void> {
    val userId = session.attributes[USER_ID] as Long
    val deviceId = session.attributes[DEVICE_ID] as String
    val deviceName = session.attributes[DEVICE_NAME] as String?

    val incomingMessages = session.receive()
      .doOnNext { log.debug("---> Received message from userId={} deviceId={} message={}", userId, deviceId, it.payloadAsText) }
      .mapNotNull { message -> deserialize(message, userId, deviceId) }
      .flatMap { event -> clientMessageDispatcher.dispatch(event!!) }

    val outcomeMessages = session.send(
      userSubscriptionService.subscribeToUserNotifications(userId)
        .concatMap { raw ->
          val filtered = filterForDevice(raw, deviceId)
          if (filtered == null) Mono.empty() else Mono.just(filtered)
        }
        .doOnNext { log.debug("<--- Send message to userId={} deviceId={} message={}", userId, deviceId, it) }
        .map { payload -> session.textMessage(payload) }
    )

    return devicePresenceService.register(userId, deviceId, deviceName)
      .then(outcomeMessages.and(incomingMessages))
      .doFinally { devicePresenceService.unregister(userId, deviceId).subscribe() }
      .then()
  }

  private fun filterForDevice(raw: String, deviceId: String): String? {
    return try {
      val event = objectMapper.readValue(raw, OutboundServerEvent::class.java)
      val targets = event.targetDeviceIds
      val excludes = event.excludeDeviceIds
      if (!targets.isNullOrEmpty() && deviceId !in targets) {
        return null
      }
      if (!excludes.isNullOrEmpty() && deviceId in excludes) {
        return null
      }
      raw
    } catch (ex: Exception) {
      log.warn("Cannot parse outbound event for device filter, forwarding as-is: {}", ex.message)
      raw
    }
  }

  private fun deserialize(message: WebSocketMessage, userId: Long, deviceId: String): InternalClientWebSocketEvent? {
    return try {
      objectMapper.readValue(message.payloadAsText, InternalClientWebSocketEvent::class.java).apply {
        this.userId = userId
        this.deviceId = deviceId
      }
    } catch (ex: Exception) {
      log.error("---> Cannot deserialize message for userId=$userId deviceId=$deviceId, message=${message.payloadAsText}", ex)
      null
    }
  }

  private companion object {
    private val log: Logger = LogManager.getLogger()
  }
}
