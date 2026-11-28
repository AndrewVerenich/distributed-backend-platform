package com.andver.ddr.relay.model

data class CreateApproveRequest(
  val userId: Long,
  val initiatorDeviceId: String,
  val actionType: String,
  val summary: String,
  val ttlSeconds: Long = 60,
  val requirePin: Boolean = false,
  val idempotencyKey: String? = null,
)

data class ApproveChallengeView(
  val challengeId: String,
  val userId: Long,
  val actionType: String,
  val summary: String,
  val initiatorDeviceId: String,
  val status: String,
  val expiresAtEpochMs: Long,
  val requirePin: Boolean,
)

data class ApproveDecisionRequest(
  val deviceId: String,
  val decision: String,
  val pin: String? = null,
)

data class ApproveResultView(
  val challengeId: String,
  val status: String,
  val grantToken: String? = null,
  val decidedByDeviceId: String? = null,
)

data class CompleteActionRequest(
  val userId: Long,
  val grantToken: String,
  val actionType: String,
)

data class CompleteActionResponse(
  val status: String,
  val actionType: String,
  val message: String,
)
