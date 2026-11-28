package com.andver.ddr.relay.model

data class CompanionDeclareRequest(
  val userId: Long,
  val deviceId: String,
  val sessionId: String,
  val role: String,
  val deviceName: String? = null,
)

data class CompanionSessionView(
  val sessionId: String,
  val userId: Long,
  val viewerDeviceId: String?,
  val remoteDeviceId: String?,
)

data class CompanionCommandRequest(
  val userId: Long,
  val deviceId: String,
  val sessionId: String,
  val command: String,
  val value: String? = null,
)

data class DevicePresenceView(
  val deviceId: String,
  val name: String?,
  val lastSeen: String?,
  val connectedAt: String?,
)
