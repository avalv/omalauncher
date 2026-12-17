# Внешний монитор на HyperOS 4 (Xiaomi 17 Ultra, Android 17)

Проверено 2026-12-17 по adb, OS4.0.6.0.XPAMIXM, загрузчик закрыт, root нет. Монитор эмулировался через
`overlay_display_devices`, настоящий не подключали.

- `settings put secure mirror_built_in_display 0` — HyperOS сразу возвращает 1, дублирование так не выключить.
- `config_isDesktopModeSupported` = false: десктопный режим Android 17 выключен в прошивке.
- `am start --display N` — Permission Denial.
- `am start` на телефоне, затем `am display move-stack <taskId> N` — работает: приложение на втором экране в 1920×1080,
  своим окном, не копией.
- Полный системный десктоп: модуль HyperDesktopUnlock, нужны root и LSPosed.
- Без root готовое: xdesx (github.com/n2ray/xdesx), окна Android и Ubuntu на мониторе; в xdesk#35 работает на Xiaomi 15 с HyperOS 4.
