package com.andver.gateway.websocket.model

/**
 * Shape of messages published to Redis USER_SUBSCRIPTION:{userId}.
 * Used by the gateway to apply device targeting before writing to a session.
 */
data class OutboundServerEvent(
  val type: String? = null,
  val userId: Long? = null,
  val payload: Any? = null,
  val targetDeviceIds: List<String>? = null,
  val excludeDeviceIds: List<String>? = null,
  val correlationId: String? = null,
)
