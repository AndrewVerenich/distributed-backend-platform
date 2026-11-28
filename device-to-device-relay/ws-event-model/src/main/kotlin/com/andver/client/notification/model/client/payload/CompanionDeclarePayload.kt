package com.andver.client.notification.model.client.payload

data class CompanionDeclarePayload(
  val sessionId: String,
  val role: String,
  val deviceName: String? = null,
)
