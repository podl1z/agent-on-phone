# Проверка сборки

Требуются JDK 17 и Android SDK 36. Запусти из корня проекта в PowerShell.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
```

Сборка release подписывается при наличии локального ключа разработчика. Для тестов опубликованной версии скачай подписанные APK из релизов. Тестовый APK и инструментальные проверки используют отдельный пакет с суффиксом .debug.

## Проверки на Android

Используй только отдельный чистый эмулятор с Google APIs, Chrome, системными часами и экранной клавиатурой. Убедись, что в нём нет личных данных. Тест создаёт таймер, открывает браузер с тестовым маршрутом, сохраняет фиктивные данные и снимки интерфейса. Параметры journey и phone включают эти сценарии явно.

```powershell
adb devices
$env:ANDROID_SERIAL = "emulator-5570"   # замени на серийный номер тестового AVD
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
$runner = 'dev.phone.agent.debug.test/androidx.test.runner.AndroidJUnitRunner'
adb install -r artifacts/Agent-on-Phone-0.1.0.apk
adb shell am instrument -w -e class dev.phone.agent.FlowTest -e journey dev.phone.agent $runner
adb install -r artifacts/Agent-on-Phone-0.1.1.apk
adb shell am instrument -w -e class 'dev.phone.agent.PhoneTest#upgrade' -e phone emulator $runner
```

Сначала проверяются локальное хранение и изоляция профилей, тестовый вход и ответ GPT, передаваемые Android параметры и сценарий от первого запуска до повторного открытия истории. Проверка upgrade должна увидеть старые чаты и память. Самостоятельно можно прогнать FlowTest на чистой установке 0.1.1. Живой аккаунт для этого не используется.

## Приложения и голос

На тот же AVD установи [официальный APK Telegram](https://telegram.org/android) с пакетом org.telegram.messenger.web без входа. Для двух других приложений скрипт собирает пустые экраны с реальными названиями ярлыков и отдельными идентификаторами dev.phone.agent.fixture.*. Нужны Build Tools 35.0.0, ANDROID_HOME и обычный отладочный ключ Android.

```powershell
.\tools\Install-TestLaunchers.ps1 -Serial $env:ANDROID_SERIAL
foreach ($test in @('keyboard','apps','rememberChoice','diagnostics')) {
    adb shell am instrument -w -e class "dev.phone.agent.PhoneTest#$test" -e phone emulator $runner
}
```

Проверь строку OK в конце каждого запуска. В тесте apps проверяется пакет, который оказался на экране. В rememberChoice выбор должен сохраниться после остановки приложения, затем тест удаляет привязку. Для diagnostics нужна системная служба com.google.android.tts. Тест выдаёт агенту разрешение на микрофон, проверяет диагностику, открывает и отменяет окно распознавания, возвращает режим «Авто».

В релизной проверке на эмуляторе отдельно подменялась служба Android тестовым провайдером. При отказе с кодом 9 и выданном разрешении агент должен перейти к следующему режиму. Когда служба возвращает текст «Открой пожалуйста хсе апп икс», открывается тестовый ярлык ВШЭ. Реальный звук и ограничения конкретной прошивки проверяются [на телефоне](ORIGINOS.md).

## Быстрый вызов в 0.2.0-alpha.1

На выделенном эмуляторе Android 15 или 16 с тестовым профилем из предыдущих шагов установи подписанную альфу поверх 0.1.1. Нужны экранная клавиатура Gboard, «Часы» Google, Telegram с сайта без входа, системное распознавание Google и сохранённый тестовый факт «Имя: Саша». Выбери «Авто» в настройках голоса. Для quickVoice выдай агенту доступ к микрофону на тестовом AVD, как в diagnostics. Иначе Android может открыть запрос разрешения поверх окна распознавания. Убедись, что остались прежние диалоги. Устанавливай debug и androidTest из той же ветки. Эти тесты меняют данные эмулятора.

```powershell
adb install -r artifacts/Agent-on-Phone-0.2.0-alpha.1.apk
foreach ($test in @('previewAndDiagnostics','panelSharesState','dismissAndReopen','quickActions','quickVoice')) {
    adb shell am instrument -w -e class "dev.phone.agent.FloatingTest#$test" -e floating emulator $runner
}
```

Проверяются вызов из меню и диагностика, сохранение черновика и истории, переход в полный чат, отмена выбора приложения, открытие Telegram и возврат в «Часы». В quickVoice тест открывает и отменяет окно распознавания. Фактическое качество диктовки проверяется на телефоне.

Затем включи «Плавающую планету» в «Быстром вызове», разреши показ поверх приложений и выйди на рабочий стол.

```powershell
adb shell am instrument -w -e class 'dev.phone.agent.FloatingTest#draggablePlanet' -e floating emulator $runner
```

Тест перемещает планету к противоположному краю, открывает чат и проверяет восстановление позиции при закрытии. Отдельно проверь отключение удержанием, отзыв разрешения, уведомление, ярлык, плитку без разрешения на наложения и запуск после перезагрузки с согласия пользователя. Принудительная остановка Android и обычная перезагрузка — разные сценарии.

## Голосовой диалог

Только на отдельном тестовом AVD с вымышленными данными и локальным режимом без аккаунтов. Установи подписанное приложение, debug и androidTest из ветки голосового диалога. Для сценария с Telegram используй эмулятор Android 8, 15 или 16 с системными «Часами», установленным Telegram с сайта (`org.telegram.messenger.web`) и режимом «Авто». Запиши текущие значения `voice_recognition_service` и `tts_default_synth` на случай аварийного прерывания теста.

```powershell
adb shell settings get secure voice_recognition_service
adb shell settings get secure tts_default_synth
.\tools\Install-VoiceFixture.ps1 -Serial $env:ANDROID_SERIAL
adb shell am instrument -w -e dialog emulator -e class 'dev.phone.agent.FlowTest#dialogTimerFollowUp' $runner
adb shell am instrument -w -e dialog emulator -e floating emulator -e class 'dev.phone.agent.FloatingTest#conversation' $runner
```

Первая проверка разбирает две реплики в debug и проверяет, что агент подготовил таймер на 600 секунд. Она не запускает «Часы». Вторая работает через интерфейс подписанного приложения. Она временно меняет речевые службы тестового Android, выдаёт разрешения на микрофон, сохраняет снимки интерфейса и вызывает Telegram без входа. Тест возвращает прежние системные службы в `finally` и ставит режим «Авто». После теста сверь настройки и удали только тестовую службу командой `adb uninstall dev.phone.agent.fixture.voice` на этом AVD.

Речевой стенд передаёт заранее заданные фразы и тишину вместо звука. Проверяет паузу, «Стоп», отсутствие речи, ошибку и прерывание озвучки, закрытие окна, уточняющий вопрос и повторный запуск распознавания. Отдельно нужны реальный микрофон и русский голос на телефоне. Стенд не входит в APK приложения.
