# Touch VR

Клиент Torsher для Meta Quest 3. Открывает каталог в окне Horizon OS. Во время воспроизведения кнопка «Кинотеатр» переносит плоский фильм на виртуальный экран OpenXR. Подключение идёт напрямую со шлема к серверу Torsher. Для просмотра не нужен компьютер.

[Скачать установочный пакет и макет](https://github.com/onedering/torsher-touch/releases/tag/vr-v1.12.0-001)

## Первый просмотр

1. Установи Touch VR на Quest как отдельный APK. Пакет `local.torsher.touch.vr` хранит настройки и авторизацию отдельно от Touch и Touch TV.
2. Укажи адрес своего сервера Torsher и выбери профиль. Разрешения определяет сервер. Открой карточку, затем выбери источник.
3. Во время просмотра нажми «Кинотеатр». Если кнопки скрылись, коснись экрана лучом. Выбери «Экран» для изменения размера или центрирования перед собой.
4. Для перемещения наведи контроллер на экран и зажми боковую кнопку Grip. Во время захвата стик меняет масштаб. Отпусти Grip для фиксации. При поддержке отслеживания рук указатель и щипок позволяют нажимать кнопки.
5. Нажми «Обзор» для просмотра карточек. Переход к другой карточке завершает текущий просмотр после подтверждения. Команда возврата к панели закрывает пространство OpenXR.

Первая версия рассчитана на прямоугольное видео. Режимы VR180, 360°, стереопары и привязка экрана к стенам пока отсутствуют. Отдельно проверь на шлеме читаемость субтитров, качество HDR и переход в кинотеатр. Для сравнения используй один и тот же файл и звуковую дорожку в окне и в кинотеатре.

## Макет

Открой скачанный Touch-VR-Demo.html в браузере. Внутри вымышленные фильмы и иллюстрации. Плеер имитирует течение времени. Перетаскивай изображение мышью, используй пробел для паузы, стрелки для перемотки и Escape для возврата. В приложении каталог и плеер используют реальные данные Torsher. Раскладка кнопок может отличаться от макета.

## Сборка

Для отдельного варианта нужны Android NDK 28.2.13676358 и CMake 3.22.1. Остальные требования описаны в [CONTRIBUTING](../../CONTRIBUTING.md). Команды для сборочного ПК и CI приведены в [quest.yml](../../.github/workflows/quest.yml). Ключи подписи в репозиторий не входят.

~~~sh
./gradlew -PtouchVr=true :app:assembleVr :app:lintVr :app:check
CHROME=/path/to/chrome python3 -B tests/vr_demo.py Touch-VR-Demo.html
~~~

В режиме кинотеатра один Media3 ExoPlayer передаёт изображение в Android Surface через OpenXR. В отдельном слое остаются управление и субтитры. Обработка ввода рук происходит на устройстве. Сервер получает команды плеера, как при обычном просмотре. [Политика конфиденциальности](../../PRIVACY.md).

## English

Touch VR is a standalone Meta Quest 3 client for an existing Torsher server. Connect in the Horizon OS panel, select a profile and play a title. Choose **Cinema** during playback. Use **Screen** to resize or recenter, or hold Grip and move the controller. Move the stick while holding Grip to adjust scale. **Browse** lets you explore the catalog without immediately stopping playback. Opening another title requires confirmation.

This version targets rectangular video. Physical headset playback, color, input and subtitle placement still need device validation. The offline HTML prototype uses illustrated scenes and simulated playback. The APK uses your Torsher catalog. [Privacy](../privacy-en.md).
