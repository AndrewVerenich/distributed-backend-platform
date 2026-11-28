package com.andver.ddr.relay.companion

import com.andver.client.notification.model.server.DomainServerEvent
import com.andver.client.notification.model.server.DomainServerEventType
import com.andver.client.notification.sender.ClientNotificationSender
import com.andver.ddr.relay.model.CompanionCommandRequest
import com.andver.ddr.relay.model.CompanionDeclareRequest
import com.andver.ddr.relay.model.CompanionSessionView
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono
import java.time.Duration

data class CompanionSessionRecord(
  val sessionId: String,
  val userId: Long,
  val viewerDeviceId: String? = null,
  val remoteDeviceId: String? = null,
)

@Service
class CompanionService(
  private val redis: ReactiveStringRedisTemplate,
  private val sender: ClientNotificationSender,
) {
  private val log = LoggerFactory.getLogger(javaClass)
  private val mapper = jacksonObjectMapper()

  fun declare(request: CompanionDeclareRequest): Mono<CompanionSessionView> {
    val role = request.role.uppercase()
    if (role !in setOf("VIEWER", "REMOTE")) {
      return Mono.error(ResponseStatusException(HttpStatus.BAD_REQUEST, "role must be VIEWER or REMOTE"))
    }
    return getOrCreate(request.userId, request.sessionId).flatMap { session ->
      val updated = when (role) {
        "VIEWER" -> session.copy(viewerDeviceId = request.deviceId)
        else -> session.copy(remoteDeviceId = request.deviceId)
      }
      save(updated).thenReturn(toView(updated))
    }
  }

  fun command(request: CompanionCommandRequest): Mono<Unit> {
    return getOrCreate(request.userId, request.sessionId).flatMap { session ->
      val viewer = session.viewerDeviceId
        ?: return@flatMap Mono.error(ResponseStatusException(HttpStatus.CONFLICT, "NO_VIEWER: declare VIEWER first"))
      if (session.remoteDeviceId != null && request.deviceId != session.remoteDeviceId) {
        // allow any non-viewer device for demo flexibility, but prefer declared remote
        log.debug("Command from deviceId={} (declared remote={})", request.deviceId, session.remoteDeviceId)
      }
      if (request.deviceId == viewer) {
        return@flatMap Mono.error(ResponseStatusException(HttpStatus.FORBIDDEN, "viewer cannot send remote commands"))
      }
      sender.send(
        DomainServerEvent(
          type = DomainServerEventType.COMPANION_COMMAND.type,
          userId = request.userId,
          payload = mapOf(
            "sessionId" to request.sessionId,
            "command" to request.command.uppercase(),
            "value" to request.value,
            "fromDeviceId" to request.deviceId,
          ),
          targetDeviceIds = listOf(viewer),
          correlationId = request.sessionId,
        )
      ).doOnSuccess {
        log.info("Relayed companion.command sessionId={} to viewer={}", request.sessionId, viewer)
      }
    }
  }

  fun get(userId: Long, sessionId: String): Mono<CompanionSessionView> =
    getOrCreate(userId, sessionId).map { toView(it) }

  private fun getOrCreate(userId: Long, sessionId: String): Mono<CompanionSessionRecord> {
    val key = key(userId, sessionId)
    return redis.opsForValue().get(key)
      .map { mapper.readValue<CompanionSessionRecord>(it) }
      .switchIfEmpty(
        Mono.defer {
          val created = CompanionSessionRecord(sessionId = sessionId, userId = userId)
          save(created).thenReturn(created)
        }
      )
  }

  private fun save(record: CompanionSessionRecord): Mono<Boolean> {
    return redis.opsForValue().set(key(record.userId, record.sessionId), mapper.writeValueAsString(record), Duration.ofHours(2))
  }

  private fun toView(record: CompanionSessionRecord) = CompanionSessionView(
    sessionId = record.sessionId,
    userId = record.userId,
    viewerDeviceId = record.viewerDeviceId,
    remoteDeviceId = record.remoteDeviceId,
  )

  private fun key(userId: Long, sessionId: String) = "ddr:companion:$userId:$sessionId"
}
