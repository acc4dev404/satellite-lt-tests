package ru.bmstu.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.bmstu.annotation.LogExecutionTime;
import ru.bmstu.dto.AddSatelliteRequest;
import ru.bmstu.dto.ConstellationStatusResponse;
import ru.bmstu.dto.CreateConstellationRequest;
import ru.bmstu.dto.MissionRequest;
import ru.bmstu.entity.SatelliteEntity;
import ru.bmstu.kafka.SatelliteEventProducer;
import ru.bmstu.param.SatelliteParam;
import ru.bmstu.service.satellite.ISatelliteService;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * <p> Фасад для всех операций космической системы. </p>
 *
 * <p> Реализует паттерн Facade, предоставляя унифицированный интерфейс
 * для сложной подсистемы, состоящей из множества сервисов. </p>
 *
 * <p> Основные возможности: </p>
 * <ul>
 *   <li>Создание группировок со спутниками</li>
 *   <li>Добавление спутников в существующие группировки</li>
 *   <li>Выполнение миссий для группировок</li>
 *   <li>Получение статуса системы</li>
 * </ul>
 */
@Service
public class SpaceOperationCenterFacade {

    private final ConstellationService constellationService;
    private final ISatelliteService satelliteService;
    private final SatelliteEventProducer eventProducer;

    /**
     * Конструктор с внедрением зависимостей.
     *
     * @param constellationService сервис группировок
     * @param satelliteService сервис создания спутников
     */
    public SpaceOperationCenterFacade(ConstellationService constellationService,
                                      ISatelliteService satelliteService,
                                      SatelliteEventProducer eventProducer) {
        this.constellationService = constellationService;
        this.satelliteService = satelliteService;
        this.eventProducer = eventProducer;
    }


    /**
     * <p> Создает новую группировку со спутниками. </p>
     *
     * <p> Выполняет следующие операции: </p>
     * <ol>
     *   <li>Создает группировку с указанным именем</li>
     *   <li>Для каждого набора параметров создает спутник через SatelliteService</li>
     *   <li>Добавляет созданные спутники в группировку</li>
     * </ol>
     *
     * @param request запрос на создание группировки
     * @return название созданной группировки
     */
    @LogExecutionTime(threshold = 200)
    @Transactional
    public String createConstellationWithSatellites(CreateConstellationRequest request) {
        String constellationName = request.getConstellationName();

        constellationService.createAndSaveConstellation(constellationName);

        List<SatelliteParam> satelliteParams = request.getSatelliteParams();
        for (SatelliteParam param : satelliteParams) {
            SatelliteEntity satellite = satelliteService.createSatellite(param);
            constellationService.addSatelliteToConstellation(constellationName, satellite);
            eventProducer.sendSatelliteCreatedEvent(satellite);
        }

        System.out.println("Группировка '" + constellationName + "' успешно создана с " +
                satelliteParams.size() + " спутниками");

        return constellationName;
    }

    /**
     * <p> Добавляет спутник в существующую группировку. </p>
     *
     * @param request запрос на добавление спутника
     * @return созданный спутник
     */
    @LogExecutionTime
    @Transactional
    public SatelliteEntity addSatelliteToConstellation(AddSatelliteRequest request) {
        SatelliteEntity satellite = satelliteService.createSatellite(request.getSatelliteParam());

        constellationService.addSatelliteToConstellation(
                request.getConstellationName(),
                satellite
        );

        eventProducer.sendSatelliteCreatedEvent(satellite);

        return satellite;
    }

    /**
     * <p> Выполняет миссии для указанных группировок. </p>
     *
     * <p> В зависимости от параметров запроса может: </p>
     * <ul>
     *   <li>Активировать спутники перед выполнением миссий</li>
     *   <li>Показать статус после выполнения миссий</li>
     * </ul>
     *
     * @param request запрос на выполнение миссий
     */
    @LogExecutionTime(threshold = 500)
    @Transactional
    public void executeMissions(MissionRequest request) {
        List<String> constellationNames = request.getConstellationNames();

        for (String constellationName : constellationNames) {
            System.out.println("\nОбработка группировки: " + constellationName);

            if (request.isActivateBeforeMission()) {
                constellationService.activateAllSatellites(constellationName);
            }

            constellationService.executeConstellationMission(constellationName);

            if (request.isShowStatusAfterMission()) {
                constellationService.showConstellationStatus(constellationName);
            }
        }
    }

    /**
     * <p> Получает статус всех группировок в системе. </p>
     *
     * @return карта названий группировок и их статусов
     */
    @LogExecutionTime
    public Map<String, ConstellationStatusResponse> getAllConstellationsStatus() {
        Map<String, ru.bmstu.entity.ConstellationEntity> allConstellations =
                constellationService.getAllConstellations();

        return allConstellations.keySet().stream()
                .collect(Collectors.toMap(
                        name -> name,
                        name -> constellationService.getConstellationStatus(name)
                ));
    }

    /**
     * <p> Получает статус конкретной группировки. </p>
     *
     * @param constellationName название группировки
     * @return статус группировки
     */
    @LogExecutionTime
    public ConstellationStatusResponse getConstellationStatus(String constellationName) {
        return constellationService.getConstellationStatus(constellationName);
    }

    /**
     * <p> Выполняет полный цикл операций: создание, активация, миссия, статус. </p>
     *
     * @param request запрос на создание группировки
     * @return итоговый статус после выполнения всех операций
     */
    @LogExecutionTime(threshold = 1000)
    @Transactional
    public ConstellationStatusResponse runFullMissionCycle(CreateConstellationRequest request) {
        String constellationName = createConstellationWithSatellites(request);

        constellationService.activateAllSatellites(constellationName);
        constellationService.executeConstellationMission(constellationName);

        return constellationService.getConstellationStatus(constellationName);
    }

    /**
     * <p> Удаляет спутник из группировки (выводит из эксплуатации). </p>
     *
     * @param constellationName название группировки
     * @param satelliteName имя спутника для удаления
     * @return true если спутник удален, false если не найден
     */
    @LogExecutionTime
    @Transactional
    public boolean removeSatelliteFromConstellation(String constellationName, String satelliteName) {
        SatelliteEntity satellite = constellationService.getSatelliteByName(constellationName, satelliteName);
        boolean removed = constellationService.removeSatelliteFromConstellation(constellationName, satelliteName);

        if (removed && satellite != null) {
            eventProducer.sendSatelliteDeletedEvent(satellite);
        }
        return removed;
    }

}