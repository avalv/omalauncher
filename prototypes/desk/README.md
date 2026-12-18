# Oma Desk prototype

Desktop on an external monitor: our own desk in a `Presentation`, Android apps as windows on trusted virtual
displays created by a shell-uid service (`Shell.java`, started over ADB for now), phone as trackpad, system-wide
sound output switch, phone panel off while the monitor keeps working. Findings: `notes/external-display.md`.

Build: javac + d8 + aapt2 against android.jar (see bench scripts); start the service with
`CLASSPATH=$(pm path dev.omadesk | cut -d: -f2) setsid app_process / dev.omadesk.Shell &`.
