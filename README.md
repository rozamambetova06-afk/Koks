# Васёк — Android

Android-приложение с подключением к GigaChat API.

## Сборка APK

GitHub Actions автоматически собирает debug APK при каждом push в `main`.
Готовый файл находится в разделе **Actions → последний успешный запуск → Artifacts → Vasyok-GigaChat-APK**.

## Подключение GigaChat

1. Создай проект GigaChat API в личном кабинете Sber Developers: https://developers.sber.ru/studio/
2. Получи **Authorization Key** в настройках API проекта.
3. Установи APK, открой Васю → **Настройки**.
4. Вставь Authorization Key (не пароль от СберБанк Онлайн) и сохрани.
5. По умолчанию используется модель `GigaChat-3-Ultra`.

Приложение получает OAuth access token автоматически и обновляет его примерно через 29 минут. Для OAuth используется scope `GIGACHAT_API_PERS`, запросы чата отправляются на `https://api.giga.chat/v1/chat/completions`.

## Важно о ключе

Ключ хранится локально в настройках приложения. Это приемлемо только для личного тестирования: ключ, встроенный в APK или сохранённый на устройстве, потенциально можно извлечь. Для публичного распространения нужен собственный сервер-посредник.

## Официальная документация

- https://developers.sber.ru/docs/ru/gigachat/individuals-quickstart
- https://developers.sber.ru/docs/ru/gigachat/api/reference/rest/gigachat-api
