# Свои доработки форка

Каждая доработка живёт в своей ветке от `main` (кода автора), чтобы её можно было отправить автору
отдельным PR. В `avalv` ветки вливаются merge'ем. Наши правки сборки (имя пакета, notes, fork/) в эти
ветки не попадают.

## Строка ввода выключается — `feature/prompt-bar-off`
- Настройка: style › prompt bar, в style.toml `home.prompt-bar = false` (по умолчанию true).
- Без строки сетка страниц занимает её место на всех страницах. Свайп вверх открывает список
  приложений, и строка появляется вместе с ним как его поиск (агент и микрофон в ней остаются).
- Если на свайп вверх ничего не назначено, а строка выключена, список приложений не открыть ничем.
- Решено: отключение одной настройкой на всех страницах. По страницам — возможно потом.
- Свой виджет вместо строки: уже можно на OWL — `ask(text)`, `speech("toggle")` + `android.speech`,
  `android.agents`, узел `Input`.

## Жесты по зонам и системные панели — `feature/swipe-zones`
- `gestures.swipe-up` / `gestures.swipe-down` — на весь экран, как раньше.
- Новые значения: `notifications` (шторка уведомлений), `quick-settings` (быстрые настройки,
  на HyperOS должен быть Control Center).
- Зоны: `swipe-up-left|center|right`, `swipe-down-left|center|right` (трети ширины экрана).
  Не задана — работает общий жест. В настройках: gestures › «по зонам».
- Панель в зоне свайпа вверх открывается над строкой вместо списка приложений.
- Шторку открываем через скрытые методы StatusBarManager (как #269, Nova, Lawnchair), разрешение
  EXPAND_STATUS_BAR (обычное, есть и в play-сборке).
- Ключи без точки (`swipe-down-left`, а не `swipe-down.left`): в TOML `swipe-down` не может быть
  одновременно значением и таблицей.
- Проверить на Xiaomi 17 Ultra: что открывает `quick-settings` на HyperOS.

## Вид папок — `feature/folders-look`
- Раздел `[folders]` в style.toml и «папки» в style на телефоне. По умолчанию — как у автора.
- `open` center|in-place, `dim`, `background`, `opacity`, `frost`, `border` (none), `border-width`,
  `columns` (0 — по числу приложений), `labels` auto|shown|hidden, `app-tiles` home|boxed|bare.
- Вид как в Nova: open = "in-place", dim ≈ 0.2, opacity ≈ 0.5, frost = true, border = "none",
  app-tiles = "bare", labels по вкусу.
- Имя только из пробелов/невидимых символов = папка без названия: ни заголовка, ни подсказки,
  ни подписи. Раньше пробелы обрезались и имя пропадало.
- Расширяется новыми значениями `open`/ключами раздела, без новых флажков.
- Окно плотнее: клетка = значок как на главном + отступ gaps-in, поля 12dp; у папки без названия
  нет полосы под заголовок; раскрытие 160 мс; «переименовать» в меню долгого нажатия на папку.

## Подсетка для виджетов — `feature/home-subgrid` (в работе)
- `home.subgrid` 1..5: клетка делится на N×N, приложения и папки — целая клетка, виджеты — с шагом
  в долю клетки. Ветка от port/55 (живое раздвигание виджетов), потому что обе трогают перетаскивание.

## Док (#387) — не делаем
Пользуемся в основном Chrome; док кажется устаревшим. Если понадобится — OWL-виджет или strip.owl
с `persist` (без Linux), а не вариант из #387.

## Символы ⏵⏵ в терминале — `fix/terminal-symbols`
- Claude Code рисует режим символом U+23F5, в шрифтах Linux его нет → квадраты. Лаунчер теперь кладёт
  свой Noto Sans Symbols 2 (подмножество) в `/usr/local/share/fonts/omalauncher/` (ManagedFiles, Owned).
- Вид как в iTerm2 (Menlo): style › terminal, `terminal.font = "DejaVu Sans Mono"` (Menlo сделан из него).
- Встроенный терминал (terminal.built-in) удобнее foot для набора с телефона и легче для батареи.

## Тесты на этом сервере
`WebSocketConnectTest` (2 теста) падает и на чистом main: зависит от сети сервера. Остальное проходит.
В `avalv` `checkPlayDebugPermissions`/`lintPlayDebug` падает из-за переименованного пакета
(dev.omalauncher.avalv.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION) — play-сборку не собираем, в ветках для PR
имя пакета оригинальное. В avalv гоняем `lintFossDebug`.
