package com.andver.client.notification.model.server

enum class DomainServerEventType(val type: String) {
  APPROVE_CHALLENGE("approve.challenge"),
  APPROVE_RESULT("approve.result"),
  COMPANION_COMMAND("companion.command"),
  DEVICE_PRESENCE("device.presence"),
  ;
}
