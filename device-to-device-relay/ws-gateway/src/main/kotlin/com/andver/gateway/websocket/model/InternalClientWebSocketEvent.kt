package com.andver.gateway.websocket.model

data class InternalClientWebSocketEvent(
  val target: String,
  val type: String,
  var userId: Long? = null,
  var deviceId: String? = null,
  val payload: Map<String, Any?>? = null,
  val correlationId: String? = null,
)
