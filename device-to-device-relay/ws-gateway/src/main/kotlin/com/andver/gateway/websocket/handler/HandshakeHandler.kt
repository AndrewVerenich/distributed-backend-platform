package com.andver.gateway.websocket.handler

import com.andver.gateway.websocket.service.AuthorizationService
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.netty.handler.codec.http.HttpResponseStatus
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import org.springframework.core.io.buffer.NettyDataBufferFactory
import org.springframework.http.server.reactive.ServerHttpResponseDecorator
import org.springframework.stereotype.Component
import org.springframework.web.reactive.socket.HandshakeInfo
import org.springframework.web.reactive.socket.WebSocketHandler
import org.springframework.web.reactive.socket.adapter.NettyWebSocketSessionSupport
import org.springframework.web.reactive.socket.adapter.ReactorNettyWebSocketSession
import org.springframework.web.reactive.socket.server.RequestUpgradeStrategy
import org.springframework.web.server.ServerWebExchange
import reactor.core.publisher.Mono
import reactor.netty.http.server.HttpServerResponse
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.function.Supplier

private const val TOKEN_PARAM = "token"
private const val DEVICE_ID_PARAM = "deviceId"
private const val DEVICE_NAME_PARAM = "deviceName"
private const val AUTHORIZATION_HEADER = "Authorization"
private const val DEVICE_ID_HEADER = "X-Device-Id"
private const val DEVICE_NAME_HEADER = "X-Device-Name"
private const val BEARER_PREFIX = "Bearer "
const val USER_ID = "userId"
const val DEVICE_ID = "deviceId"
const val DEVICE_NAME = "deviceName"

@Component
class HandshakeHandler(
  private val authorizationService: AuthorizationService,
  meterRegistry: MeterRegistry,
) : RequestUpgradeStrategy {
  private final val connectionsCount = AtomicLong()

  init {
    Gauge.builder("websocket.connections.total", connectionsCount::get).register(meterRegistry)
  }

  override fun upgrade(
    exchange: ServerWebExchange,
    webSocketHandler: WebSocketHandler,
    subProtocol: String?,
    handshakeInfoFactory: Supplier<HandshakeInfo>
  ): Mono<Void> {
    val response = exchange.response
    val reactorResponse: HttpServerResponse = ServerHttpResponseDecorator.getNativeResponse(response)
    val handshakeInfo = handshakeInfoFactory.get()

    val token = extractToken(exchange)
    val userId = authorizationService.provideUserId(token)
    val deviceId = extractDeviceId(exchange)
    val deviceName = extractDeviceName(exchange)

    return response.setComplete()
      .then(
        Mono.defer {
          if (userId != null) {
            reactorResponse.sendWebsocket { income, out ->
              ReactorNettyWebSocketSession(
                income,
                out,
                handshakeInfo,
                response.bufferFactory() as NettyDataBufferFactory,
                NettyWebSocketSessionSupport.DEFAULT_FRAME_MAX_SIZE
              ).let { session ->
                log.info("Connection established for userId={} deviceId={}", userId, deviceId)
                connectionsCount.incrementAndGet()
                session.attributes[USER_ID] = userId
                session.attributes[DEVICE_ID] = deviceId
                session.attributes[DEVICE_NAME] = deviceName
                webSocketHandler.handle(session)
                  .doFinally {
                    connectionsCount.decrementAndGet()
                    log.info("Connection closed for userId={} deviceId={}", userId, deviceId)
                  }
              }
            }
          } else {
            log.warn("Unauthorized request - invalid or missing token")
            reactorResponse.status(HttpResponseStatus.UNAUTHORIZED).then()
          }
        }
      )
  }

  private fun extractToken(exchange: ServerWebExchange): String? {
    val authHeader = exchange.request.headers.getFirst(AUTHORIZATION_HEADER)
    if (authHeader != null && authHeader.startsWith(BEARER_PREFIX, ignoreCase = true)) {
      return authHeader.substring(BEARER_PREFIX.length).trim()
    }
    return exchange.request.queryParams.getFirst(TOKEN_PARAM)
  }

  private fun extractDeviceId(exchange: ServerWebExchange): String {
    return exchange.request.headers.getFirst(DEVICE_ID_HEADER)
      ?: exchange.request.queryParams.getFirst(DEVICE_ID_PARAM)
      ?: UUID.randomUUID().toString()
  }

  private fun extractDeviceName(exchange: ServerWebExchange): String? {
    return exchange.request.headers.getFirst(DEVICE_NAME_HEADER)
      ?: exchange.request.queryParams.getFirst(DEVICE_NAME_PARAM)
  }

  private companion object {
    private val log: Logger = LogManager.getLogger()
  }
}
