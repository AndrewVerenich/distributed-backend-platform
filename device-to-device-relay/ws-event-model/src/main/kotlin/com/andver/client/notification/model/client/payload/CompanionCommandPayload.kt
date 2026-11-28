package com.andver.client.notification.model.client.payload

data class CompanionCommandPayload(
  val sessionId: String,
  val command: String,
  val value: String? = null,
)
