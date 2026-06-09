package ru.bmstu.telemetry.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import ru.bmstu.telemetry.kafka.SatelliteEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class SatelliteCacheService {

    private static final Logger log = LoggerFactory.getLogger(SatelliteCacheService.class);

    private final Map<String, SatelliteEvent> satellites = new ConcurrentHashMap<>();

    public Map<String, SatelliteEvent> getAllSatellites() {
        return satellites;
    }

    @KafkaListener(topics = "satellite-events", groupId = "${spring.application.name}")
    public void handleSatelliteEvent(SatelliteEvent event) {
        log.info("📡 TelemetryService получил Kafka событие: {} для спутника {}",
                event.getEventType(), event.getName());

        if (event.getEventType() == SatelliteEvent.EventType.SATELLITE_CREATED) {
            satellites.put(event.getName(), event);
            log.info("✅ Спутник {} добавлен в кэш телеметрии. Всего спутников: {}",
                    event.getName(), satellites.size());
        } else if (event.getEventType() == SatelliteEvent.EventType.SATELLITE_DELETED) {
            satellites.remove(event.getName());
            log.info("❌ Спутник {} удалён из кэша телеметрии. Всего спутников: {}",
                    event.getName(), satellites.size());
        }
    }

    public boolean hasSatellites() {
        return !satellites.isEmpty();
    }
}