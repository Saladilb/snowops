const money = new Intl.NumberFormat('ru-RU', { maximumFractionDigits: 2 })

export const formatMoney = (value?: number | null) => value == null ? '—' : `${money.format(value)} ₽`
export const formatPercent = (value?: number | null) => value == null ? '—' : `${Math.round(value)}%`
export const formatDate = (value?: string | null, timezone?: string) => value ? new Intl.DateTimeFormat('ru-RU', {
  day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit', timeZone: timezone,
}).format(new Date(value)) : '—'
export const formatDay = (value: string, timezone?: string) => new Intl.DateTimeFormat('ru-RU', {
  day: '2-digit', timeZone: timezone,
}).format(new Date(value))
export const formatMonth = (value: string, timezone?: string) => new Intl.DateTimeFormat('ru-RU', {
  month: 'short', timeZone: timezone,
}).format(new Date(value))
export const formatDuration = (minutes?: number | null) => {
  if (minutes == null) return '—'
  const hours = Math.floor(minutes / 60)
  const rest = minutes % 60
  return hours ? `${hours} ч ${rest} мин` : `${rest} мин`
}

export const statusLabel: Record<string, string> = {
  SETUP: 'Требуется настройка', READY: 'Готов к первому выезду', FIRST_RUN_ACTIVE: 'Первый выезд создан',
  RESULT_READY: 'Результат готов', OFFER_SHOWN: 'Предложение показано', INTEREST_CONFIRMED: 'Интерес подтверждён', COMMERCIAL_REVIEW: 'Условия согласуются', CONTRACTED: 'Договор подтверждён', SEASON_ACTIVE: 'Сезон подключён', DECLINED: 'Продолжение отклонено',
  PLANNED: 'Запланирован', ACTIVE: 'Техника работает', PAUSED: 'Пауза', COMPLETED: 'Завершён',
  REVIEWED: 'Проверен', PUBLISHED: 'Опубликован', CANCELLED: 'Отменён',
  COVERED: 'Техника проходила', PARTIALLY_COVERED: 'Частичный проход', NOT_COVERED: 'Не пройдено',
  DISPUTED: 'Спорно', UNREACHABLE: 'Недоступно', IGNORED: 'Не в плане',
  LIKELY_CLEANED: 'Вероятно очищено', IN_PROGRESS: 'Техника на участке', NOT_CLEANED: 'Пока не пройдено',
  DELAYED: 'Отложено', BLOCKED: 'Проезд невозможен', NOT_IN_SCOPE: 'Не в плане',
  CRITICAL: 'Критический', MAIN: 'Основной', RESIDENTIAL: 'Жилой', SECONDARY: 'Второстепенный',
  ON_DEMAND: 'По заявке', DO_NOT_CLEAN: 'Не чистить', UNKNOWN: 'Не настроен',
  SNOWFALL: 'Снегопад', HEAVY_SNOWFALL: 'Сильный снегопад', BLIZZARD: 'Метель', ICE_RAIN: 'Ледяной дождь',
  DRIFTING_SNOW: 'Перемёт', MANUAL_REASON: 'Ручное основание', OTHER: 'Другое',
  TRACTOR: 'Трактор', LOADER: 'Погрузчик', TRUCK: 'Грузовик', GRADER: 'Грейдер',
  PENDING: 'На проверке', APPROVED: 'Одобрено', REJECTED: 'Отклонено', EXPIRED: 'Удалено',
  OPEN: 'Открыт', RESOLVED: 'Урегулирован', ACCEPTED: 'Принят', PENDING_SECOND_APPROVAL: 'Ждёт второго подтверждения',
  RETRY: 'Повторная отправка', SENDING: 'Отправляется', DELIVERED: 'Доставлено', FAILED: 'Ошибка доставки', CANCELLED: 'Отменено',
  HOURLY: 'По часам', FIXED: 'Фикс за выезд', HOURLY_WITH_FIXED_FEE: 'Фикс + часы',
  SESSION_CREATED: 'Выезд создан', DRIVER_LINK_ROTATED: 'Ссылка перевыпущена', DRIVER_LINK_REVOKED: 'Ссылка отозвана',
  SESSION_STARTED: 'Выезд начат', SESSION_PAUSED: 'Пауза', SESSION_RESUMED: 'Возобновлен', SESSION_COMPLETED: 'Выезд завершён',
  SESSION_CANCELLED: 'Выезд отменён', SESSION_RECALCULATED: 'Пересчёт', COVERAGE_OVERRIDDEN: 'Корректировка участка',
  SESSION_REVIEWED: 'Проверка расчёта', SESSION_PUBLISHED: 'Отчёт опубликован', COST_RULE_CHANGED: 'Правило оплаты изменено', ROADS_IMPORTED: 'Дороги импортированы', WEATHER_EVENT_CREATED: 'Погодное основание создано', DRIVER_CONSENT_ACCEPTED: 'Согласие водителя',
}
