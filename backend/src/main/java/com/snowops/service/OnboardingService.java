package com.snowops.service;

import com.snowops.data.OnboardingRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Settlement;
import com.snowops.web.OperationalApiModels.OnboardingStepView;
import com.snowops.web.OperationalApiModels.OnboardingView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class OnboardingService {
    private final SnowOpsRepository repository;
    private final OnboardingRepository onboarding;
    private final SnowOpsTime time;

    public OnboardingService(SnowOpsRepository repository, OnboardingRepository onboarding, SnowOpsTime time) {
        this.repository = repository;
        this.onboarding = onboarding;
        this.time = time;
    }

    @Transactional(readOnly = true)
    public OnboardingView get(UUID settlementId) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        OnboardingRepository.Snapshot data = onboarding.snapshot(settlementId, time.now());
        List<OnboardingStepView> steps = new ArrayList<>();
        steps.add(step("settlement", "Параметры посёлка", true, true,
            settlement.getName() + " · " + settlement.getTimezone(), path(settlementId, "settings")));
        steps.add(step("roads", "Зимние дороги", data.winterRoads() > 0, true,
            data.winterRoads() + " активных дорожных сегментов", path(settlementId, "map")));
        steps.add(step("plan", "Активный план уборки", data.usableActivePlans() > 0, true,
            data.usableActivePlans() > 0 ? "План готов" : "Создайте и активируйте план", path(settlementId, "map")));
        steps.add(step("contractor", "Подрядчик", data.contractors() > 0, true,
            data.contractors() + " доступных подрядчиков", path(settlementId, "resources")));
        steps.add(step("vehicle", "Техника", data.activeVehicles() > 0, true,
            data.activeVehicles() + " активных машин", path(settlementId, "resources")));
        steps.add(step("rate", "Действующий тариф", data.compatibleVehicleRateChains() > 0, true,
            data.compatibleVehicleRateChains() + " совместимых связок машина · подрядчик · тариф", path(settlementId, "resources")));
        steps.add(step("season", "Активный сезон", data.activeSeasons() == 1, true,
            data.activeSeasons() == 1 ? "Сезон активирован" : "Активируйте один сезон", path(settlementId, "readiness")));
        steps.add(step("notifications", "Получатели уведомлений", data.notificationTargets() > 0, false,
            data.notificationTargets() + " включённых получателей", path(settlementId, "readiness")));
        steps.add(step("test-run", "Проверенный тестовый выезд", data.verifiedTestSessions() > 0, true,
            data.verifiedTestSessions() > 0
                ? "GPS принят, синхронизация закрыта и покрытие рассчитано"
                : "Нужен TEST-выезд с принятым GPS, рассчитанным покрытием и без recovery-карантина",
            path(settlementId, "work-sessions")));
        steps.add(step("public", "Публичная страница", settlement.isPublicEnabled(), false,
            settlement.isPublicEnabled() ? "/p/" + settlement.getPublicSlug() : "Публичный доступ выключен",
            path(settlementId, "settings")));
        int complete = (int) steps.stream().filter(OnboardingStepView::complete).count();
        boolean testReady = steps.stream().filter(OnboardingStepView::blocking)
            .filter(item -> !item.key().equals("test-run")).allMatch(OnboardingStepView::complete);
        boolean realReady = testReady && steps.stream().filter(item -> item.key().equals("test-run"))
            .allMatch(OnboardingStepView::complete);
        return new OnboardingView(settlementId, complete, steps.size(), testReady, realReady,
            Math.toIntExact(data.quarantinedRecoveryPackages()), List.copyOf(steps));
    }

    private OnboardingStepView step(String key, String title, boolean complete, boolean blocking,
                                    String detail, String actionPath) {
        return new OnboardingStepView(key, title, complete, blocking, detail, actionPath);
    }

    private String path(UUID settlementId, String section) {
        return "/admin/settlements/" + settlementId + "/" + section;
    }
}
