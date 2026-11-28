plugins {
  kotlin("jvm")
  kotlin("plugin.spring")
  id("org.springframework.boot")
  id("io.spring.dependency-management")
}

java {
  sourceCompatibility = JavaVersion.VERSION_21
}

repositories {
  mavenCentral()
}

dependencies {
  implementation(project(":device-to-device-relay:relay-model"))
  implementation(project(":device-to-device-relay:ws-event-model"))
  implementation(project(":device-to-device-relay:event-sender-starter"))
  implementation(project(":device-to-device-relay:event-consumer-starter"))

  implementation("org.springframework.boot:spring-boot-starter-webflux")
  implementation("org.springframework.boot:spring-boot-starter-actuator")
  implementation("org.springframework.boot:spring-boot-starter-data-redis-reactive")
  implementation("org.springframework.kafka:spring-kafka")
  implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
  implementation("io.micrometer:micrometer-core")
  runtimeOnly("io.micrometer:micrometer-registry-prometheus")
}
