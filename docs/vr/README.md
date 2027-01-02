# Torsher Virtual Touch

Клиент Torsher для Meta Quest 3 и 3S. Открывает каталог в окне Horizon OS. Во время воспроизведения кнопка «Кинотеатр» переносит видео на виртуальный экран OpenXR. Подключение идёт напрямую со шлема к серверу Torsher. Для просмотра не нужен компьютер.

[Скачать Touch-VR-1.12.0-007.apk](https://github.com/onedering/torsher-touch/releases/download/v1.12.0-007/Touch-VR-1.12.0-007.apk) · [Общий выпуск 1.12.0-007](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-007)

## Установка и обновление

Установи APK на Quest. В списке приложений он появится под именем **Torsher Virtual Touch**. Если установлен Touch VR 1.12.0-002, один раз установи новый APK вручную поверх старой версии. У обеих версий пакет `local.torsher.touch.vr`, поэтому при обновлении вход и настройки сохраняются.

Дальше открой **Профиль → О программе → Обновить приложение**. Нажми «Проверить обновления» и «Скачать обновление». Клиент скачивает APK для Quest с GitHub. При установке подтверди действие в системном диалоге. При первом обновлении система может запросить разрешение на установку из приложения.

## Первый просмотр

1. Укажи адрес своего сервера Torsher и выбери профиль. Разрешения определяет сервер. Открой карточку, затем выбери источник.
2. Обычный фильм открывается в окне. Нажми «Кинотеатр» для перехода в OpenXR. Распознанные панорамы и стереопары переходят туда автоматически. После ручного выхода повторного перехода для того же источника не будет.
3. Для перемещения наведи контроллер на экран и зажми боковую кнопку Grip. Во время захвата стик меняет масштаб. Отпусти Grip для фиксации. При поддержке отслеживания рук указатель и щипок позволяют нажимать кнопки.
4. Нажми «Обзор» для просмотра карточек. Переход к другой карточке завершает текущий просмотр после подтверждения. Команда возврата к панели закрывает пространство OpenXR.

## Поиск 3D

В **3D и VR → Кино 3D** к 12 фильмам и мультфильмам из 3D-проката добавляется полка «Новое с меткой 3D в TMDB». Её состав обновляется при повторном открытии через час. Листай полку вправо, чтобы получить следующую страницу. Метку в TMDB проставляют участники базы, поэтому в подборку могут попасть короткометражки и фильмы без стереоверсии.

Пока полка открыта, приложение постепенно проверяет источники видимых фильмов. **SBS** означает два ракурса рядом, **OU** один над другим. **3D** означает, что в названии источника указан объёмный формат без однозначной раскладки. Метки основаны на названиях. Наличие раздающих и корректность самого файла не гарантированы. Пустая обложка без метки может означать, что фильм ещё не проверяли.

Для поиска сразу выбери постер и нажми **Найти 3D-источники**. Совпадения из ручного и автоматического поиска попадают на полку «Фильмы с 3D-источниками». Приложение хранит метки сутки. В гостевом режиме доступна карточка фильма без поиска раздач.

Если видишь две картинки рядом, открой фильм в Touch VR на Quest. В обычном браузере виден весь упакованный кадр. Для файла с пометкой FullSBS3D автоматически выбирается полная горизонтальная стереопара. Если название недоступно, открой «Кинотеатр → Экран → Формат видео». Выбери «Горизонтальная (SBS)» и «Полная». При обратной глубине включи «Поменять ракурсы местами». Эта настройка не отражает изображение зеркально.

Если весь плеер, включая кнопки, вверх ногами, на совместимых Quest действует общая коррекция для Android-поверхностей. Чтобы изменить её, выйди из кинотеатра в обычное окно во время просмотра. Нажми по экрану, переключи **Переворот VR по вертикали** под кнопкой «Кинотеатр» и снова войди в кинотеатр. Настройка сохраняется на устройстве. Переключатель появляется после первого входа в OpenXR с поддержкой вертикального отражения.

Если перевёрнут только фильм, в том же меню открой **Ориентация видео**. При перепутанных верхе и низе выбери «Отразить по вертикали», если шлем поддерживает этот режим. Если верх и низ, левая и правая стороны одновременно поменялись местами, выбери «Повернуть на 180°». «Исходная» отменяет коррекцию. Меню плеера сохраняет ориентацию.

Вкладки **VR180** и **360°** читают домашние видео и полку файлов без привязки к тайтлу, которую отдаёт сервер. Для поиска панорам в этих вкладках используй явные метки в именах, например `Coast.VR180.SBS.mp4` или `City.VR360.mp4`. Стереопара описывает расположение двух ракурсов, а 180° и 360° задают охват панорамы. У панорамы может быть и один ракурс.

Открой источники в карточке или плеере и нажми **3D**. Фильтр оставит в текущей выдаче варианты с пометками 3D, 3Д, «стереопара», SBS, OU, Top/Bottom и похожими обозначениями. Результаты без пометки могут не попасть в список. Нажми **3D** ещё раз, чтобы увидеть все варианты. Фильтр не меняет формат воспроизведения.

## Формат видео

Для прямоугольного фильма режим **На весь обзор** заполняет поле зрения обоих глаз. Края можно увидеть поворотом головы. **Весь кадр** вписывает изображение целиком. В обоих режимах пропорции сохраняются, а размер вычисляется при центрировании. Для ручного изменения масштаба выбери плоский или изогнутый экран. Нажми «Передо мной», чтобы обновить центр после смены положения.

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

Скачай [index.html](index.html) и открой в браузере. Внутри вымышленные фильмы и иллюстрации. Плеер имитирует течение времени. Перетаскивай изображение мышью, используй пробел для паузы, стрелки для перемотки и Escape для возврата. В приложении каталог и плеер используют реальные данные Torsher. Раскладка кнопок может отличаться от макета.

## Сборка

Для варианта Quest нужны Android NDK 28.2.13676358 и CMake 3.22.1. Порядок сборки и проверок описан в [CONTRIBUTING](../../CONTRIBUTING.md).

В режиме кинотеатра один Media3 ExoPlayer передаёт изображение в Android Surface через OpenXR. В отдельном слое остаются управление и субтитры. Обработка ввода рук происходит на устройстве. Сервер получает команды плеера, как при обычном просмотре. [Политика конфиденциальности](../../PRIVACY.md).

## English

Open **3D & VR → 3D Movies**. The original 12 theatrical releases are joined by a paged TMDB keyword shelf. While browsing, Touch checks visible titles one at a time. SBS means side by side, OU means over/under, and 3D indicates a source with unspecified layout. Labels come from source names and expire in 24 hours. Choose **Find 3D Sources** to check immediately. Ordinary browsers may display both halves of a packed frame. On Quest, FullSBS3D filenames select full-width horizontal stereo. Quest applies vertical correction to the whole player on supported runtimes. After leaving immersive mode, tap the video in the regular panel and use **Flip VR player vertically** to override it, then re-enter Cinema. If only the video is upside down, use **Screen → Video format → Video orientation**. Choose **Flip vertically** where supported or **Rotate 180°** if both axes are inverted. Choose **Original** to undo the correction. The **VR180** and **360°** tabs look for explicit panorama markers in home videos and unassigned files.

Detected stereo pairs and panoramas open in OpenXR automatically. **Fill view** covers the field of view of both eyes. Turn your head to see the edges or select **Fit frame** to see the whole movie at once. Both modes preserve aspect ratio and use the position at recentering. Use Flat or Curved to adjust the screen size manually.

Use **3D** in the title or player source picker to filter current results by stereo markers such as 3D, SBS, OU and Top/Bottom. Unmarked sources may be missed. Tap again to show all sources. This filter leaves playback format unchanged.

Download the [Quest APK](https://github.com/onedering/torsher-touch/releases/download/v1.12.0-007/Touch-VR-1.12.0-007.apk) from the shared v1.12.0-007 release. Sideload it over Touch VR 1.12.0-002 once to keep your sign-in and settings. Horizon OS lists the app as **Torsher Virtual Touch**. For later releases, open **Profile → About → Update app**, download the update and confirm installation in the system dialog.

Connect to your Torsher server in the Horizon OS panel, select a profile and play a title. Choose **Cinema** during playback. Use **Screen** to resize or recenter, or hold Grip and move the controller. Move the stick while holding Grip to adjust scale. **Browse** lets you explore the catalog without immediately stopping playback. Opening another title requires confirmation.

Choose **Cinema → Screen → Video format**. Use Flat or Curved for movies and 180° or 360° for equirectangular panoramas. Select SBS for side-by-side video or OU for over/under. Select Half for squeezed views and Full for views stored at their original aspect ratio. Swap eyes if depth is reversed. The headset only shows supported options. Automatic detection uses Media3 metadata and available filename markers. Manual choices follow library and torrent files per server and local account. Reset to automatic clears the override. Room and add-on choices are temporary.

The player does not convert 2D to 3D. Custom VR180 meshes, fisheye, cube maps and wall anchoring are not supported. Physical headset playback, color, input and subtitle placement still need device validation. The offline HTML prototype uses illustrated scenes and simulated playback. The APK uses your Torsher catalog. [Privacy](../privacy-en.md).

## References

The [tucaVR format detector](https://github.com/BGLuis/tucaVR/blob/main/rust/media-logic/src/format3d.rs) and [stereo sampling](https://github.com/BGLuis/tucaVR/blob/main/native/shaders/vulkan/stereo.frag) informed the Kotlin detection rules and OpenXR per-eye rectangles. [MIT notice](../../app/src/vr/assets/licenses/tucaVR-MIT.txt). The player uses AndroidX Media3 and Khronos OpenXR. No external video player or second decoder is required.
