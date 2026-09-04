# SnowOps second audit fixes

Второй проход после первичных правок.

## Исправлено

1. JPA/Flyway schema validation risk: в сущностях проставлены `@Column(length=...)` для enum/string полей, которые в Flyway-схеме имеют длину не 255. Иначе при `spring.jpa.hibernate.ddl-auto=validate` backend мог не стартовать на PostgreSQL/PostGIS из-за расхождения ожидаемой и фактической длины varchar-колонок.
2. API validation aligned with DB: ограничения `@Size` для телефона подрядчика, госномера техники, заметок техники/подрядчика и погодных текстов приведены к фактическим лимитам схемы, чтобы пользователь получал 400 validation error вместо позднего DB conflict.
3. Media capture now opt-in: новые выезды больше не включают автофото по умолчанию, а frontend показывает автофото как пилотную/премиум-функцию. Это снижает риск саботажа водителем и юридический/UX-шум в базовом GPS MVP.
4. Demo migration aligned: демо-выезд больше не включает автофото/видео автоматически. Видеоклипы остаются выключенными.
5. Driver page notice: если медиа выключены, водитель видит корректное сообщение, а не текст про камеру и хранение кадров.

## Что всё ещё нужно проверить локально

В этом окружении нет Maven/Docker, а npm install не завершился в пределах таймаута, поэтому обязательно прогнать локально:

```powershell
cd backend
mvn test
```

```powershell
cd frontend
npm install
npm run build
```

```powershell
docker compose up --build
```

После запуска пройти smoke/qa scripts из каталога scripts.
