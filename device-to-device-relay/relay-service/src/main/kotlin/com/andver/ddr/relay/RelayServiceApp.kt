package com.andver.ddr.relay

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class RelayServiceApp

fun main(args: Array<String>) {
  runApplication<RelayServiceApp>(*args)
}
