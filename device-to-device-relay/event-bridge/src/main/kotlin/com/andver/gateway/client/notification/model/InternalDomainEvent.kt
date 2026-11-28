package com.andver.gateway.client.notification.model

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

@JsonIgnoreProperties(ignoreUnknown = true)
data class InternalDomainEvent(
  val type: String,
  val userId: Long,
  val deviceId: String? = null,
  val payload: Map<String, Any?>? = null,
  val targetDeviceIds: List<String>? = null,
  val excludeDeviceIds: List<String>? = null,
  val correlationId: String? = null,
)
