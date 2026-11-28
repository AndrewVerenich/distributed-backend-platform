package com.andver.ddr.relay.web

import com.andver.ddr.relay.approve.ApproveService
import com.andver.ddr.relay.companion.CompanionService
import com.andver.ddr.relay.model.ApproveDecisionRequest
import com.andver.ddr.relay.model.CompanionCommandRequest
import com.andver.ddr.relay.model.CompanionDeclareRequest
import com.andver.ddr.relay.model.CompleteActionRequest
import com.andver.ddr.relay.model.CreateApproveRequest
import com.andver.ddr.relay.presence.PresenceReader
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api")
class RelayController(
  private val approveService: ApproveService,
  private val companionService: CompanionService,
  private val presenceReader: PresenceReader,
) {

  @GetMapping("/devices/{userId}")
  fun devices(@PathVariable userId: Long) = presenceReader.listOnlineDevices(userId)

  @PostMapping("/approve/challenges")
  @ResponseStatus(HttpStatus.ACCEPTED)
  fun createChallenge(@RequestBody request: CreateApproveRequest) = approveService.create(request)

  @GetMapping("/approve/challenges/{challengeId}")
  fun getChallenge(@PathVariable challengeId: String) = approveService.get(challengeId)

  @PostMapping("/approve/challenges/{challengeId}/decision")
  fun decide(
    @PathVariable challengeId: String,
    @RequestBody request: ApproveDecisionRequest,
  ) = approveService.decide(challengeId, request.deviceId, request.decision, request.pin)

  @PostMapping("/approve/complete")
  fun complete(@RequestBody request: CompleteActionRequest) =
    approveService.complete(request.userId, request.grantToken, request.actionType)

  @PostMapping("/companion/declare")
  fun declare(@RequestBody request: CompanionDeclareRequest) = companionService.declare(request)

  @PostMapping("/companion/command")
  fun command(@RequestBody request: CompanionCommandRequest) = companionService.command(request)

  @GetMapping("/companion/sessions/{userId}/{sessionId}")
  fun session(@PathVariable userId: Long, @PathVariable sessionId: String) =
    companionService.get(userId, sessionId)
}
