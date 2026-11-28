package com.andver.gateway.websocket.service

import org.apache.logging.log4j.LogManager
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono
import java.time.Duration
import java.time.Instant

interface DevicePresenceService {
  fun register(userId: Long, deviceId: String, deviceName: String?): Mono<Void>
  fun heartbeat(userId: Long, deviceId: String): Mono<Void>
  fun unregister(userId: Long, deviceId: String): Mono<Void>
}

@Service
class RedisDevicePresenceService(
  private val redis: ReactiveStringRedisTemplate,
  @Value("\${device.presence.prefix:ddr:presence}") private val presencePrefix: String,
  @Value("\${device.presence.ttl-seconds:90}") private val ttlSeconds: Long,
) : DevicePresenceService {

  override fun register(userId: Long, deviceId: String, deviceName: String?): Mono<Void> {
    val key = key(userId)
    val now = Instant.now().toString()
    val meta = listOfNotNull(
      "lastSeen" to now,
      "connectedAt" to now,
      deviceName?.let { "name" to it },
    ).toMap()
    return redis.opsForHash<String, String>().putAll(key, meta.mapKeys { "${deviceId}:${it.key}" })
      .then(redis.expire(key, Duration.ofSeconds(ttlSeconds * 2)))
      .doOnSuccess { log.info("Presence register userId={} deviceId={}", userId, deviceId) }
      .then()
  }

  override fun heartbeat(userId: Long, deviceId: String): Mono<Void> {
    val key = key(userId)
    return redis.opsForHash<String, String>().put(key, "$deviceId:lastSeen", Instant.now().toString())
      .then(redis.expire(key, Duration.ofSeconds(ttlSeconds * 2)))
      .then()
  }

  override fun unregister(userId: Long, deviceId: String): Mono<Void> {
    val key = key(userId)
    return redis.opsForHash<String, String>().remove(
      key,
      "$deviceId:lastSeen",
      "$deviceId:connectedAt",
      "$deviceId:name",
    )
      .doOnSuccess { log.info("Presence unregister userId={} deviceId={}", userId, deviceId) }
      .then()
  }

  private fun key(userId: Long) = "$presencePrefix:$userId"

  private companion object {
    private val log = LogManager.getLogger()
  }
}
