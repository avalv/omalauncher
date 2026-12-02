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
