package com.andver.ddr.relay.approve

import com.andver.client.notification.model.server.DomainServerEvent
import com.andver.client.notification.model.server.DomainServerEventType
import com.andver.client.notification.sender.ClientNotificationSender
import com.andver.ddr.relay.model.ApproveChallengeView
import com.andver.ddr.relay.model.ApproveResultView
import com.andver.ddr.relay.model.CompleteActionResponse
import com.andver.ddr.relay.model.CreateApproveRequest
import com.andver.ddr.relay.presence.PresenceReader
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono
import java.time.Duration
import java.time.Instant
import java.util.UUID

enum class ApproveStatus {
  PENDING, APPROVED, DENIED, EXPIRED, CANCELLED
}

data class ChallengeRecord(
  val challengeId: String,
  val userId: Long,
  val actionType: String,
  val summary: String,
  val initiatorDeviceId: String,
  val status: String,
  val requirePin: Boolean,
  val expiresAtEpochMs: Long,
  val grantToken: String? = null,
  val decidedByDeviceId: String? = null,
)

@Service
class ApproveService(
  private val redis: ReactiveStringRedisTemplate,
  private val presenceReader: PresenceReader,
  private val sender: ClientNotificationSender,
  @Value("\${approve.demo-pin:1234}") private val demoPin: String,
  @Value("\${approve.default-ttl-seconds:60}") private val defaultTtlSeconds: Long,
) {
  private val log = LoggerFactory.getLogger(javaClass)
  private val mapper = jacksonObjectMapper()

  fun create(request: CreateApproveRequest): Mono<ApproveChallengeView> {
    val ttl = if (request.ttlSeconds > 0) request.ttlSeconds else defaultTtlSeconds
    val idemKey = request.idempotencyKey

    val existing: Mono<ApproveChallengeView> =
      if (idemKey.isNullOrBlank()) Mono.empty()
      else redis.opsForValue().get(idempotencyKey(request.userId, idemKey))
        .flatMap { challengeId -> getChallenge(challengeId).map { toView(it) } }

    return existing.switchIfEmpty(
      presenceReader.listOnlineDevices(request.userId).flatMap { devices ->
        val others = devices.filter { it.deviceId != request.initiatorDeviceId }
        if (others.isEmpty()) {
          Mono.error(
            ResponseStatusException(
              HttpStatus.CONFLICT,
              "NO_DEVICE_AVAILABLE: no other online device to approve",
            )
          )
        } else {
          val challengeId = UUID.randomUUID().toString()
          val record = ChallengeRecord(
            challengeId = challengeId,
            userId = request.userId,
            actionType = request.actionType,
            summary = request.summary,
            initiatorDeviceId = request.initiatorDeviceId,
            status = ApproveStatus.PENDING.name,
            requirePin = request.requirePin,
            expiresAtEpochMs = Instant.now().plusSeconds(ttl).toEpochMilli(),
          )
          val persistIdem = if (idemKey.isNullOrBlank()) {
            Mono.just(true)
          } else {
            redis.opsForValue()
              .setIfAbsent(idempotencyKey(request.userId, idemKey), challengeId, Duration.ofSeconds(ttl))
          }
          persistIdem.flatMap { created ->
            if (created != true && !idemKey.isNullOrBlank()) {
              redis.opsForValue().get(idempotencyKey(request.userId, idemKey))
                .flatMap { existingId -> getChallenge(existingId).map { toView(it) } }
            } else {
              saveChallenge(record, ttl)
                .then(pushChallenge(record))
                .thenReturn(toView(record))
            }
          }
        }
      }
    )
  }

  fun decide(challengeId: String, deviceId: String, decision: String, pin: String?): Mono<ApproveResultView> {
    return getChallenge(challengeId).flatMap { record ->
      if (record.status != ApproveStatus.PENDING.name) {
        return@flatMap Mono.just(
          ApproveResultView(record.challengeId, record.status, record.grantToken, record.decidedByDeviceId)
        )
      }
      if (Instant.now().toEpochMilli() > record.expiresAtEpochMs) {
        return@flatMap expire(record).map {
          ApproveResultView(it.challengeId, it.status, null, null)
        }
      }
      if (deviceId == record.initiatorDeviceId) {
        return@flatMap Mono.error(
          ResponseStatusException(HttpStatus.FORBIDDEN, "initiator cannot approve own challenge")
        )
      }
      val normalized = decision.uppercase()
      if (normalized !in setOf(ApproveStatus.APPROVED.name, ApproveStatus.DENIED.name)) {
        return@flatMap Mono.error(ResponseStatusException(HttpStatus.BAD_REQUEST, "decision must be APPROVED or DENIED"))
      }
      if (normalized == ApproveStatus.APPROVED.name && record.requirePin && pin != demoPin) {
        return@flatMap Mono.error(ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid pin"))
      }

      val grantToken = if (normalized == ApproveStatus.APPROVED.name) UUID.randomUUID().toString() else null
      val updated = record.copy(
        status = normalized,
        grantToken = grantToken,
        decidedByDeviceId = deviceId,
      )
      val ttlLeft = ((record.expiresAtEpochMs - Instant.now().toEpochMilli()) / 1000).coerceAtLeast(5)
      saveChallenge(updated, ttlLeft)
        .then(storeGrantIfNeeded(updated, ttlLeft))
        .then(pushResult(updated))
        .thenReturn(ApproveResultView(updated.challengeId, updated.status, updated.grantToken, updated.decidedByDeviceId))
    }
  }

  fun complete(userId: Long, grantToken: String, actionType: String): Mono<CompleteActionResponse> {
    val key = grantKey(grantToken)
    return redis.opsForValue().getAndDelete(key)
      .switchIfEmpty(Mono.error(ResponseStatusException(HttpStatus.FORBIDDEN, "STEP_UP_REQUIRED_OR_INVALID_GRANT")))
      .flatMap { raw ->
        val grant: GrantRecord = mapper.readValue(raw)
        when {
          grant.userId != userId ->
            Mono.error(ResponseStatusException(HttpStatus.FORBIDDEN, "grant user mismatch"))
          grant.actionType != actionType ->
            Mono.error(ResponseStatusException(HttpStatus.CONFLICT, "grant actionType mismatch"))
          else -> Mono.just(
            CompleteActionResponse(
              status = "COMPLETED",
              actionType = actionType,
              message = "Sensitive action completed with two-factor approve grant",
            )
          )
        }
      }
  }

  fun get(challengeId: String): Mono<ApproveChallengeView> = getChallenge(challengeId).map { toView(it) }

  private fun expire(record: ChallengeRecord): Mono<ChallengeRecord> {
    val updated = record.copy(status = ApproveStatus.EXPIRED.name, grantToken = null)
    return saveChallenge(updated, 30).then(pushResult(updated)).thenReturn(updated)
  }

  private fun pushChallenge(record: ChallengeRecord): Mono<Unit> {
    return sender.send(
      DomainServerEvent(
        type = DomainServerEventType.APPROVE_CHALLENGE.type,
        userId = record.userId,
        payload = toView(record),
        excludeDeviceIds = listOf(record.initiatorDeviceId),
        correlationId = record.challengeId,
      )
    ).doOnSuccess {
      log.info("Pushed approve.challenge challengeId={} exclude={}", record.challengeId, record.initiatorDeviceId)
    }
  }

  private fun pushResult(record: ChallengeRecord): Mono<Unit> {
    val toInitiator = sender.send(
      DomainServerEvent(
        type = DomainServerEventType.APPROVE_RESULT.type,
        userId = record.userId,
        payload = ApproveResultView(record.challengeId, record.status, record.grantToken, record.decidedByDeviceId),
        targetDeviceIds = listOf(record.initiatorDeviceId),
        correlationId = record.challengeId,
      )
    )
    val toDecider = if (record.decidedByDeviceId != null) {
      sender.send(
        DomainServerEvent(
          type = DomainServerEventType.APPROVE_RESULT.type,
          userId = record.userId,
          payload = ApproveResultView(record.challengeId, record.status, null, record.decidedByDeviceId),
          targetDeviceIds = listOf(record.decidedByDeviceId),
          correlationId = record.challengeId,
        )
      )
    } else {
      Mono.just(Unit)
    }
    return toInitiator.then(toDecider)
  }

  private fun storeGrantIfNeeded(record: ChallengeRecord, ttlSeconds: Long): Mono<Boolean> {
    val token = record.grantToken ?: return Mono.just(false)
    val body = mapper.writeValueAsString(GrantRecord(record.userId, record.actionType, record.challengeId))
    return redis.opsForValue().set(grantKey(token), body, Duration.ofSeconds(ttlSeconds.coerceAtLeast(30)))
  }

  private fun saveChallenge(record: ChallengeRecord, ttlSeconds: Long): Mono<Boolean> {
    val json = mapper.writeValueAsString(record)
    return redis.opsForValue().set(challengeKey(record.challengeId), json, Duration.ofSeconds(ttlSeconds.coerceAtLeast(5)))
  }

  private fun getChallenge(challengeId: String): Mono<ChallengeRecord> {
    return redis.opsForValue().get(challengeKey(challengeId))
      .switchIfEmpty(Mono.error(ResponseStatusException(HttpStatus.NOT_FOUND, "challenge not found")))
      .map { mapper.readValue<ChallengeRecord>(it) }
  }

  private fun toView(record: ChallengeRecord) = ApproveChallengeView(
    challengeId = record.challengeId,
    userId = record.userId,
    actionType = record.actionType,
    summary = record.summary,
    initiatorDeviceId = record.initiatorDeviceId,
    status = record.status,
    expiresAtEpochMs = record.expiresAtEpochMs,
    requirePin = record.requirePin,
  )

  private fun challengeKey(id: String) = "ddr:approve:challenge:$id"
  private fun grantKey(token: String) = "ddr:approve:grant:$token"
  private fun idempotencyKey(userId: Long, key: String) = "ddr:approve:idem:$userId:$key"

  private data class GrantRecord(
    val userId: Long,
    val actionType: String,
    val challengeId: String,
  )
}
