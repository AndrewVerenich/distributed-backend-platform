# circuit-breaker

## Проблема

Сервис вызывает несколько downstream по HTTP — например, payment на checkout и catalog на browse. Пока зависимости отвечают быстро, исходящие вызовы дешёвые. Как только одна из них начинает отдавать 5xx или отвечать с latency в секунды, наивный клиент продолжает слать запросы в полном объёме. Дальше типичны четыре эффекта.

**Каскад на себя через connection pool.** В WebFlux узкий ресурс исходящих вызовов — не пул потоков, а connection pool: слот занят, пока ответ не получен. Checkout на медленном payment занимает все свободные соединения. Browse к здоровому catalog встаёт в pending acquire и наследует ту же latency, хотя catalog отвечает за миллисекунды. Одна больная зависимость деградирует соседние сценарии через общий ресурс клиента.

**Добивание уже деградировавшей зависимости.** Пока payment не справляется, клиент продолжает слать в него полный RPS. Очередь на стороне зависимости растёт, latency растёт ещё сильнее. В момент, когда нагрузку нужно снизить, она не снижается. Fail-fast на исходящем пути уменьшает давление на downstream и ускоряет восстановление.

**Медленный успешный ответ.** HTTP 200 за 3s формально не ошибка, но по эффекту близок к таймауту: слот пула занят, in-flight растёт, соседние ручки ждут. Если breaker учитывает только коды ответа и исключения, такой режим не откроет цепь. Нужен отдельный критерий slow-call: длительность выше порога — тоже failure для автомата.

**Отсутствие изоляции между командами.** Общий breaker или общий пул на весь хост связывает судьбу зависимостей. Open на payment перестаёт пускать и catalog, хотя catalog здоров. Решение об открытии цепи должно приниматься per-command, а пулы — не делиться между независимыми исходящими путями.

Нужен автомат на исходящем вызове: после порога ошибок или slow-call — локальный fail-fast без похода вниз; после паузы — ограниченный пробный трафик; изоляция по команде, чтобы деградация одной зависимости не топила соседнюю.

## Решение

**circuit-breaker-starter** — count-based circuit breaker на WebClient. Автомат реализован явно: sliding window последних вызовов, пороги failure rate и slow-call rate, состояния Closed / Open / Half-open, бюджет проб в half-open. Переходы и пороги видны в коде и в метриках.

Путь одного запроса:

1. Перед exchange — `tryAcquire` у breaker'а команды.
2. Open (или half-open без свободного бюджета) → сразу 503, downstream не вызывается, слот пула не занимается.
3. Иначе — exchange; по HTTP-статусу / ошибке сети / длительности пишется исход в окно.
4. При `calls >= minimum` и (failure rate **или** slow-call rate ≥ порога) → Open. Через `waitDuration` следующий acquire переводит в Half-open и выпускает до N проб. Порог по результатам проб: ниже — Closed и сброс окна, иначе — снова Open.

Демо сравнивает два клиента на одной зависимости (`payment` + `catalog`, режим latencies/ошибок переключается через `POST /control`):

| Клиент | Устройство | При slow payment |
|---|---|---|
| `demo-client-dumb` | один connection pool на payment и catalog, без breaker | checkout удерживает слоты; browse к живому catalog деградирует |
| `demo-client-guarded` | отдельный пул и отдельный breaker на команду | после Open checkout → 503 за миллисекунды; browse остаётся быстрым |

```mermaid
flowchart LR
  gatling[Gatling] --> dumb[demo-client-dumb :8101]
  gatling --> guarded[demo-client-guarded :8102]
  dumb --> poolShared[shared pool max 4]
  poolShared --> dep[demo-dependency :8100]
  guarded --> poolPay[payment pool]
  guarded --> poolCat[catalog pool]
  poolPay --> cbPay[breaker payment]
  poolCat --> cbCat[breaker catalog]
  cbPay --> dep
  cbCat --> dep
  guarded --> prom[Prometheus / Grafana]
  dumb --> prom
```

На одном и том же slow payment слева виден каскад через общий пул, справа — fail-fast на больной команде и изолированный здоровый путь. На Grafana: browse p99 dumb vs guarded, state breaker'а payment, reject / slow-call rate, pending acquire.

## Автомат

```
Closed → (failure rate OR slow-call rate ≥ threshold, calls ≥ min) → Open
Open   → (fail-fast 503) → через waitDuration → Half-open
Half-open → N проб: ниже порогов → Closed (окно сброшено)
          → иначе → Open (waitDuration заново)
```

| Параметр | Значение | Назначение |
|---|---|---|
| `slidingWindowSize` | 10 | размер count-based окна |
| `minimumNumberOfCalls` | 5 | минимум выборок до решения об Open |
| `failureRateThreshold` | 50% | порог доли failures |
| `slowCallRateThreshold` | 50% | порог доли slow-call |
| `slowCallDuration` | 2s | порог длительности slow-call |
| `waitDurationInOpenState` | 5s | пауза Open → Half-open |
| `permittedNumberOfCallsInHalfOpenState` | 3 | бюджет проб в Half-open |

Исходы в окне:

- **failure** — HTTP ≥ 500, таймаут, ошибка соединения. 4xx не failure: зависимость ответила.
- **slow** — длительность ≥ `slowCallDuration`, в том числе при 200 и 4xx. Один вызов может быть и failure, и slow.
- **rejected** — Open или half-open без свободного бюджета; exchange не выполняется.

Изоляция — по имени команды (`payment`, `catalog`) на атрибуте WebClient-запроса, не по хосту. Payment может быть Open при Closed у catalog.

Состояние локальное на процесс: N реплик = N автоматов и N бюджетов проб. В демо — по одному инстансу клиента.

## Модули

- `circuit-breaker-starter` — автомат, registry, `WebClientCircuitBreakerFilter`, Micrometer, Spring Boot autoconfig.
- `demo-dependency` — `/payment`, `/catalog`, `POST /control` (режимы `OK` / `ERROR` / `SLOW`).
- `demo-client-dumb` — общий пул, без breaker.
- `demo-client-guarded` — два пула, два breaker'а, Open → 503.
- `scripts/gatling` — cascade / isolated / side-by-side / error-trip.
- Prometheus + Grafana dashboard.

## Быстрый старт

```bash
# 1. Собрать jar'ы
./gradlew :circuit-breaker:demo-dependency:bootJar \
  :circuit-breaker:demo-client-dumb:bootJar \
  :circuit-breaker:demo-client-guarded:bootJar

# 2. Поднять стек
cd circuit-breaker && docker compose up --build -d

# 3. Grafana: http://localhost:3004  (admin / admin)
#    Dashboard: Circuit Breaker
#    Prometheus: http://localhost:9096

# 4. Нагрузка side-by-side (slow payment, оба клиента)
./gradlew :circuit-breaker:scripts:gatling:gatlingRun \
  --simulation=com.andver.circuitbreaker.gatling.SideBySideSimulation \
  --non-interactive
```

Ручное переключение зависимости:

```bash
# payment отвечает 3s (slow-call для breaker'а)
curl -s -X POST http://localhost:8100/control \
  -H 'Content-Type: application/json' \
  -d '{"paymentMode":"SLOW","delayMs":3000}'

# payment всегда 503
curl -s -X POST http://localhost:8100/control \
  -H 'Content-Type: application/json' \
  -d '{"paymentMode":"ERROR","errorRate":1.0}'

# обратно в норму
curl -s -X POST http://localhost:8100/control \
  -H 'Content-Type: application/json' \
  -d '{"paymentMode":"OK"}'
```

## Gatling

| Симуляция | Что показывает |
|---|---|
| `CascadeWithoutBreakerSimulation` | dumb: browse тонет вместе с checkout |
| `IsolatedWithBreakerSimulation` | guarded: checkout 503 после Open, browse жив |
| `SideBySideSimulation` | оба клиента сразу — главный сценарий для Grafana |
| `ErrorTripSimulation` | trip по 5xx, не по latency; catalog остаётся CLOSED |

Параметры JVM (`-D`):

| Property | Default |
|---|---|
| `DURATION_SECONDS` | 45 |
| `CHECKOUT_RPS` | 20 |
| `BROWSE_RPS` | 20 |
| `PAYMENT_DELAY_MS` | 3000 |
| `DUMB_URL` / `GUARDED_URL` / `DEPENDENCY_URL` | localhost:8101 / 8102 / 8100 |

## Метрики

| Метрика | Смысл |
|---|---|
| `circuit_breaker_state{command}` | 0 CLOSED / 1 OPEN / 2 HALF_OPEN |
| `circuit_breaker_failure_rate` / `circuit_breaker_slow_call_rate` | % в текущем окне |
| `circuit_breaker_calls_total{command,outcome}` | success / failure / slow / rejected |
| `demo_request_duration_seconds{client,endpoint}` | latency своих `/checkout` и `/browse` |
| `reactor_netty_connection_provider_pending_connections` | очередь за слотом пула |

На дашборде: state over time, reject/slow rate, **browse p99 dumb vs guarded**, pending acquire.
![Grafana Dashboard](./docs/grafana.png)

## Тесты

```bash
./gradlew :circuit-breaker:circuit-breaker-starter:test
```

## Порты

| Сервис | Порт |
|---|---|
| demo-dependency | 8100 |
| demo-client-dumb | 8101 |
| demo-client-guarded | 8102 |
| Prometheus | 9096 |
| Grafana | 3004 |

## Стек

- Kotlin / Java 21
- Spring Boot 3 (WebFlux)
- WebClient filter / Reactor Netty connection pool
- Micrometer / Prometheus / Grafana
- Docker Compose / Gatling
