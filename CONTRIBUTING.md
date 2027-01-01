# Участие в разработке

Для ошибок и предложений используй [шаблоны Issues](https://github.com/onedering/torsher-touch/issues/new/choose). Перед публикацией убери адрес сервера, учётные данные, коды привязки и личную информацию. Для уязвимостей действуют [отдельные рекомендации](SECURITY.md).

## Сборка

Нужны JDK 21, Android SDK Platform 37.2, Build Tools 37.0.0 и Platform Tools. Задай путь к SDK через `ANDROID_HOME` или `sdk.dir` в локальном файле `local.properties`. В проект входит Gradle Wrapper.

```sh
git clone https://github.com/onedering/torsher-touch.git
cd torsher-touch
./gradlew :app:check :app:lintTvPreview :app:assemblePreview :app:assembleTvPreview
```

В Windows используй `gradlew.bat`. Мобильный APK находится в `app/build/outputs/apk/preview/app-preview.apk`, телевизионный в `app/build/outputs/apk/tvPreview/app-tvPreview.apk`. Имена вариантов Gradle сохранены для совместимости. В обоих вариантах отладка отключена. Для обновления поверх установленного приложения требуется та же подпись. Локальная сборка использует тестовый ключ среды сборки.

Для Quest дополнительно установи NDK 28.2.13676358 и CMake 3.22.1. Запусти отдельно `./gradlew -PtouchVr=true :app:assembleVr :app:lintVr`. Получится неподписанный `app/build/outputs/apk/vr/app-vr-unsigned.apk`. Сборка без параметра `touchVr` исключает OpenXR из зависимостей телефона и ТВ.

Для подписанной сборки `:app:assembleRelease` задай переменные `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` и `ANDROID_KEY_PASSWORD`. Храни ключ и значения переменных за пределами репозитория.

## Локальные проверки

При первом запуске Robolectric загружает среду Android 15 (API 35). Для проверки экрана выбора аккаунтов используй `./gradlew :app:testDebugUnitTest --tests '*AccountChooserTest'`. Для сравнения с изображениями в `app/src/test/resources/visual` выбери `'*VisualRegressionTest'`. Для проверки имён, порядка версий и подписи запусти `python3 -B tests/test_preview.py`.

На эмуляторе Android 15 запускай `./gradlew :app:connectedDebugAndroidTest`. Тесты потокового видео используют синтетические файлы и локальный HTTP-сервер. Для замера другого ролика помести данные в закрытый кэш пакета `local.torsher.touch.debug` под именами `bench/fixture.mkv`, `bench/playlist.m3u8` и `bench/segment.ts`. Обе версии должны содержать как минимум восемь секунд видео с перемоткой. После установки тестовых APK запусти

```sh
adb shell am instrument -w -e class app.torsher.androidtv.PlaybackDeviceTest#playMkvThenHlsOnTheSameSurface -e playbackBench true local.torsher.touch.debug.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s PlaybackDeviceTest:I
```

Ключ `-e playbackMode direct` или `-e playbackMode hls` выбирает один режим. Сопоставляй первый кадр, продвижение воспроизведения, запас буфера, память и пропущенные кадры. Результаты эмулятора зависят от его программного декодера.

## Нумерация Touch

В [app/build.gradle.kts](app/build.gradle.kts) задай `productVersion` и `installationCode`. Первая часть версии обозначает базу Torsher, три цифры после дефиса обозначают сборку Touch. После адаптации под следующую версию Torsher начни с `001`. Увеличивай `installationCode` для каждого нового выпуска, включая беты. Все три платформы получают одно значение. Счётчик Android продолжает расти после смены базы.

| Тег | APK телефона или планшета | Канал |
|---|---|---|
| `v1.11.0-001` | `Torsher-Touch-1.11.0-001.apk` | Стабильный |
| `v1.11.0-002-beta1` | `Torsher-Touch-1.11.0-002-beta1.apk` | Бета |
| `v1.11.0-002` | `Torsher-Touch-1.11.0-002.apk` | Стабильный |
| `v1.12.0-001` | `Torsher-Touch-1.12.0-001.apk` | Новая база |

У ТВ используется префикс `Torsher-Touch-TV-`, у Quest с версии 1.12.0-005 добавлен `Touch-VR-` в общий выпуск. Номера беты от 1 до 98 указывай без начальных нулей. Для выпуска на GitHub собери все три варианта с прежней подписью. Скачай предыдущий комплект из Releases в `downloads` для сверки с манифестом и подготовь файлы в новом каталоге.

```sh
python3 -B tests/preview.py --stage ../touch-1.12.0-005 --signed-vr ../Touch-VR-1.12.0-005.apk
```

Скрипт проверяет подписи и возрастание версии трёх приложений. Добавь описание на русском и английском в CHANGELOG.md, скопируй новые APK в локальный каталог `downloads` и добавь три строки в `downloads/SHA256SUMS.txt`. Соблюдай порядок файлов от телефона к ТВ и затем к Quest. Выполни `python3 -B tests/preview.py`.

Ветка `release-apks` содержит только подписанные APK предыдущей и новой версий. Обнови её перед отправкой манифеста в main. В основной ветке хранятся исходники, тесты и контрольные суммы. CI проверяет оба комплекта, сравнивает содержимое новых APK со сборкой из исходников и запускает эмулятор. Публикация использует проверенную ревизию `release-apks`. Готовые пакеты доступны в [Releases](https://github.com/onedering/torsher-touch/releases). Только стабильный выпуск получает статус Latest.

## Проверка на устройстве

Проверь сценарии, которых касается изменение.

- Привязка по коду и возврат из панели к витрине.
- Поиск кириллицей, свайпы по карточкам и вертикальная прокрутка.
- Запуск серии, звук, субтитры, пауза, перемотка и возврат после сворачивания.
- Поворот экрана, системная клавиатура и выбор файла в панели.
- Повторный запуск и смена адреса сервера.

## Pull request

Опиши проблему, изменения и результат проверки. Укажи версии Android, WebView и Torsher для проверенных устройств. Если запускались только автоматические тесты, отметь это. Для изменений интерфейса пригодится снимок экрана без личных данных.

Проект распространяется по [AGPL-3.0](LICENSE). Сохраняй сведения об авторах и лицензиях сторонних компонентов.
