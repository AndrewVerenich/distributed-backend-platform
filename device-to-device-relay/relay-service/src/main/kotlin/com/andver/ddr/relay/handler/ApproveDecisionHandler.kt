package com.andver.ddr.relay.handler

import com.andver.client.notification.handler.AbstractClientNotificationEventHandler
import com.andver.client.notification.model.client.payload.ApproveDecisionPayload
import com.andver.ddr.relay.approve.ApproveService
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

@Component
class ApproveDecisionHandler(
  private val approveService: ApproveService,
) : AbstractClientNotificationEventHandler<ApproveDecisionPayload>() {
  override val eventType: String = "approve.decision"
  override val payloadType = ApproveDecisionPayload::class.java

  override fun handle(userId: Long, deviceId: String?, payload: ApproveDecisionPayload?): Mono<Unit> {
    if (payload == null || deviceId.isNullOrBlank()) {
      log.warn("Ignore approve.decision: missing payload or deviceId")
      return Mono.empty()
    }
    return approveService.decide(payload.challengeId, deviceId, payload.decision, payload.pin)
      .thenReturn(Unit)
  }
}
