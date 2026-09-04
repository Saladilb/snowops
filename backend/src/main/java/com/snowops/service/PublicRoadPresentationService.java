package com.snowops.service;

import com.snowops.common.DomainEnums.PublicRoadStatus;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.PublicRoadSummary;
import com.snowops.web.ApiModels.PublicShareView;
import com.snowops.web.ApiModels.RoadSegmentView;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PublicRoadPresentationService {
    public PublicRoadSummary summary(WorkSession session, List<RoadSegmentView> roads) {
        int likelyCleaned = count(roads, PublicRoadStatus.LIKELY_CLEANED);
        int inProgress = count(roads, PublicRoadStatus.IN_PROGRESS);
        int pending = count(roads, PublicRoadStatus.PLANNED) + count(roads, PublicRoadStatus.NOT_CLEANED)
            + count(roads, PublicRoadStatus.DELAYED);
        int blocked = count(roads, PublicRoadStatus.BLOCKED);
        int attention = count(roads, PublicRoadStatus.DISPUTED) + blocked;
        int notInScope = count(roads, PublicRoadStatus.NOT_IN_SCOPE);
        int totalInScope = Math.max(0, roads.size() - notInScope);

        String headline;
        String detail;
        if (totalInScope == 0) {
            headline = "Зимний план ещё не настроен";
            detail = "Добавьте хотя бы одну активную дорогу в зимний план. До этого карта не подтверждает выполнение работ.";
        } else if (session == null) {
            headline = "Последних работ пока нет";
            detail = "В зимнем контуре " + totalInScope + " участков. Новый статус появится после начала выезда.";
        } else if (session.getStatus() == WorkSessionStatus.ACTIVE || session.getStatus() == WorkSessionStatus.PAUSED) {
            headline = "Уборка идёт сейчас";
            detail = progressDetail(likelyCleaned, inProgress, pending, attention);
        } else if (session.getStatus() == WorkSessionStatus.COMPLETED || session.getStatus() == WorkSessionStatus.REVIEWED) {
            headline = "Результат проверяется";
            detail = "Ответственный проверяет GPS, спорные участки и итоговую сумму. Подробный результат появится после публикации.";
        } else if (session.getStatus() == WorkSessionStatus.PUBLISHED) {
            if (pending == 0 && attention == 0) {
                headline = "Все дороги текущего плана проверены";
                detail = "Ответственный проверил результат и опубликовал неизменяемый отчёт.";
            } else if (attention > 0) {
                headline = "Основные работы завершены, есть участки для проверки";
                detail = likelyCleaned + " из " + totalInScope + " участков отмечены как пройденные; "
                    + attention + " требуют внимания.";
            } else {
                headline = "Основные работы завершены";
                detail = likelyCleaned + " из " + totalInScope + " участков отмечены как пройденные; "
                    + pending + " пока не подтверждены.";
            }
        } else if (session.getStatus() == WorkSessionStatus.PLANNED) {
            headline = "Уборка запланирована";
            detail = "В текущий план входит " + totalInScope + " участков. Статус будет обновляться после начала работ.";
        } else {
            headline = "Выезд отменён";
            detail = "Отменённый выезд не используется как подтверждение уборки.";
        }
        return new PublicRoadSummary(totalInScope, likelyCleaned, inProgress, pending, attention, blocked,
            notInScope, headline, detail);
    }

    public PublicShareView share(Settlement settlement, WorkSession session, PublicRoadSummary summary) {
        boolean pilot = session != null && session.getSessionMode() == WorkSessionMode.TEST;
        String title = session != null && session.getStatus() == WorkSessionStatus.PUBLISHED
            ? (pilot ? "Результат пробного выезда — " : "Результат уборки — ") + settlement.getName()
            : "Зимний статус — " + settlement.getName();
        String text;
        if (summary.totalInScope() == 0) {
            text = "Зимний план территории «" + settlement.getName() + "» ещё не настроен.";
        } else if (session == null) {
            text = "Зимний статус территории «" + settlement.getName() + "».";
        } else if (session.getStatus() == WorkSessionStatus.PUBLISHED) {
            text = (pilot ? "Пробный выезд SnowOps" : "Уборка") + " в «" + settlement.getName()
                + (pilot ? "» завершён. " : "» завершена. ") + summary.likelyCleaned() + " из "
                + summary.totalInScope() + " участков отмечены как пройденные"
                + (summary.attentionRequired() > 0 ? ", " + summary.attentionRequired() + " требуют внимания" : "")
                + ". Карта и подтверждённый результат:";
        } else if (session.getStatus() == WorkSessionStatus.ACTIVE || session.getStatus() == WorkSessionStatus.PAUSED) {
            text = "Уборка в «" + settlement.getName() + "» идёт сейчас. Актуальная карта:";
        } else {
            text = "Текущий зимний статус территории «" + settlement.getName() + "»: " + winterStatus(session) + ".";
        }
        return new PublicShareView(title, text);
    }

    public String winterStatus(WorkSession session) {
        if (session == null) return "Уборка не запланирована";
        if (session.getSessionMode() == WorkSessionMode.TEST) {
            return switch (session.getStatus()) {
                case PLANNED -> "Тестовый проезд запланирован";
                case ACTIVE, PAUSED -> "Записывается тестовый маршрут";
                case COMPLETED, REVIEWED -> "Тест завершён, данные проверяются";
                case PUBLISHED -> "Тестовый отчёт опубликован";
                case CANCELLED -> "Тестовый проезд отменён";
            };
        }
        return switch (session.getStatus()) {
            case PLANNED -> "Уборка запланирована";
            case ACTIVE, PAUSED -> "Техника работает";
            case COMPLETED, REVIEWED -> "Уборка завершена, отчёт проверяется";
            case PUBLISHED -> "Отчёт опубликован";
            case CANCELLED -> "Выезд отменён";
        };
    }

    private int count(List<RoadSegmentView> roads, PublicRoadStatus status) {
        return (int) roads.stream().filter(road -> road.publicStatus() == status).count();
    }

    private String progressDetail(int cleaned, int inProgress, int pending, int attention) {
        StringBuilder result = new StringBuilder();
        result.append(cleaned).append(" участков уже пройдено");
        if (inProgress > 0) result.append(", на ").append(inProgress).append(" техника находится сейчас");
        if (pending > 0) result.append(", ").append(pending).append(" ожидают прохода");
        if (attention > 0) result.append(", ").append(attention).append(" требуют внимания");
        return result.append('.').toString();
    }
}
