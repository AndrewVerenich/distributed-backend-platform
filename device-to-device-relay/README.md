# device-to-device-relay

## Проблема

Один аккаунт часто открыт на нескольких устройствах одновременно. Sensitive action нельзя безопасно завершить только тем, что «на этом экране есть сессия», а companion-UX (пульт + экран) требует адресно слать сигналы **на другое устройство**, а не в общий broadcast пользователя.

Типичные ограничения простого user-канала:

- нет `deviceId` / presence — неизвестно, кто онлайн;
- уведомление уходит всем сессиям userId, включая инициатора;
- нет request/response с TTL и one-shot grant для step-up;
- нет единого Envelope для разных interaction patterns.

## Решение

**device-to-device-relay** — self-contained стек real-time доставки + fabric маршрутизации между устройствами одного `userId`:

1. **ws-gateway** — WebSocket + JWT, `deviceId` на handshake, presence в Redis, фильтр `targetDeviceIds` / `excludeDeviceIds`
2. **event-bridge** — Kafka ↔ Redis Pub/Sub bridge
3. **relay-service** — two-factor approve + companion remote поверх одного протокола событий
4. **demo UI** — две панели Device A / Device B в одной странице

```mermaid
flowchart LR
  A[Device A] -->|WS + deviceId| GW[ws-gateway]
  B[Device B] -->|WS + deviceId| GW
  GW --> Kafka[(Kafka)]
  Kafka --> Bridge[event-bridge]
  Bridge --> Redis[(Redis Pub/Sub + presence + grants)]
  Redis --> GW
  Relay[relay-service] --> Kafka
  Relay --> Redis
  A -->|REST approve/companion| Relay
  B -->|REST approve/companion| Relay
```

## Демо 1 — Two-factor approve

Device A инициирует sensitive action и шлёт на Device B запрос на подтверждение (out-of-band второй фактор: possession + presence).

```text
A: POST /api/approve/challenges
server → B: approve.challenge (exclude initiator)
B: Approve / Deny (+ optional PIN)
server → A: approve.result + opaque grantToken
A: POST /api/approve/complete { grantToken }  → GETDEL grant
```

Инварианты:

- approve только с **другого** `deviceId`;
- нет других online devices → `NO_DEVICE_AVAILABLE`;
- grant одноразовый (`GETDEL`);
- повторный decision не откатывает статус.

## Демо 2 — Companion remote

Тот же relay, pattern SIGNAL:

- Device A = `VIEWER`, Device B = `REMOTE`
- `declare` роли → `command` NEXT/PREV уходит только на viewer

## Модули

| Модуль | Роль |
|--------|------|
| `ws-event-model` | client/server event DTO |
| `ws-gateway` | WebSocket gateway, presence, device filter |
| `event-bridge` | Kafka → Redis / client topic fan-out |
| `event-sender-starter` | publish `domain.server.event` |
| `event-consumer-starter` | consume typed client topics |
| `relay-model` | approve / companion API models |
| `relay-service` | orchestration + demo UI |

## Redis

| Key | Назначение |
|-----|------------|
| `ddr:presence:{userId}` | online devices (hash field `deviceId:*`) |
| `ddr:approve:challenge:{id}` | pending challenge + TTL |
| `ddr:approve:grant:{token}` | one-shot grant |
| `ddr:approve:idem:{userId}:{key}` | idempotent create |
| `ddr:companion:{userId}:{sessionId}` | viewer/remote roles |
| `USER_SUBSCRIPTION:{userId}` | Pub/Sub fan-out to gateway sessions |

## Запуск

```bash
cd device-to-device-relay
../gradlew :device-to-device-relay:ws-gateway:bootJar \
  :device-to-device-relay:event-bridge:bootJar \
  :device-to-device-relay:relay-service:bootJar
docker compose up --build
```

Сервисы:

| URL | Что |
|-----|-----|
| http://localhost:8888 | demo UI + REST через nginx |
| `ws://localhost:8888/channels` | WebSocket |
| http://localhost:8090 | relay-service напрямую |

Дождаться healthy у `ws-gateway` / поднятия Kafka+Redis (`docker compose ps`).

---

## Ручное демо в Postman (две WS-сессии)

Ревьюеру нужны **два WebSocket-запроса** (Device A и Device B) + обычные HTTP.
Оба устройства — один `userId=123`, разные `deviceId`.

### Demo JWT

```text
eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJ1c2VySWQiOjEyMywic3ViIjoiMTIzIiwiaWF0IjoxNzk1ODkzMDQyLCJleHAiOjE5NTM1NzMwNDJ9.hnDqLJje1IhzH0SnxSl1i9JaV8dKoHjMMz6o9SlG4AE
```

`userId=123`, подпись HS256, secret из `ws-gateway` → `jwt.secret-key`.

### 1. Подключить Device A и Device B

В Postman: **New → WebSocket Request** (два раза, две вкладки).

**Device A**

```text
ws://localhost:8888/channels?token=<JWT>&deviceId=device-a&deviceName=Desktop
```

**Device B**

```text
ws://localhost:8888/channels?token=<JWT>&deviceId=device-b&deviceName=Phone
```

На обеих вкладках нажать **Connect**. Статус должен стать Connected.

Опционально сразу после коннекта (keep-alive / presence heartbeat) с каждой вкладки:

```json
{"target":"SYSTEM","type":"PING","payload":{}}
```

Проверить presence:

```bash
curl -s http://localhost:8888/api/devices/123 | jq
```

Ожидание: в списке есть `device-a` и `device-b`. Если второго устройства нет — approve вернёт `NO_DEVICE_AVAILABLE`.

---

### 2. Demo — Two-factor approve

Держать обе WS-вкладки открытыми и смотреть **Messages**.

#### 2.1 Device A создаёт challenge (HTTP)

```bash
curl -s -X POST http://localhost:8888/api/approve/challenges \
  -H 'Content-Type: application/json' \
  -d '{
    "userId": 123,
    "initiatorDeviceId": "device-a",
    "actionType": "PAYMENT",
    "summary": "Pay 100.00 USD to Merchant X",
    "ttlSeconds": 60,
    "requirePin": true,
    "idempotencyKey": "demo-pay-1"
  }' | jq
```

Ответ `202`-логика (тело challenge):

```json
{
  "challengeId": "<CHALLENGE_ID>",
  "status": "PENDING",
  "requirePin": true,
  ...
}
```

#### 2.2 Что увидеть в Postman WS

| Вкладка | Ожидание |
|---------|----------|
| **Device B** | входящее `approve.challenge` с `summary`, `challengeId`, `requirePin` |
| **Device A** | **тишина** — initiator в `excludeDeviceIds` |

Пример сообщения на B:

```json
{
  "type": "approve.challenge",
  "userId": 123,
  "excludeDeviceIds": ["device-a"],
  "correlationId": "<CHALLENGE_ID>",
  "payload": {
    "challengeId": "<CHALLENGE_ID>",
    "actionType": "PAYMENT",
    "summary": "Pay 100.00 USD to Merchant X",
    "initiatorDeviceId": "device-a",
    "status": "PENDING",
    "requirePin": true
  }
}
```

#### 2.3 Device B подтверждает (HTTP)

Подставить `<CHALLENGE_ID>` из шага 2.1 / WS:

```bash
curl -s -X POST http://localhost:8888/api/approve/challenges/<CHALLENGE_ID>/decision \
  -H 'Content-Type: application/json' \
  -d '{
    "deviceId": "device-b",
    "decision": "APPROVED",
    "pin": "1234"
  }' | jq
```

PIN демо: `1234`. Неверный PIN → `401`. Decision с `device-a` (initiator) → `403`.

Альтернатива через WS с вкладки **Device B** (тот же эффект):

```json
{
  "target": "DOMAIN",
  "type": "approve.decision",
  "payload": {
    "challengeId": "<CHALLENGE_ID>",
    "decision": "APPROVED",
    "pin": "1234"
  }
}
```

#### 2.4 Результат на WS

| Вкладка | Ожидание |
|---------|----------|
| **Device A** | `approve.result` со `status=APPROVED` и **`grantToken`** |
| **Device B** | `approve.result` со `status=APPROVED` (без grant / ack) |

Скопировать `grantToken` из сообщения на A.

#### 2.5 Device A завершает sensitive action

```bash
curl -s -X POST http://localhost:8888/api/approve/complete \
  -H 'Content-Type: application/json' \
  -d '{
    "userId": 123,
    "grantToken": "<GRANT_TOKEN>",
    "actionType": "PAYMENT"
  }' | jq
```

Ожидание: `COMPLETED`. Повтор того же grant → `403` (one-shot `GETDEL`).

#### 2.6 Deny (опционально)

Новый challenge, затем:

```bash
curl -s -X POST http://localhost:8888/api/approve/challenges/<CHALLENGE_ID>/decision \
  -H 'Content-Type: application/json' \
  -d '{"deviceId":"device-b","decision":"DENIED"}' | jq
```

На A придёт `approve.result` со `status=DENIED`, grant не выдаётся.

---

### 3. Demo — Companion remote

Обе WS всё ещё Connected. Device A = viewer, Device B = remote.

#### 3.1 Объявить роли

```bash
curl -s -X POST http://localhost:8888/api/companion/declare \
  -H 'Content-Type: application/json' \
  -d '{
    "userId": 123,
    "deviceId": "device-a",
    "sessionId": "demo-session",
    "role": "VIEWER",
    "deviceName": "Desktop"
  }' | jq

curl -s -X POST http://localhost:8888/api/companion/declare \
  -H 'Content-Type: application/json' \
  -d '{
    "userId": 123,
    "deviceId": "device-b",
    "sessionId": "demo-session",
    "role": "REMOTE",
    "deviceName": "Phone"
  }' | jq
```

Или с WS-вкладок (`companion.declare`):

Device A:

```json
{
  "target": "DOMAIN",
  "type": "companion.declare",
  "payload": {
    "sessionId": "demo-session",
    "role": "VIEWER",
    "deviceName": "Desktop"
  }
}
```

Device B:

```json
{
  "target": "DOMAIN",
  "type": "companion.declare",
  "payload": {
    "sessionId": "demo-session",
    "role": "REMOTE",
    "deviceName": "Phone"
  }
}
```

#### 3.2 Remote шлёт команду

HTTP от имени B:

```bash
curl -s -X POST http://localhost:8888/api/companion/command \
  -H 'Content-Type: application/json' \
  -d '{
    "userId": 123,
    "deviceId": "device-b",
    "sessionId": "demo-session",
    "command": "NEXT"
  }' | jq
```

Или WS с вкладки **Device B**:

```json
{
  "target": "DOMAIN",
  "type": "companion.command",
  "payload": {
    "sessionId": "demo-session",
    "command": "NEXT"
  }
}
```

Другие команды: `PREV`, `SELECT` (+ `"value": "2"`).

#### 3.3 Что увидеть в Postman WS

| Вкладка | Ожидание |
|---------|----------|
| **Device A (viewer)** | входящее `companion.command` с `NEXT` / `PREV` |
| **Device B (remote)** | **тишина** — `targetDeviceIds` = только viewer |

Пример на A:

```json
{
  "type": "companion.command",
  "userId": 123,
  "targetDeviceIds": ["device-a"],
  "payload": {
    "sessionId": "demo-session",
    "command": "NEXT",
    "fromDeviceId": "device-b"
  }
}
```

Проверка сессии:

```bash
curl -s http://localhost:8888/api/companion/sessions/123/demo-session | jq
```

---

### 4. Быстрый UI-путь (без Postman)

http://localhost:8888 — две панели Device A / B на одной странице:

1. **Connect WS** на обеих
2. Approve: A → Request → B → Approve (PIN `1234`) → A → Complete with grant
3. Companion: A Declare VIEWER, B Declare REMOTE → B Next/Prev

---

## API cheat-sheet

```bash
# presence
curl -s http://localhost:8888/api/devices/123 | jq

# approve create / decide / complete — см. шаги выше

# companion
curl -s http://localhost:8888/api/companion/sessions/123/demo-session | jq
```

## Стек

- Kotlin / Java 21
- Spring Boot 3 (WebFlux)
- Kafka + Redis
- nginx edge
- Micrometer
