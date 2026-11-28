package com.andver.ddr.relay.presence

import com.andver.ddr.relay.model.DevicePresenceView
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono
import java.time.Duration
import java.time.Instant

@Component
class PresenceReader(
  private val redis: ReactiveStringRedisTemplate,
  @Value("\${device.presence.prefix:ddr:presence}") private val presencePrefix: String,
  @Value("\${device.presence.stale-after-seconds:90}") private val staleAfterSeconds: Long,
) {
  fun listOnlineDevices(userId: Long): Mono<List<DevicePresenceView>> {
    val key = "$presencePrefix:$userId"
    return redis.opsForHash<String, String>().entries(key)
      .collectList()
      .map { entries ->
        val byDevice = linkedMapOf<String, MutableMap<String, String>>()
        entries.forEach { (field, value) ->
          val parts = field.split(":", limit = 2)
          if (parts.size == 2) {
            byDevice.getOrPut(parts[0]) { mutableMapOf() }[parts[1]] = value
          }
        }
        val cutoff = Instant.now().minus(Duration.ofSeconds(staleAfterSeconds))
        byDevice.mapNotNull { (deviceId, meta) ->
          val lastSeen = meta["lastSeen"]?.let { runCatching { Instant.parse(it) }.getOrNull() }
          if (lastSeen == null || lastSeen.isBefore(cutoff)) {
            null
          } else {
            DevicePresenceView(
              deviceId = deviceId,
              name = meta["name"],
              lastSeen = meta["lastSeen"],
              connectedAt = meta["connectedAt"],
            )
          }
        }
      }
  }
}
