# История изменений

## [1.12.0-007](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-007) · 2 января 2027

### Русский

- **Кино 3D на Quest.** К стартовым фильмам добавилась полка с новинками по метке 3D в TMDB. Следующая страница загружается при прокрутке.
- **Метки на обложках.** SBS означает ракурсы рядом, OU один над другим. Если в названии источника указано только 3D, раскладка остаётся неизвестной. Приложение проверяет видимые фильмы по одному, до четырёх автоматических поисков за десять минут на сервер с одного устройства. Найденные форматы сохраняются на сутки.
- **Воспроизведение.** Touch VR распознаёт слитные обозначения вроде H264FullSBS3D и повторно читает имя файла, если оно появилось с задержкой. При разделении кадра по глазам учитывается размер изображения, сообщённый OpenXR. В обычном браузере видны обе половины.
- **Перевёрнутый плеер.** На совместимых Quest включена коррекция по вертикали для фильма и меню вместе. Отключить её можно в обычном окне после выхода из кинотеатра. В «Кинотеатр → Экран → Формат видео → Ориентация видео» можно повернуть фильм на 180° или отразить по вертикали на совместимом шлеме. Глубину и ориентацию ещё нужно проверить на физическом Quest.
- Установи **Touch-VR** для Quest, **Torsher-Touch** для телефона или планшета, **Torsher-Touch-TV** для Android TV поверх предыдущей версии. Изменения этого выпуска относятся к Quest. Сервер Torsher 1.12.0 обновлять не требуется. [Руководство](https://github.com/onedering/torsher-touch/blob/v1.12.0-007/docs/vr/README.md)

### English

- **3D Movies on Quest.** A new shelf adds recent titles tagged 3D on TMDB alongside the original collection. Scroll to load another page.
- **Poster badges.** SBS means side by side and OU means over/under. A plain 3D label means the source name does not specify a clear layout. Touch checks visible titles one at a time, with up to four automatic searches per server per device in ten minutes. Matches are cached for 24 hours.
- **Playback.** Touch VR recognizes joined tags such as H264FullSBS3D and retries late file headings. Per-eye cropping uses the image dimensions reported by OpenXR when available. Regular browsers still show both halves.
- **Upside-down player.** On supported Quest headsets, the video and controls receive a vertical correction together. You can turn it off in the regular panel after leaving Cinema. Choose **Cinema → Screen → Video format → Video orientation** to rotate the video 180° or flip it vertically on supported headsets. Depth and orientation need confirmation on a physical Quest.
- Install **Touch-VR** for Quest, **Torsher-Touch** for phones and tablets or **Torsher-Touch-TV** for Android TV over the previous version. Changes target Quest. No server update is required for Torsher 1.12.0. [Guide](https://github.com/onedering/torsher-touch/blob/v1.12.0-007/docs/vr/README.md#english)

## [1.12.0-006](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-006) · 2 января 2027

### Русский

- **Для всех устройств.** При первом запуске логотип плавно исчезает. У основных кнопок появился мягкий золотой градиент. Обложки увеличиваются при наведении, фокусе пульта или касании.
- **Quest → 3D и VR.** В «Кино 3D» собраны 12 фильмов и мультфильмов, выходивших в объёмном формате. Выбери постер и нажми «Найти 3D-источники». После возврата фильмы с найденными по названию стереоверсиями попадают на отдельную полку. Для снятия фильтра нажми «3D» в списке источников.
- **Весь обзор или весь кадр.** Распознанные стереопары SBS и OU открываются в OpenXR с сохранением пропорций. Поверни голову, чтобы увидеть края, или выбери «Экран → Формат видео → Весь кадр». Обычный кинотеатр остаётся доступен.
- **VR180 и 360°.** Отдельные вкладки показывают панорамы из доступных домашних видео и файлов без привязки к тайтлу. Тип панорамы определяется по метке в имени файла. [Руководство для Quest](https://github.com/onedering/torsher-touch/blob/v1.12.0-006/docs/vr/README.md)
- Для телефона и планшета выбери **Torsher-Touch**, для телевизора **Torsher-Touch-TV**, для Quest 3 и 3S **Touch-VR**. Обновлять сервер Torsher 1.12.0 не требуется. Глубину, поля зрения и управление в физическом шлеме ещё нужно проверить.

### English

- **All devices.** A brief logo fade on cold launch, a soft gold gradient on primary buttons and smooth poster zoom on hover, remote focus or touch.
- **Quest → 3D & VR.** The 3D Movies collection includes 12 theatrical 3D releases. Select a poster and choose **Find 3D Sources**. Films with stereo markers in the results appear on a separate shelf when you return. Tap **3D** in the picker to see all sources.
- **Fill view or Fit frame.** Recognized SBS and over/under pairs open in OpenXR with the per-eye aspect ratio preserved. Turn your head to see the edges, or choose **Screen → Video format → Fit frame** to see the entire picture. Cinema mode remains available.
- **VR180 and 360°.** Separate tabs show panoramas identified by filename markers in accessible home videos and unassigned library files. [Quest guide](https://github.com/onedering/torsher-touch/blob/v1.12.0-006/docs/vr/README.md#english)
- Choose **Torsher-Touch** for phones and tablets, **Torsher-Touch-TV** for Android TV, or **Touch-VR** for Quest 3 and 3S. No server update is required for Torsher 1.12.0. Depth, field of view and spatial input still need verification on a physical headset.

## [1.12.0-005](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-005) · 1 января 2027

### Русский

- Один выпуск для трёх устройств. Выбери **Torsher-Touch-1.12.0-005.apk** для телефона или планшета, **Torsher-Touch-TV-1.12.0-005.apk** для Android TV или **Touch-VR-1.12.0-005.apk** для Meta Quest 3 и 3S. Сервер Torsher 1.12.0 менять не нужно.
- **Torsher Virtual Touch** сохраняет пакет и подпись Touch VR. Установи 005 вручную поверх 002 один раз. Следующие версии можно скачать через **Профиль → О программе → Обновить приложение**. В шлеме потребуется системное подтверждение.
- **3D на Quest.** В выборе источника нажми «3D», чтобы отобрать найденные раздачи с пометками 3D, SBS, OU или Top/Bottom в названии. Повторное нажатие вернёт весь список. Формат стереопары в кинотеатре задаётся отдельно. [Инструкция для Quest](https://github.com/onedering/torsher-touch/blob/v1.12.0-005/docs/vr/README.md)
- **Touch TV.** На нативной главной появились персональные рекомендации. Поиск, «Моё», подбор и карточки доступны с пульта. При возврате из карточки восстанавливается фокус. Для выбора источников и части настроек используется интерфейс сервера.
- **HyperHDR.** Добавлено восстановление захвата при пропуске сигналов кадра. Счётчики помогают отличить проблемы захвата от задержек отправки.
- На телефоне обновление доступно в разделе «Профиль → О программе», на ТВ в меню Touch. Все три клиента проверяют файл, пакет, версию и сертификат. Установку на реальном Quest, пространственный вывод и подсветку при 4K HDR на физическом ТВ ещё предстоит проверить.

### English

- One release for three devices. Choose **Torsher-Touch-1.12.0-005.apk** for phones and tablets, **Torsher-Touch-TV-1.12.0-005.apk** for Android TV, or **Touch-VR-1.12.0-005.apk** for Meta Quest 3 and 3S. No change to your Torsher 1.12.0 server is required.
- **Torsher Virtual Touch** keeps the original Touch VR package and signer. Install 005 manually over 002 once. For future releases, use **Profile → About → Update app** and confirm installation in the system dialog.
- **3D on Quest.** Tap 3D in the source picker to filter the current results by title markers such as 3D, SBS, OU or Top/Bottom. Tap again to restore the full list. Stereo playback format is a separate cinema setting. [Quest guide](https://github.com/onedering/torsher-touch/blob/v1.12.0-005/docs/vr/README.md#english)
- **Touch TV.** The native home screen now includes personal recommendations. Use the remote to search, browse your library and picks, and open details. Returning from a title restores focus. Source selection and some settings still use the server interface.
- **HyperHDR.** Capture can recover from missing frame signals. Counters help distinguish capture stalls from delivery delays.
- Update from Profile → About on mobile or the Touch menu on TV. All three clients check the download, package, version and signature. Headset installation, spatial output and 4K HDR lighting on a physical TV still need device testing.

## [1.12.0-004](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-004) · 1 января 2027

### Русский

- На телефоне до входа вместо пустой статистики доступна кнопка «Подключить устройство». После выхода из встроенной витрины Touch заново загружает сеанс, чтобы исключить возврат к данным предыдущего зрителя.
- Touch TV запрашивает удаление прежних карточек при смене аккаунта ещё до подключения к серверу. При сбое проверки профиля можно менять автопропуск, сохраняя настройки полок. Если кадр серии доступен только локально, приложение ищет публичную обложку.
- HyperHDR учитывает чередующиеся задержки захвата. Быстрые ответы на служебные команды больше не сокращают время ожидания кадра.
- Для обновления с 1.12.0-002 и новее выбери «Обновить приложение» в меню ТВ или в разделе «Профиль → О программе» на телефоне. На более ранних версиях установи соответствующий APK поверх приложения.
- Видимость полок зависит от лаунчера. Плавность 4K HDR и задержка подсветки на физическом ТВ требуют замеров.

### English

- On mobile, Connect device replaces empty statistics before sign-in. Touch reloads the session when leaving the original server interface to avoid restoring a previous viewer’s data.
- Touch TV requests removal of the previous account’s cards before connecting to the server. Skip settings can be changed without overwriting home screen preferences if profile verification fails. Episodes with local-only thumbnails can use public artwork.
- HyperHDR now detects intermittent capture stalls. Fast control replies no longer shorten the timeout for frame acknowledgements.
- From 1.12.0-002 or later, choose Update app in the TV menu or under Profile → About on mobile. For earlier versions install the matching APK over the existing app.
- Shelf visibility depends on the launcher. 4K HDR playback and lighting latency still need measurement on physical TVs.

## [1.12.0-003](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-003) · 1 января 2027

### Русский

- В Touch TV раздел «О приложении» показывает версию установленного клиента и автора адаптации onedering. Сведения о сервере Torsher и его авторе Антоне Решетове сохранены.
- С версии 1.12.0-002 выбери «Меню → Обновить приложение» на ТВ или «Профиль → О программе → Обновить приложение» на телефоне. Для более ранних версий установи APK поверх текущего.
- Отображение строки зависит от разметки витрины. Проверка на физическом ТВ остаётся открытой.

### English

- Touch TV’s About screen now shows the installed client version and credits onedering for the adaptation. Torsher server details and the original credit to Anton Reshetov remain visible.
- From 1.12.0-002, choose Menu → Update app on TV or Profile → About → Update app on mobile. For older builds install the APK over the existing app.
- The credit depends on the storefront layout. Verification on a physical TV is pending.

## [1.12.0-002](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-002) · 1 января 2027

### Русский

- **Обновления из приложения.** Установи APK своей платформы поверх предыдущего. Для следующих выпусков открой «Меню → Обновить приложение» на ТВ или «Профиль → О программе → Обновить приложение» на телефоне. Touch проверяет SHA-256, пакет, версию и подпись. Установку подтверждаешь в Android.
- **Главный экран Android TV.** В «Меню → Главный экран и плеер» можно разрешить показ незаконченных просмотров в общей строке и отдельного канала с подборкой. Обе полки по умолчанию выключены. Видимость зависит от лаунчера.
- **Плеер.** На ТВ появились кнопки паузы и перемотки по центру. Убрана обводка фокуса видеослоя. Заставки и титры можно пропускать автоматически, если сервер определил их границы. На телефоне и планшете работает перемотка по шкале. На обеих платформах автопереход умеет искать следующую серию по имени файла.
- **HyperHDR.** Добавлены подстройка под частоту кадров видео до 30 захватов в секунду и режим энергосбережения до четырёх. При пропусках кадров захват замедляется. Реальная частота зависит от телевизора и сети. После смены режима открой видео заново.

### English

- **In-app updates.** Install the APK for your device over your current version. For future releases open Menu → Update app on TV or Profile → About → Update app on mobile. Touch checks the digest, package, version and signing certificate. Android asks you to confirm installation.
- **Android TV home.** Under Menu → TV home & playback, opt into Continue watching and a separate Touch TV recommendations channel. Both are off by default. Visibility depends on the launcher.
- **Player.** Touch TV adds centered playback controls and hides the video focus outline. Optional intro and credits skipping uses markers supplied by the server. Mobile adds timeline scrubbing. Both platforms support file-based episode continuation.
- **HyperHDR.** Match film frame rate can follow up to 30 frames per second. Low-power mode caps sampling at four. Both back off when playback drops frames. Actual rates depend on your TV and network. Reopen the video after switching modes.

## 1.12.0-002-beta8

### Русский

- **ТВ, телефон и планшет.** Если Torsher не распознал серию, плеер ищет следующий видеофайл в той же раздаче после окончания просмотра. Учитываются настройка «Автопереход» и производственные коды вроде 1ACV03. При пропуске номера или нескольких вариантах следующей серии выбор остаётся за зрителем.
- **HyperHDR.** При нестабильном Wi-Fi Touch TV подстраивает время ожидания ответа, отбрасывает устаревшие кадры и повторяет попытку подключения по FlatBuffers после перехода на JSON. Приёмник может удерживать последний цвет до минуты, если соединение прервалось. При паузе или выходе плеер запрашивает отключение.
- Включена перемотка по шкале на телефоне из beta6. Нужна проверка на реальной раздаче и телевизоре.

### English

- **TV, phones and tablets.** When Torsher cannot identify an episode, the player looks for the next video in the same torrent at the end of playback. This respects Auto Next and recognizes production codes such as 1ACV03. A numbering gap or multiple matching editions leaves the choice to the viewer.
- **HyperHDR.** Touch TV adapts reply deadlines to Wi-Fi latency, drops stale samples and retries FlatBuffers after falling back to JSON. The receiver can hold the last color for up to one minute during interruptions. Pausing or exiting requests a release.
- Includes mobile timeline scrubbing from beta6. Playback with a real torrent and TV lighting still needs device testing.

## 1.12.0-002-beta7

### Русский

- **HyperHDR на ТВ.** При задержке захвата или передачи во время просмотра последний цвет может сохраняться до 60 секунд. Если HyperHDR очищает источник при обрыве связи, цвет может смениться раньше. При паузе или выходе Touch TV сразу запрашивает очистку своего источника.
- При сбое Touch TV повторно подключается к своему источнику. Если приоритет занят другим источником, Touch TV ждёт его освобождения. Тайм-аут ответа по JSON увеличен до 6 секунд.
- Тестовое обновление Touch TV поверх beta5 или beta6. Удержание цвета, восстановление после обрыва и очистку при паузе или выходе ещё нужно проверить на телевизоре с HyperHDR.

### English

- **HyperHDR on TV.** During playback, the last color can stay visible for up to 60 seconds if capture or transmission stalls. The color may change sooner if HyperHDR clears the disconnected input. Touch TV requests an immediate clear of its own input when you pause or exit.
- Touch TV retries its own input after a connection error. If another input occupies the priority, Touch TV waits for it to become available. The JSON reply timeout is now 6 seconds.
- This Touch TV test update installs over beta5 or beta6. Color hold, reconnection, and clearing on pause or exit still need to be verified on a physical TV with HyperHDR.

## [Touch VR 1.12.0-002](https://github.com/onedering/torsher-touch/releases/tag/vr-v1.12.0-002) · 29 декабря 2026

### Русский

- В кинотеатре открой **Экран → Формат видео**. Доступны обычный и изогнутый экран, панорамы 180° и 360° с равнопромежуточной развёрткой, горизонтальные и вертикальные стереопары (SBS и OU). Выбери полную или половинную упаковку и при необходимости поменяй ракурсы местами.
- Автоматический режим учитывает метаданные Media3 и метки в доступном имени файла. Ручной выбор сохраняется для каждого файла библиотеки или раздачи на шлеме. «Сбросить на авто» удаляет его. Для комнат и временных источников выбор действует в текущем сеансе.
- Установи **Touch-VR-1.12.0-002.apk** поверх 001. Используется прежний тестовый сертификат Touch. Обновлять сервер, телефон или ТВ не требуется.
- Поддержка зависит от расширений OpenXR. Произвольные сетки VR180, FishEye и кубическая проекция пока не поддерживаются. Проверки CI охватывают геометрию, распознавание форматов, меню и Android-плеер. Пространственный вывод, глубину, управление и HDR предстоит проверить на физическом Quest.
- [Инструкция](https://github.com/onedering/torsher-touch/blob/vr-v1.12.0-002/docs/vr/README.md)

### English

- In Cinema, open **Screen → Video format**. Choose a flat or curved screen, an equirectangular 180° or 360° panorama, or a side-by-side or over/under stereo pair. Select full or half packing and swap eyes if depth appears reversed.
- Auto uses Media3 metadata and available filename markers. Manual choices stay on the headset for each library or torrent file. Reset to automatic clears the override. Room and temporary source choices last for the current session.
- Install **Touch-VR-1.12.0-002.apk** over 001. This GitHub build keeps the existing Touch test signing certificate. No server, phone or TV update is required.
- Available modes depend on OpenXR extensions. Custom VR180 meshes, fisheye and cube maps are unsupported. CI covers geometry, detection, controls and Android playback. Spatial output, depth, input and HDR still require physical Quest testing.
- [Guide](https://github.com/onedering/torsher-touch/blob/vr-v1.12.0-002/docs/vr/README.md#english)

## [1.12.0-002-beta3](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-002-beta3) · 25 декабря 2026

### Русский

- **Touch TV** открывает оригинальную витрину Torsher сразу после входа. На главной нажми «Меню» или «Назад», чтобы открыть справа «Что посмотреть», «Подборки», HyperHDR и настройки.
- В подборках появились вертикальные постеры, широкие карточки продолжения просмотра и белая рамка фокуса. «Назад» закрывает панель и возвращает управление витрине.
- Установи APK для своего устройства поверх beta2. В мобильном интерфейсе изменений нет. Проверки в эмуляторе используют тестовую витрину. На реальном телевизоре ещё нужно проверить пульт и задержку HyperHDR.

### English

- **Touch TV** now opens the original Torsher storefront after sign-in. Press Menu or Back on Home to open the side panel with What to watch, Collections, HyperHDR and settings.
- Collections now use portrait posters, wide continue-watching cards and white focus rings. Back dismisses the panel and returns control to the storefront.
- Install the matching APK over beta2. The mobile UI is unchanged. Emulator checks use a test storefront. Remote navigation and HyperHDR latency still need verification on a physical TV.

## [1.12.0-002-beta2](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-002-beta2) · 25 декабря 2026

### Русский

- **Touch TV.** В настройках HyperHDR появился быстрый захват через TextureView. Включи его, сохрани и открой видео заново. После просмотра в том же меню можно сравнить частоту кадров, длительность захвата и ожидания ответа. По умолчанию плеер использует SurfaceView. На некоторых ТВ TextureView ограничивает HDR или разрешение.
- При задержке ответа плеер отправляет самый свежий кадр 48 × 27. При обрыве связи подсветка хранит кадр до 4,5 секунды. На паузе плеер отправляет команду отключения.
- **Установка.** Выбери APK для своего устройства. На телефонах и планшетах сохранён штатный видеовыход. Это тестовый выпуск. Задержку подсветки нужно проверить на конкретном ТВ.

### English

- **Touch TV.** HyperHDR settings now offer optional TextureView capture and display recent capture time, send time and frame rate. SurfaceView remains the default. Save and reopen the video after switching modes. TextureView can limit HDR or resolution on some devices.
- The player keeps only the newest 48 × 27 sample while waiting for a reply. The last sample expires after 4.5 seconds if the connection drops. Pausing requests an immediate release.
- **Installation.** Choose the APK for your device. Phones and tablets keep their existing video output. This is a test release. Check lighting latency on your particular TV.

## 1.12.0-002-beta1

### Русский

- **HyperHDR на ТВ.** Размер кадра уменьшен до 48 × 27. Если приёмник занят, плеер пропускает устаревшие кадры. Подсветка сохраняет последний кадр до 4,5 секунды при перебоях связи. При паузе или выходе плеер отправляет команду отключения.
- Тестовое обновление поверх 1.12.0-001. Частоту смены цветов нужно проверить на телевизоре.

### English

- **HyperHDR on TV.** The player samples video at 48 × 27 and skips stale frames while the receiver is busy. The last frame stays active for up to 4.5 seconds if the connection drops. Pausing or exiting requests an immediate release.
- Test build for installation over 1.12.0-001. Color update speed still needs verification on a physical TV.

## [1.12.0-001](https://github.com/onedering/torsher-touch/releases/tag/v1.12.0-001) · 24 декабря 2026

### Русский

- **Torsher 1.12.0.** Оба приложения показывают раздел «Сейчас загружается», когда сервер возвращает активные загрузки для выбранного профиля.
- **Главное и «Что посмотреть» на ТВ.** Стрелками и кнопкой «ОК» переключайся между продолжением просмотра, подборками и рекомендациями. Повторное нажатие «ОК» на «Главном» обновляет три жанровые подборки. Полная витрина доступна в соседней вкладке.
- **Touch TV и HyperHDR.** На главной нажми «Меню» или «Назад», выбери HyperHDR, введи частный IPv4 и проверь связь. Включи отправку и сохрани настройки. Во время просмотра плеер передаёт уменьшенные кадры без звука. Пауза и выход останавливают передачу.
- **Локальная сеть.** Подсветка выключена по умолчанию. Настройка общая для всех аккаунтов на ТВ. Используй доверенную сеть с доступным JSON API на TCP 19444. Кадры передаются без шифрования. Приоритет 150 должен быть свободен.
- **Обновление.** Установи APK своей платформы поверх 1.11.0-002 или 1.11.0-003. Проверены протокол HyperHDR и захват тестового кадра на Android. Работу подсветки с конкретным телевизором и его декодером ещё нужно подтвердить.

### English

- **Torsher 1.12.0.** Both clients show a localized “Downloading now” row when the server returns active downloads for the current profile.
- **Home and What to watch on TV.** Use the remote to resume a title, browse three random genre collections, or get recommendations. Select Home again to shuffle the collections. The full server interface remains available in a separate tab.
- **Touch TV and HyperHDR.** Press Menu or Back on the home screen, choose HyperHDR, enter a private IPv4 address and test the connection. Enable sharing and save. The player sends downscaled video frames without audio during playback. Pausing or leaving the app stops sharing.
- **Local network.** Lighting is off by default. All accounts on the TV share this setting. Use a trusted network with the JSON API available on TCP 19444. Frames are unencrypted. Reserve priority 150 for Touch TV.
- **Update.** Install the matching APK over 1.11.0-002 or 1.11.0-003. Tests cover the HyperHDR protocol and synthetic frame capture on Android. Lighting on a physical TV still needs verification with its video decoder.

## [1.11.0-003](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-003) · 24 декабря 2026

### Русский

- **Android TV.** Отключили системную рамку фокуса вокруг прозрачной витрины на Android 8 и новее. Такая рамка могла оставаться поверх фильма после скрытия кнопок. Подсветка выбранной кнопки и навигация пультом сохранены.
- **Обновление.** Установи Torsher-Touch-TV поверх версии 002. Для телефона и планшета поведение не изменилось. Проверили обновление и навигацию на эмуляторе Android 15. Исчезновение линии на конкретном телевизоре ещё нужно подтвердить.

### English

- **Android TV.** Disabled the system focus outline around the transparent WebView on Android 8 and later. It could remain over the video after playback controls disappeared. Individual buttons still show focus when using the remote.
- **Update.** Install Torsher-Touch-TV over build 002. Phone and tablet behavior is unchanged. We tested the upgrade and remote navigation on an Android 15 emulator. The fix still needs confirmation on the affected TV.

## [1.11.0-002](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-002) · 21 декабря 2026

### Русский

- **Английский язык.** На телефоне и планшете открой «Профиль → Настройки → Язык», на Touch TV выбери «Меню → Язык». Настройка действует на этом устройстве. Обновлены каталог, подбор, списки, импорт оценок и меню ТВ.
- **Каталог.** При выборе English Touch запрашивает английские метаданные. В автоматическом режиме сохраняется язык профиля для каталога. У серверной витрины и админки свои настройки языка.
- **Трейлеры.** В английском интерфейсе при наличии личного ключа TMDB первым открывается официальный трейлер на английском в YouTube. Если ключа или ролика нет, откроется страница видео на TMDB. Штатный Torsher 1.11.0 менять не нужно.

### English

- **English is now available.** Open Profile → Settings → Language on phones and tablets, or Menu → Language on Touch TV. The setting is local to this device. The catalog, picks, lists, ratings import and TV menu now follow your selection.
- **Catalog language.** Select English to request English metadata. Use device language keeps your profile’s metadata preference. The server interface and control panel have separate language controls.
- **Trailers.** With a personal TMDB key, English mode looks for official English trailers on YouTube first. Without a key or a matching trailer, Touch opens the title’s videos on TMDB. No changes to Torsher 1.11.0 are required.

## [1.11.0-001](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-001) · 21 декабря 2026

### Русский

- **Аккаунты на телефоне, планшете и ТВ.** При запуске можно выбрать сохранённый вход или назначить его по умолчанию. Смена доступна в профиле телефона и в меню Touch на ТВ. Каждому дополнительному аккаунту нужен отдельный вход и WebView с поддержкой нескольких профилей. На общем устройстве любой пользователь может выбрать сохранённый аккаунт.
- **Восстановление соединения.** После сна или возвращения сети главная проверяет текущий профиль. При кратком обрыве загруженная лента остаётся на экране. Если доступ действительно истёк, входом управляет Torsher.
- **Обложки и карточки.** Размер изображения выбирается под экран. Повторное открытие использует кэш. Для готовой карточки убрана обязательная пауза перед следующей проверкой.
- **Плеер.** Уменьшен целевой объём предварительного чтения на устройствах с небольшой памятью. При ошибке инициализации Media3 может выбрать запасной декодер. На эмуляторе HEVC 4K с глубиной 10 бит пропускал кадры, прямое воспроизведение MKV завершилось ошибкой декодера. Проверка 4K на физическом устройстве остаётся открытой.
- **Обновление с 1.11.0.** На телефоне открой «Профиль → О программе → Все выпуски». Старый клиент пропускает новый формат тегов. Установи нужный APK поверх текущего. Подпись GitHub сохранена, `001` обозначает номер сборки Touch для базы Torsher 1.11.0.

### English

- **Accounts on phones, tablets and TV.** Choose an account at startup or set a default. Switch in Profile on mobile or the Touch menu on TV. Each additional account needs a separate sign-in and multi-profile WebView support. Anyone with access to a shared device can select a saved account.
- **Connection recovery.** Home checks the active profile on resume and when the network returns. Brief outages keep the loaded feed visible. Torsher handles sign-in when a session has expired.
- **Artwork and details.** The app requests an image sized for its destination, reuses cached artwork and checks for ready title pages sooner.
- **Playback.** Devices with small heaps have a lower read-ahead target. Media3 can try an alternative decoder if initialization fails. The emulator dropped frames with 10-bit HEVC 4K and its decoder failed on direct MKV playback. Physical 4K playback still needs testing.
- **Updating from 1.11.0.** Open Profile → About → All releases on mobile. The old update checker skips numbered tags. Install the matching APK over the existing app. The GitHub signing certificate is unchanged. `001` is the Touch build number for Torsher 1.11.0.

## [1.11.0](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0) · 21 декабря 2026

### Русский

- **Обновление с Preview 10.** Установи APK своего устройства поверх предыдущей версии. Для телефона и планшета выбери Torsher-Touch, для Android TV выбери Torsher-Touch-TV. У обоих пакетов сохранены прежние тестовые сертификаты. Это первый обычный выпуск Touch для GitHub. Проверка обновлений в нём предлагает только стабильные версии.
- **Главная на телефоне и планшете.** Нажми «Главное» внизу, повторно коснись активной вкладки вверху или потяни ленту вниз от начала. Верхняя карточка сменится. К основным рядам добавляются до трёх жанровых подборок без повторов из этих рядов. В библиотеке перемешиваются доступные тайтлы, в каталоге появился выбор жанра.
- **Подбор.** Свайп вправо возвращает назад, влево ведёт вперёд по последним 15 карточкам. Новый вариант появляется в конце истории. Пока он загружается, предыдущая карточка остаётся на экране. Уменьшили мерцание при появлении обложки.
- **Плеер на телефоне и планшете.** В меню «•••» выбери «Вписать», «Заполнить» с обрезкой краёв или «Растянуть» на весь экран. «Статистика» показывает буфер, первый кадр, остановки, разрешение и пропуски кадров. Техническую сводку можно скопировать без названия видео и адреса сервера.
- **Восстановление.** Кнопка «Повторить» заново загружает главную с проверкой профиля. При истёкшей сессии владельца приложение пробует обновить её через Torsher. При возврате в приложение раздел с ошибкой повторяет запрос. Обновили адаптивный значок для одноцветных тем Android.

### English

- **Updating from Preview 10.** Install Torsher-Touch on phones and tablets or Torsher-Touch-TV on Android TV over the previous version. Both packages retain their existing test certificates. This is the first stable GitHub release of Touch. Its update checker offers stable releases only.
- **Home on mobile.** Tap Home in the bottom bar, tap the active top tab again or pull down at the top of the feed. The featured title changes and up to three genre collections complement the server rows without repeating their titles. Library shuffles available titles and Catalog now has genre filters.
- **Discover.** Swipe right to go back and left to move forward through the last 15 cards. New picks appear at the end of the history. The current card stays visible until its replacement arrives, with less flicker as artwork loads.
- **Mobile player.** Open the three-dot menu to fit, fill with cropping or stretch to the full screen. Stats shows buffer depth, first frame time, stalls, resolution and dropped frames. Copy a technical summary without the video title or server address.
- **Recovery.** Retry fetches fresh Home rows and verifies the profile. Touch attempts to renew expired owner sessions through Torsher. Returning to a failed Home section retries the request. The adaptive launcher icon now preserves the play symbol in Android themed icons.

## [1.11.0 Preview 10](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.10) · 21 декабря 2026

### Русский

- **Телефон и планшет.** Верхние вкладки теперь перелистываются за пальцем. При коротком движении страница возвращается на место. Нажатие на вкладку плавно переносит к выбранному разделу. В «Подборе» смахни карточку влево для нового варианта, вправо для возврата к предыдущему. Приложение готовит до двух вариантов заранее. Во время ожидания заглушка сохраняет размер карточки.
- **Управление видео.** В полноэкранном плеере скрывается нижняя системная полоска. Исправили положение кнопок при исчезновении панели и выровняли метку перемотки. Касание фона после меню переключает видимость управления. При уходе на домашний экран играющее видео переходит в «Картинку в картинке», если Android разрешает этот режим.
- **Жесты по желанию.** В разделе «Профиль → Настройки → Плеер» включи свайпы вверх и вниз. Слева меняется громкость мультимедиа, справа яркость окна плеера. По умолчанию жесты выключены.
- **Плеер на Android и Android TV.** При временных сетевых ошибках плеер повторяет загрузку видео и сегментов HLS в текущем сеансе. В диагностике отдельно видно, сколько занял переход к нужному кадру после перемотки.
- **Обновление.** Установи мобильный APK или APK с пометкой TV поверх предыдущей Preview той же платформы. Подпись сохранена. Нужен сервер Torsher 1.11.0.
- **Проверки.** На эмуляторе проверили восстановление после четырёх ответов HTTP 503, переход в мини-окно при воспроизведении и обычное сворачивание на паузе. Воспроизведение 4K с сервера, обрыв Wi-Fi и режим «Картинка в картинке» на физических устройствах ещё предстоит проверить.

### English

- **Phones and tablets.** Swipe between the top tabs to move the page with your finger. A short drag snaps back. Tapping a tab smoothly slides to the selected section. In Picks, swipe left for a new suggestion and right to revisit the previous one. Touch prepares up to two suggestions ahead and reserves the card area while loading.
- **Mobile video controls.** Full-screen video hides the navigation bar. Transport buttons stay centered while fading out and the seek handle lines up with progress. Tapping the background after closing a menu toggles controls. Going Home during playback enters picture-in-picture when allowed by Android.
- **Optional gestures.** Enable vertical swipes under Profile → Settings → Player. Swipe on the left to change media volume or on the right to adjust brightness for this player window. Gestures are off by default.
- **Android and Android TV playback.** The player retries video and HLS segment downloads in the current session after temporary network failures. Diagnostics now report how long it takes to reach the requested frame after a seek.
- **Updating.** Install the mobile APK or the APK marked TV over the previous Preview for the same platform. The signing certificate is unchanged. Requires Torsher server 1.11.0.
- **Testing.** Emulator tests confirmed recovery after four consecutive HTTP 503 responses, automatic picture-in-picture during playback and normal backgrounding when paused. Streaming 4K from the server, Wi-Fi interruptions and picture-in-picture still need testing on physical devices.

## [1.11.0 Preview 9](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.9) · 21 декабря 2026

- **Телефон и планшет** · установи `Torsher-Touch-1.11.0-preview9.apk` поверх предыдущей мобильной Preview. В «Подборе» свайп вправо по большой карточке даёт новый вариант, влево возвращает предыдущий. Остальные рекомендации и похожие тайтлы можно листать вниз плитками.
- Подсказки для кнопки OK скрыты на мобильных устройствах, в том числе в списке «Все серии». Тема, витрина сервера, трейлеры и импорт оценок теперь в разделе **Профиль → Настройки**.
- **Android TV** · `Torsher-Touch-TV-1.11.0-preview9.apk` обновляет Touch TV отдельно от официального клиента. Подсказки для пульта сохранены.
- Политика конфиденциальности открывается без сети из раздела «О программе» и меню Touch TV. Ограничен доступ WebView к локальным файлам. Для диагностики плеера добавлены локальные замеры времени запуска и буферизации.
- Обе сборки используют прежнюю тестовую подпись Preview и рассчитаны на Torsher 1.11.0. Интерфейс проверен на эмуляторах. Воспроизведение 4K с сервера и управление физическим пультом ещё предстоит проверить.

## [1.11.0 Preview 8](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.8) · 21 декабря 2026

- **Телефон и планшет** · `Torsher-Touch-1.11.0-preview8.apk` устанавливается поверх прежней мобильной Preview. Нужен сервер Torsher 1.11.0.
- **Android TV** · `Torsher-Touch-TV-1.11.0-preview8.apk` работает рядом с официальным клиентом. На главной нажми «Меню» или «Назад» для подбора. В карточке кнопка «Меню» открывает трейлер.
- Подбор сразу предлагает тайтл. Рекомендации учитывают оценки, восемь последних тайтлов и историю профиля. Добавлены светлая тема, списки из профиля и дисковый кэш обложек.
- Касание изображения в карточке открывает ролики на TMDB. Для перехода к трейлеру на YouTube можно добавить личный ключ TMDB на устройстве.
- Исправлено открытие первой карточки после запуска. Обновлены переподключение к серверу, меню плеера и обработка смены видео. Встроенные субтитры по умолчанию отключены.
- Владелец сервера может [перенести оценки из CSV Кинопоиска](https://github.com/onedering/torsher-touch/tree/v1.11.0-preview.8#перенос-оценок). Перед записью есть сверка. Прежние оценки сохраняются. Torsher помечает оценённые фильмы просмотренными и убирает их из «Буду смотреть».
- Обе сборки предварительные. Проверены на эмуляторах Android 15. Реальный пульт, воспроизведение 4K с сервера и импорт личной истории ещё требуют проверки.

## [1.11.0 Preview 6](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.6) · 21 декабря 2026

- Плеер в обеих ориентациях. Касание видео показывает или скрывает управление. Двойное касание слева и справа перематывает на 10 секунд. Пауза включается кнопкой.
- При новом запуске Touch запрашивает воспроизведение без субтитров. Дорожку можно включить вручную. Решение о прямом воспроизведении принимает Torsher с учётом возможностей устройства.
- Из нативного каталога сразу открывается полная карточка сервера. Описание развёрнуто. Улучшены экраны раздач, настроек плеера и подключения сервера.
- «Назад» возвращает к предыдущей вкладке. Добавлены уменьшенные обложки, плавное обновление изображений и ограниченные повторы чтения профиля после обрыва связи.
- Нужен Torsher 1.11.0. Сборка для проверки на телефоне и планшете. Устанавливается поверх Preview 5.

## [1.11.0 Preview 5](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.5) · 21 декабря 2026

- Первые нативные экраны каталога на Jetpack Compose. Главная, поиск, карточка, подбор, «Продолжить» и список на будущее обращаются к API сервера.
- Сохранение позиции списков, кэш рядов главной и обложек в памяти, переход к полному интерфейсу сервера для дополнительных действий.
- Встроенная панель получила строку с адресом сервера и возвратом в профиль. Привязка, источники и управление воспроизведением ещё используют веб-клиент Torsher.

## [1.11.0 Preview 4](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.4) · 21 декабря 2026

- Сохранённые серверы, раздел «О программе» и ручная проверка версий через GitHub Releases.
- В меню плеера добавлен режим Android «Картинка в картинке». Плавающая кнопка заменена кнопкой в верхней панели плеера.
- Меню действий с фильмом открывается снизу. В нём появились значки, подсветка выбранного и кнопка закрытия.
- В портретном плеере появились кнопки паузы и перемотки на 10 секунд. Системная навигация доступна и при просмотре.
- Верхние разделы переключаются свайпом. В поиске клавиатура открывается по касанию поля.
- Строка состояния в каталоге, однотипные подписи вкладок и короткое название «Подбор».
- Управление сервером встроено в профиль. Добавлены счётчик просмотренного и оценка времени по дневнику.
- Верхние разделы реагируют на касания без синей подсветки. При запуске запоминается последний выбранный раздел.
- Повтор запроса профиля при временном сбое сети и запасной переход на главную из карточки.
- Результат подбора появляется без прокрутки. Список жанров хранится в памяти пять минут.

## [1.11.0 Preview 3](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.3) · 21 декабря 2026

- Пять равных вкладок и отдельный профиль с именем зрителя, библиотекой и панелью управления.
- Полноэкранный режим, чёрный фон, шрифт Onest и золотые акценты Torsher.
- Подборка по истории под случайным выбором. Вкладка «Плеер» открывает «Продолжить».
- Исправлены возврат из поиска, переключение разделов «Моё» и перенос метаданных в портретном режиме.
- Добавлены предварительное декодирование и повторная загрузка постеров с сервера при сбоях.

## [1.11.0 Preview 2](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.2) · 20 декабря 2026

- Поворот экрана без принудительного перехода в альбомный режим и пересчёт размера видео.
- Нижние вкладки, мобильный поиск, крупные карточки, прокрутка рядов и фильтров.
- «Что посмотреть» с подбором по формату, жанру, десятилетию и рейтингу TMDB.
- Панель управления и выбор профиля в разделе «Ещё».

## [1.11.0 Preview 1](https://github.com/onedering/torsher-touch/releases/tag/v1.11.0-preview.1) · 20 декабря 2026

Первая тестовая сборка Torsher Touch на базе Torsher 1.11.0.

- Подключение к серверу с сохранением адреса.
- Перетаскиваемое меню для навигации и управления воспроизведением.
- Горизонтальные свайпы по рядам карточек.
- Воспроизведение через Media3.
- Встроенная панель управления с выбором одного файла через Android.

Сборка подписана тестовым ключом. Перед обновлением проверь совместимость подписей. Внешние ссылки и скачивание файлов из панели пока недоступны.
