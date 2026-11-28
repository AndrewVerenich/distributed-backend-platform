package com.andver.client.notification.model.client.payload

data class ApproveDecisionPayload(
  val challengeId: String,
  val decision: String,
  val pin: String? = null,
)
