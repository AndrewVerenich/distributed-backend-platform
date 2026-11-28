package com.andver.client.notification.model.server

const val DOMAIN_SERVER_EVENT_TOPIC = "domain.server.event"

data class DomainServerEvent<T>(
  val type: String,
  val userId: Long,
  val payload: T? = null,
  val targetDeviceIds: List<String>? = null,
  val excludeDeviceIds: List<String>? = null,
  val correlationId: String? = null,
)
