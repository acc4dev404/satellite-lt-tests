# 🛰️ Система управления спутниковыми группировками

[Перейти к разделу Нагрузочное тестирование](#нагрузочное-тестирование) 

## Общее описание

Система состоит из **трёх** независимых микросервисов:

1. **Space Operation Center (Server)** — основной сервис управления спутниками
2. **Mission Scheduler (Client)** — сервис-планировщик для автоматического выполнения миссий
3. **Telemetry Service** — сервис телеметрии (gRPC Server Streaming)

**Основные возможности:**
- Постоянное хранение данных в **PostgreSQL** (миграции через Flyway)
- Управление демо-данными через флаг `app.demo.enabled`
- **gRPC Server Streaming** для непрерывной передачи телеметрии спутников
- **Apache Kafka** для асинхронного обмена событиями о спутниках
- **Kafka UI** для мониторинга топиков и сообщений

---

## Запуск системы в контейнере

### Требования

- Установленный **Docker** (версия 20.10+)
- Установленный **Docker Compose** (версия 2.0+)
- Свободные порты:

| Порт | Сервис |
|------|--------|
| 8080 | Server (REST API) |
| 8081 | Mission Scheduler |
| 8082 | Kafka UI |
| 5432 | PostgreSQL |
| 9091 | gRPC (Telemetry Service) |
| 9092 | Kafka Broker |

---

## Структура проекта

```
project-root/
├── Server/                         # Основной сервис управления спутниками
│   ├── src/
│   ├── build.gradle.kts
│   └── Dockerfile
├── Client/                         # Планировщик миссий
│   ├── src/
│   ├── build.gradle.kts
│   └── Dockerfile
├── TelemetryService/               # Сервис телеметрии (gRPC)
│   ├── src/
│   ├── build.gradle.kts
│   └── Dockerfile
├── docker-compose.yml
└── postgres_data/                  # Данные БД (создаётся автоматически)
```

---

## 🔧 Файлы для запуска

### 1. Dockerfile для Server (`Server/Dockerfile`)

```dockerfile
# Build stage
FROM gradle:8.5-jdk21 AS build
WORKDIR /app
COPY build.gradle.kts settings.gradle.kts ./
COPY src ./src
RUN gradle clean build -x test --no-daemon

# Run stage
FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache curl
WORKDIR /app
RUN addgroup -g 1000 -S appgroup && adduser -u 1000 -S appuser -G appgroup
COPY --from=build /app/build/libs/SatelliteApp-1.0-SNAPSHOT.jar app.jar
USER appuser
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
```

### 2. Dockerfile для Client (`Client/Dockerfile`)

```dockerfile
# Build stage
FROM gradle:8.5-jdk21 AS build
WORKDIR /app
COPY build.gradle.kts settings.gradle.kts ./
COPY src ./src
RUN gradle clean build -x test --no-daemon

# Run stage
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -g 1000 -S appgroup && adduser -u 1000 -S appuser -G appgroup
COPY --from=build /app/build/libs/SatelliteApp-1.0-SNAPSHOT.jar app.jar
USER appuser
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
```

### 3. Dockerfile для TelemetryService (`TelemetryService/Dockerfile`)

```dockerfile
# Build stage
FROM gradle:8.5-jdk21 AS build
WORKDIR /app
COPY build.gradle.kts settings.gradle.kts ./
COPY src ./src
RUN gradle clean build -x test --no-daemon

# Run stage
FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache curl
WORKDIR /app
RUN addgroup -g 1000 -S appgroup && adduser -u 1000 -S appuser -G appgroup
COPY --from=build /app/build/libs/TelemetryService-1.0-SNAPSHOT.jar app.jar
USER appuser
EXPOSE 9090 9091
ENTRYPOINT ["java", "-jar", "app.jar"]
```

### 4. docker-compose.yml

```yaml
services:
  postgres:
    image: postgres:16-alpine
    container_name: postgres_db
    restart: unless-stopped
    environment:
      POSTGRES_DB: satellite_db
      POSTGRES_USER: postgres
      POSTGRES_PASSWORD: postgres
    ports:
      - "5432:5432"
    volumes:
      - postgres_data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U postgres"]
      interval: 10s
      timeout: 5s
      retries: 5
    networks:
      - space-network

  kafka:
    image: apache/kafka:3.7.0
    container_name: kafka
    restart: unless-stopped
    environment:
      KAFKA_NODE_ID: 1
      KAFKA_PROCESS_ROLES: broker,controller
      KAFKA_CONTROLLER_QUORUM_VOTERS: 1@kafka:9093
      KAFKA_LISTENERS: PLAINTEXT://0.0.0.0:9092,CONTROLLER://0.0.0.0:9093
      KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://kafka:9092
      KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT
      KAFKA_CONTROLLER_LISTENER_NAMES: CONTROLLER
      KAFKA_LOG_DIRS: /tmp/kraft-combined-logs
      KAFKA_AUTO_CREATE_TOPICS_ENABLE: "true"
      KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR: 1
      KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR: 1
      KAFKA_TRANSACTION_STATE_LOG_MIN_ISR: 1
    ports:
      - "9092:9092"
    healthcheck:
      test: ["CMD-SHELL", "/opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list || exit 1"]
      interval: 15s
      timeout: 10s
      retries: 10
      start_period: 30s
    networks:
      - space-network

  kafka-ui:
    image: provectuslabs/kafka-ui:latest
    container_name: kafka-ui
    restart: unless-stopped
    depends_on:
      kafka:
        condition: service_healthy
    ports:
      - "8082:8080"
    environment:
      KAFKA_CLUSTERS_0_NAME: local
      KAFKA_CLUSTERS_0_BOOTSTRAPSERVERS: kafka:9092
      KAFKA_CLUSTERS_0_READONLY: "false"
    networks:
      - space-network

  telemetry-service:
    build: ./TelemetryService
    container_name: telemetry-service
    restart: unless-stopped
    depends_on:
      kafka:
        condition: service_healthy
    environment:
      - SERVER_PORT=9090
      - GRPC_SERVER_PORT=9091
      - KAFKA_BOOTSTRAP_SERVERS=kafka:9092
    ports:
      - "9091:9091"
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:9090/actuator/health"]
      interval: 10s
      timeout: 5s
      retries: 10
      start_period: 30s
    networks:
      - space-network

  server:
    build: ./Server
    container_name: server
    restart: unless-stopped
    depends_on:
      postgres:
        condition: service_healthy
      kafka:
        condition: service_healthy
      telemetry-service:
        condition: service_healthy
    environment:
      - SERVER_PORT=8080
      - DB_URL=jdbc:postgresql://postgres:5432/satellite_db
      - DB_USERNAME=postgres
      - DB_PASSWORD=postgres
      - JPA_SHOW_SQL=false
      - HIBERNATE_SQL_DEBUG=WARN
      - GRPC_CLIENT_TELEMETRY_SERVICE_ADDRESS=static://telemetry-service:9091
      - GRPC_CLIENT_TELEMETRY_SERVICE_NEGOTIATION_TYPE=plaintext
      - KAFKA_BOOTSTRAP_SERVERS=kafka:9092
    ports:
      - "8080:8080"
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:8080/actuator/health"]
      interval: 10s
      timeout: 5s
      retries: 10
      start_period: 60s
    networks:
      - space-network

  mission-service:
    build: ./Client
    container_name: mission-service
    restart: unless-stopped
    depends_on:
      server:
        condition: service_healthy
      kafka:
        condition: service_healthy
    environment:
      - SERVER_PORT=8081
      - APP_SPACE_CENTER_SERVICE_URL=http://server:8080/api
      - KAFKA_BOOTSTRAP_SERVERS=kafka:9092
    ports:
      - "8081:8081"
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:8081/actuator/health"]
      interval: 10s
      timeout: 5s
      retries: 10
      start_period: 30s
    networks:
      - space-network

networks:
  space-network:
    driver: bridge

volumes:
  postgres_data:
```

---

## Запуск системы

### Шаг 1: Открыть терминал в корне проекта

```bash
cd /путь/к/project-root
```

### Шаг 2: Собрать и запустить контейнеры

```bash
docker-compose up --build
```

**Что произойдёт (в правильном порядке):**
1. Запустится PostgreSQL (ждём healthcheck)
2. Запустится Kafka (ждём healthcheck)
3. Запустится Kafka UI
4. Запустится Telemetry Service
5. Запустится Server (ждёт PostgreSQL, Kafka, Telemetry Service)
6. Запустится Mission Service (ждёт Server и Kafka)

### Шаг 3: Фоновый запуск

```bash
# Запуск в фоне
docker-compose up --build -d

# Просмотр логов
docker-compose logs -f

# Просмотр логов конкретного сервиса
docker-compose logs -f server
docker-compose logs -f mission-service
docker-compose logs -f telemetry-service
```

---

## Проверка работоспособности

### 1. Проверка Server

```bash
# Health check
curl http://localhost:8080/actuator/health

# Swagger UI
http://localhost:8080/swagger-ui.html

# Статус всех группировок
curl http://localhost:8080/api/constellations/status
```

### 2. Проверка Mission Service

```bash
# Health check
curl http://localhost:8081/api/scheduler/health

# Список миссий
curl http://localhost:8081/api/scheduler/missions

# Статистика
curl http://localhost:8081/api/scheduler/stats

# Ручной запуск миссии для группировки
curl -X POST "http://localhost:8081/api/scheduler/missions/constellation/Орбита-1/run"
```

### 3. Проверка Telemetry Service

```bash
# REST health check
curl http://localhost:9090/actuator/health

# Проверить gRPC сервер
docker logs telemetry-service | grep "gRPC Server started"
```

### 4. Проверка Kafka UI

Открыть в браузере: `http://localhost:8082`

- Просмотр топиков
- Мониторинг сообщений в `satellite-events`
- Просмотр consumer групп

### 5. Проверка PostgreSQL

```bash
# Подключиться к БД
docker exec -it postgres_db psql -U postgres -d satellite_db

# Показать все группировки
SELECT * FROM constellations;

# Показать все спутники с телеметрией
SELECT name, internal_temperature, external_temperature, battery_voltage, last_telemetry_time FROM satellites;

# Выйти
\q
```

![Все спутники с телеметрией](assets/2.png "Все спутники с телеметрией")

---

## Пример логов работы системы

```
telemetry-service  | 📡 Отправлена телеметрия для Связь-1: внутр.=34.2°C, внеш.=-2.3°C, напр.=29.3В
telemetry-service  | 📡 Отправлена телеметрия для Связь-2: внутр.=31.4°C, внеш.=25.5°C, напр.=31.9В
telemetry-service  | 📡 Отправлена телеметрия для Связь-3: внутр.=18.3°C, внеш.=15.8°C, напр.=30.9В
telemetry-service  | 📡 Отправлена телеметрия для ДЗЗ-1: внутр.=21.3°C, внеш.=49.0°C, напр.=26.2В
telemetry-service  | 📡 Отправлена телеметрия для ДЗЗ-2: внутр.=24.3°C, внеш.=35.3°C, напр.=31.5В
telemetry-service  | 📡 Отправлена телеметрия для ДЗЗ-3: внутр.=32.5°C, внеш.=45.5°C, напр.=29.2В
telemetry-service  | 📡 Отправлена телеметрия для ДЗЗ-4: внутр.=26.3°C, внеш.=7.7°C, напр.=31.3В

server             | 📡 Получена телеметрия: Связь-1 - внутр.=34.2°C, внеш.=-2.3°C, напр.=29.3В
server             | 📊 Обновлена телеметрия для Связь-1: заряд=80%, внутр.=34.2°C, внеш.=-2.3°C, напр.=29.3В

mission-service    | 📡 Планировщик получил Kafka событие: SATELLITE_CREATED для спутника Связь-1
mission-service    | ✅ Спутник Связь-1 добавлен в кэш планировщика
mission-service    | 🕐 Запуск запланированной миссии для группировки: Орбита-1
```

---

## Остановка системы

### Остановка с сохранением контейнеров

```bash
docker-compose stop
docker-compose start
```

### Полная остановка и удаление

```bash
# Остановить и удалить контейнеры
docker-compose down

# Остановить, удалить контейнеры и образы
docker-compose down --rmi all

# Остановить, удалить всё включая volume с БД (данные потеряются!)
docker-compose down -v
```

---

## Команды быстрого доступа

```bash
# Полный цикл (сборка + запуск + логи)
docker-compose up --build

# Фоновый запуск
docker-compose up --build -d

# Перезапуск
docker-compose restart

# Просмотр логов
docker-compose logs -f

# Остановка
docker-compose down

# Полная очистка
docker-compose down -v --rmi all
```

---

## Чек-лист успешного запуска

- [ ] `docker-compose up --build` выполняется без ошибок
- [ ] `curl http://localhost:8080/actuator/health` возвращает `{"status":"UP"}`
- [ ] В логах Server видно "Flyway: Schema is up to date"
- [ ] В логах TelemetryService видно "gRPC Server started"
- [ ] В логах Client видно "✅ Зарегистрировано 3 миссий"
- [ ] Kafka UI доступен: `http://localhost:8082`
- [ ] В топике `satellite-events` есть сообщения о создании спутников
- [ ] В логах Server появляются сообщения об обновлении телеметрии

---

## Запуск системы локально (без Docker)

### Предварительные требования
- Java 21+
- PostgreSQL 16+ (запущен локально)
- Kafka (запущен локально)
- Gradle

### Настройка БД

```sql
CREATE DATABASE satellite_db;
CREATE USER postgres WITH PASSWORD 'postgres';
GRANT ALL PRIVILEGES ON DATABASE satellite_db TO postgres;
```

### Порядок запуска

```bash
# Терминал 1: Запустить Kafka
cd kafka && ./bin/zookeeper-server-start.sh config/zookeeper.properties
# и ./bin/kafka-server-start.sh config/server.properties

# Терминал 2: Запустить TelemetryService (порт 9091)
cd TelemetryService && ./gradlew bootRun

# Терминал 3: Запустить Server (порт 8080)
cd Server && ./gradlew bootRun

# Терминал 4: Запустить Mission Service (порт 8081)
cd Client && ./gradlew bootRun
```

---

## Архитектура взаимодействия

![Архитектура](assets/1.png "Архитектура")

---

## Топики Kafka

| Топик | События | Потребители |
|-------|---------|-------------|
| `satellite-events` | `SATELLITE_CREATED`, `SATELLITE_DELETED` | mission-service, telemetry-service |

### Формат сообщения

```json
{
  "eventType": "SATELLITE_CREATED",
  "satelliteId": 1,
  "name": "Связь-1",
  "constellationName": "Орбита-1",
  "satelliteType": "COMMUNICATION",
  "batteryLevel": 0.85,
  "bandwidth": 500,
  "timestamp": "2026-06-01T19:44:03.884Z"
}
```

---

## Нагрузочное тестирование

### Пользовательский сценарий: "Оператор центра управления полетами"

Сценарий имитирует реальную работу оператора космического центра, который управляет спутниковыми группировками. Оператор выполняет полный цикл работы: получает сводку, создает новую группировку со спутниками, добавляет дополнительные спутники, запускает миссию и выводит спутники из эксплуатации.

#### Последовательность действий

| Шаг | Действие | Метод | Эндпоинт | Описание |
|-----|----------|-------|----------|----------|
| 1 | Получение сводки системы | `GET` | `/api/overview` | Оператор проверяет общее состояние системы: количество группировок, спутников, их статусы |
| 2 | Создание группировки | `POST` | `/api/constellations` | Оператор создает новую группировку с двумя спутниками (связи и ДЗЗ) |
| 3 | Добавление спутника | `POST` | `/api/constellations/satellites` | Оператор добавляет дополнительный спутник ДЗЗ в созданную группировку |
| 4 | Выполнение миссии | `POST` | `/api/missions` | Оператор активирует спутники и запускает миссию для группировки |
| 5 | Вывод из эксплуатации | `DELETE` | `/api/constellations/{name}/satellites/{sat}` | Оператор выводит добавленный спутник из эксплуатации |

![Шаги](LoadTest/assets/steps.png "Шаги")

#### Логика работы сценария

```
Получение сводки → Создание группировки → Добавление спутника → Запуск миссии → Удаление спутника
      GET              POST                    POST               POST              DELETE
```

#### Данные, передаваемые между шагами

| Переменная | Источник | Использование |
|------------|----------|---------------|
| `constellationName` | Ответ на шаге 2 | Шаги 3, 4, 5 |
| `satelliteName` | Генерируется в PreProcessor | Шаги 3, 5 |

#### Профиль нагрузки

| Параметр | Smoke test | Load test | Stress test |
|----------|------------|-----------|-------------|
| Виртуальные пользователи | 10 | 60 | 70 |
| Время разгона (ramp-up) | 10 сек | 20 сек | 20 сек |
| Длительность теста | 60 сек | 120 сек | 120 сек |
| Задержка между запросами (think time) | 1000 мс | 1000 мс | 1000 мс |

#### Собираемые метрики

| Метрика | Описание |
|---------|----------|
| Response Time (avg, 90, 95, 99%) | Время ответа сервера |
| Throughput (TPS) | Количество запросов в секунду |
| Error Rate | Процент ошибочных запросов |
| Active Threads | Количество активных пользователей по времени |

#### Инструмент тестирования

- **Инструмент:** Apache JMeter 5.6.3
- **Формат отчета:** HTML (встроенный отчет JMeter)
- **Режим запуска:** Non-GUI (консольный)


### Запуск нагрузочного теста

#### 1. Запустите основной проект

```bash
cd satellite-lt-tests
docker-compose up --build
```

#### 2. Запустите тест

```bash
cd satellite-lt-tests/LoadTest
jmeter.bat -n -t space-operation-center-load-test.jmx -l results.jtl -JTHREADS=60 -JRAMP_UP=20 -JDURATION=120

# Для Windows с указанием папки до jMeter
D:\Install\apache-jmeter-5.6.3\apache-jmeter-5.6.3\bin\jmeter.bat -n -t space-operation-center-test.jmx -l results.jtl -JTHREADS=60 -JRAMP_UP=20 -JDURATION=120
```

**Параметры:**
| Параметр | Значение по умолчанию | Описание |
|----------|----------------------|----------|
| `-JTHREADS` | 10 | Количество виртуальных пользователей |
| `-JRAMP_UP` | 10 | Время разгона (секунды) |
| `-JDURATION` | 120 | Длительность теста (секунды) |

![Параметры](LoadTest/assets/param.png "Параметры")

#### 3. Сгенерируйте HTML-отчет

```bash
jmeter.bat -g results.jtl -o report/

# Для Windows с указанием папки до jMeter
D:\Install\apache-jmeter-5.6.3\apache-jmeter-5.6.3\bin\jmeter.bat -g results.jtl -o report/
```

Откройте `report/index.html` в браузере.


### Структура файлов тестирования

```
LoadTest/
├── space-operation-center-test.jmx        # JMeter тест-план
├── test-data.csv                          # CSV с тестовыми данными
├── results.jtl                            # Результаты теста
└── report/                                # HTML отчет
    └── index.html
```

---

### Результаты при 60 пользователях (~3% ошибок, ~13.5rps)

![Пример](LoadTest/assets/cmd-1-60.png "Пример")
![Пример](LoadTest/assets/report-1-60.png "Пример")
![Пример](LoadTest/assets/report-2-60.png "Пример")


### Результаты при 70 пользователях (>20% ошибок, ~3.7rps)
![Пример](LoadTest/assets/cmd-1-70.png "Пример")

---

## Устранение неполадок 

### Kafka healthcheck не проходит

```bash
# Проверить статус
docker inspect kafka --format='{{.State.Health.Status}}'
```

### Consumer группы не появляются

```bash
# Принудительно сбросить offset
docker exec kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:9092 \
  --group telemetry-service --delete
```

### Mission Service не видит Server

```bash
# Проверить, что Server запустился
docker-compose logs server | grep "Started"

# Проверить healthcheck Server
curl http://localhost:8080/actuator/health
```

---

## Примечания

1. При запуске планировщика **обязательно должен быть запущен** основной сервис (порт 8080)
2. Для просмотра документации API:
   - Server: `http://localhost:8080/swagger-ui.html`
   - Client: `http://localhost:8081/swagger-ui.html`
3. Телеметрия обновляется асинхронно — все спутники получают данные каждые 2 секунды