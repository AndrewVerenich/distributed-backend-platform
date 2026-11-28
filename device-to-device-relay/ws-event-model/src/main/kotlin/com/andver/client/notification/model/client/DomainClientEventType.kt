package com.andver.client.notification.model.client

import com.andver.client.notification.model.client.payload.ApproveDecisionPayload
import com.andver.client.notification.model.client.payload.CompanionCommandPayload
import com.andver.client.notification.model.client.payload.CompanionDeclarePayload

enum class DomainClientEventType(val payloadClazz: Class<out Any>? = null, val topic: String) {
  APPROVE_DECISION(ApproveDecisionPayload::class.java, "approve.decision"),
  COMPANION_COMMAND(CompanionCommandPayload::class.java, "companion.command"),
  COMPANION_DECLARE(CompanionDeclarePayload::class.java, "companion.declare"),
  ;

  companion object {
    fun fromString(name: String): DomainClientEventType? {
      return DomainClientEventType.entries.firstOrNull { it.name == name }
    }

    fun fromTopic(topic: String): DomainClientEventType? {
      return DomainClientEventType.entries.firstOrNull { it.topic == topic }
    }
  }
}
