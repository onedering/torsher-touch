# Touch VR

Клиент Torsher для Meta Quest 3. Открывает каталог в окне Horizon OS. Во время воспроизведения кнопка «Кинотеатр» переносит плоский фильм на виртуальный экран OpenXR. Подключение идёт напрямую со шлема к серверу Torsher. Для просмотра не нужен компьютер.

[Скачать установочный пакет и макет](https://github.com/onedering/torsher-touch/releases/tag/vr-v1.12.0-002)

## Первый просмотр

1. Установи Touch VR на Quest как отдельный APK. Пакет `local.torsher.touch.vr` хранит настройки и авторизацию отдельно от Touch и Touch TV.
2. Укажи адрес своего сервера Torsher и выбери профиль. Разрешения определяет сервер. Открой карточку, затем выбери источник.
3. Во время просмотра нажми «Кинотеатр». Если кнопки скрылись, коснись экрана лучом. Выбери «Экран» для изменения размера или центрирования перед собой.
4. Для перемещения наведи контроллер на экран и зажми боковую кнопку Grip. Во время захвата стик меняет масштаб. Отпусти Grip для фиксации. При поддержке отслеживания рук указатель и щипок позволяют нажимать кнопки.
5. Нажми «Обзор» для просмотра карточек. Переход к другой карточке завершает текущий просмотр после подтверждения. Команда возврата к панели закрывает пространство OpenXR.

## Формат видео

В кинотеатре открой **Экран → Формат видео**. Автоматический режим учитывает разметку видео, которую получил Media3, а при её отсутствии ищет обозначения в доступном имени файла. Размер кадра сам по себе не включает 3D или панораму. Если сервер перекодировал видео и метаданные исчезли, выбери формат вручную.

| Как выглядит исходный кадр | Что выбрать |
| --- | --- |
| Обычный фильм | Плоский или изогнутый экран, моно |
| Картинки рядом | Горизонтальная стереопара (SBS) |
| Одна картинка над другой | Вертикальная стереопара (OU) |
| Равнопромежуточная развёртка передней полусферы или всей сферы | Панорама 180° или 360°, затем моно или стереопара |

Если ракурс сжат по горизонтали или вертикали, выбери половинную упаковку. Если пропорции одного ракурса уже правильные, выбери полную. При обратной глубине поменяй ракурсы местами. Для панорамы кнопка «Передо мной» задаёт центр. Проекция зависит от расширений OpenXR в шлеме.

Для файлов библиотеки и раздач выбор сохраняется в текущем локальном аккаунте. «Сбросить на авто» удаляет его. Для комнат и временных источников выбор действует в текущем сеансе. Плеер не преобразует обычное видео в объёмное. Форматы с произвольной сеткой VR180, FishEye, кубическая проекция и привязка экрана к стене пока не поддерживаются. На физическом Quest ещё требуется проверить ракурсы, контроллеры, HDR и субтитры.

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

Choose **Cinema → Screen → Video format**. Use Flat or Curved for movies and 180° or 360° for equirectangular panoramas. Select SBS for side-by-side video or OU for over/under. Select Half for squeezed views and Full for views stored at their original aspect ratio. Swap eyes if depth is reversed. The headset only shows supported options. Automatic detection uses Media3 metadata and available filename markers. Manual choices follow library and torrent files per server and local account. Reset to automatic clears the override. Room and add-on choices are temporary.

The player does not convert 2D to 3D. Custom VR180 meshes, fisheye, cube maps and wall anchoring are not supported. Physical headset playback, color, input and subtitle placement still need device validation. The offline HTML prototype uses illustrated scenes and simulated playback. The APK uses your Torsher catalog. [Privacy](../privacy-en.md).

## References

The [tucaVR format detector](https://github.com/BGLuis/tucaVR/blob/main/rust/media-logic/src/format3d.rs) and [stereo sampling](https://github.com/BGLuis/tucaVR/blob/main/native/shaders/vulkan/stereo.frag) informed the Kotlin detection rules and OpenXR per-eye rectangles. [MIT notice](../../app/src/vr/assets/licenses/tucaVR-MIT.txt). The player uses AndroidX Media3 and Khronos OpenXR. No external video player or second decoder is required.
