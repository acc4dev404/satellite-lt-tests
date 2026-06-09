package ru.bmstu.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.bmstu.annotation.LogExecutionTime;
import ru.bmstu.dto.ConstellationStatusResponse;
import ru.bmstu.exception.SpaceOperationException;
import ru.bmstu.entity.ConstellationEntity;
import ru.bmstu.entity.SatelliteEntity;
import ru.bmstu.repository.ConstellationRepository;
import ru.bmstu.repository.SatelliteRepository;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ConstellationService {

    private final ConstellationRepository constellationRepository;
    private final SatelliteRepository satelliteRepository;

    public ConstellationService(ConstellationRepository constellationRepository,
                                SatelliteRepository satelliteRepository) {
        this.constellationRepository = constellationRepository;
        this.satelliteRepository = satelliteRepository;
    }

    @LogExecutionTime(threshold = 50)
    @Transactional
    public void createAndSaveConstellation(String name) {
        if (constellationRepository.existsByName(name)) {
            throw new IllegalArgumentException("Группировка с именем '" + name + "' уже существует");
        }
        ConstellationEntity constellation = new ConstellationEntity(name);
        constellationRepository.save(constellation);
        System.out.println("✅ Сохранена группировка: " + name);
    }

    @LogExecutionTime
    @Transactional
    public void addSatelliteToConstellation(String constellationName, SatelliteEntity satelliteEntity) {
        ConstellationEntity constellation = constellationRepository.findByName(constellationName)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + constellationName));

        if (satelliteEntity == null) {
            throw new SpaceOperationException("Спутник не может быть null");
        }

        constellation.addSatellite(satelliteEntity);
        constellationRepository.save(constellation);
        System.out.println("Добавлен спутник " + satelliteEntity.getName() + " в группировку " + constellationName);
    }

    @LogExecutionTime(threshold = 100)
    @Transactional
    public void executeConstellationMission(String constellationName) {
        ConstellationEntity constellation = constellationRepository.findByName(constellationName)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + constellationName));

        System.out.println("\n=== ВЫПОЛНЕНИЕ МИССИЙ ДЛЯ ГРУППИРОВКИ: " + constellationName + " ===");
        System.out.println("=".repeat(50));

        for (SatelliteEntity satellite : constellation.getSatellites()) {
            satellite.performMissionLogic();
            satelliteRepository.save(satellite);
        }
    }

    @LogExecutionTime
    @Transactional
    public void activateAllSatellites(String constellationName) {
        ConstellationEntity constellation = constellationRepository.findByName(constellationName)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + constellationName));

        System.out.println("\n=== АКТИВАЦИЯ СПУТНИКОВ В ГРУППИРОВКЕ: " + constellationName + " ===");

        for (SatelliteEntity satellite : constellation.getSatellites()) {
            boolean activated = satellite.getState().activate(satellite.getEnergy().hasSufficientPower());
            satelliteRepository.save(satellite);
        }
    }

    @LogExecutionTime
    @Transactional(readOnly = true)
    public void showConstellationStatus(String constellationName) {
        ConstellationEntity constellation = constellationRepository.findByName(constellationName)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + constellationName));

        System.out.println("\n=== СТАТУС ГРУППИРОВКИ: " + constellationName + " ===");

        List<SatelliteEntity> satellites = constellation.getSatellites();
        System.out.println("Количество спутников: " + satellites.size());

        for (SatelliteEntity satellite : satellites) {
            System.out.println("  " + satellite.getName() + ": " + satellite.getState().getStatusMessage() +
                    " (заряд: " + (int)(satellite.getEnergy().getBatteryLevel() * 100) + "%)");
        }
    }

    @LogExecutionTime
    @Transactional(readOnly = true)
    public ConstellationStatusResponse getConstellationStatus(String constellationName) {
        ConstellationEntity constellation = constellationRepository.findByName(constellationName)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + constellationName));

        // Hibernate инициализирует коллекцию внутри транзакции
        List<SatelliteEntity> satellites = constellation.getSatellites();

        Map<String, String> statuses = satellites.stream()
                .collect(Collectors.toMap(
                        SatelliteEntity::getName,
                        s -> s.getState().getStatusMessage()
                ));

        Map<String, Double> batteryLevels = satellites.stream()
                .collect(Collectors.toMap(
                        SatelliteEntity::getName,
                        s -> s.getEnergy().getBatteryLevel()
                ));

        return new ConstellationStatusResponse(
                constellationName,
                satellites.size(),
                statuses,
                batteryLevels
        );
    }

    @LogExecutionTime
    @Transactional
    public boolean removeSatelliteFromConstellation(String constellationName, String satelliteName) {
        ConstellationEntity constellation = constellationRepository.findByName(constellationName)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + constellationName));

        boolean removed = constellation.removeSatellite(satelliteName);
        if (removed) {
            constellationRepository.save(constellation);
        }
        return removed;
    }

    @Transactional(readOnly = true)
    public Map<String, ConstellationEntity> getAllConstellations() {
        return constellationRepository.findAll().stream()
                .collect(Collectors.toMap(
                        ConstellationEntity::getName,
                        c -> c
                ));
    }

    @Transactional(readOnly = true)
    public ConstellationEntity getConstellation(String name) {
        return constellationRepository.findByName(name)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + name));
    }

    public SatelliteEntity getSatelliteByName(String constellationName, String satelliteName) {
        ConstellationEntity constellation = constellationRepository.findByName(constellationName)
                .orElseThrow(() -> new SpaceOperationException("Группировка не найдена: " + constellationName));

        return constellation.getSatellites().stream()
                .filter(s -> s.getName().equals(satelliteName))
                .findFirst()
                .orElse(null);
    }
}