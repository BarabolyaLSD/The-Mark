# The-Mark — Лованки

Android-застосунок для міської гри «Лованки» у реальному часі.

## Поточні можливості

- Створення онлайн-сесії з випадковим 6-символьним ключем.
- Приєднання до сесії за ключем.
- Генерація QR-коду для запрошення.
- Сканування QR-коду через Google Code Scanner.
- Список гравців оновлюється в реальному часі через Cloud Firestore.
- Анонімна авторизація гравців через Firebase Authentication.

## Налаштування Firebase (обов’язково для онлайн-гри)

1. Створи Firebase project у Firebase Console.
2. Додай Android app з package name `ua.lovanky.app`.
3. Увімкни **Authentication → Sign-in method → Anonymous**.
4. Створи Cloud Firestore database.
5. Опублікуй правила з файлу `firestore.rules` у Firestore Rules.
6. Візьми Web API key, Android App ID, Project ID і Sender ID з налаштувань Firebase project.
7. Для локальної збірки додай у кореневий `gradle.properties`:

```properties
FIREBASE_API_KEY=your_web_api_key
FIREBASE_APP_ID=your_android_app_id
FIREBASE_PROJECT_ID=your_project_id
FIREBASE_SENDER_ID=your_sender_id
```

Для GitHub Actions додай ці самі значення як repository secrets з назвами `FIREBASE_API_KEY`, `FIREBASE_APP_ID`, `FIREBASE_PROJECT_ID`, `FIREBASE_SENDER_ID`. CI передасть їх Gradle без запису секретів у репозиторій.

Без цих параметрів APK збирається, але створення та приєднання до онлайн-сесій не працюватимуть.

## Технічний стан

- Kotlin, Android, Jetpack Compose.
- Firebase Authentication + Cloud Firestore для лобі.
- Google ML Kit Code Scanner для QR.
- ZXing для генерації QR.
- BLE foreground service — початковий транспортний прототип.

## Що ще не реалізовано

- Повний життєвий цикл гри (старт/завершення/повторне підключення).
- Серверна атомарна передача мітки з блокуванням повернення попередньому ловцеві.
- BLE-перевірка близькості між учасниками.
- Push-повідомлення про передачу мітки.

BLE RSSI не гарантує точного вимірювання відстані. Виявлення пристрою саме по собі не повинно передавати мітку.