# Sicherung: bisheriges Design (HUD, Stand vor Design 01)

Ablage des frueheren Oberflaechen-Designs von gnos mobile, damit es bei Bedarf
wiederhergestellt oder einzelne Bausteine daraus uebernommen werden koennen.
Stand: Commit `6436405` (Datei `COMMIT.txt`), Dezember 2026.

## Inhalt

- `ui/` – vollstaendige Kopie von `app/src/main/java/de/gnos/mobile/ui/` vor der
  Umstellung (Theme, HeaderBar, MonitorBar, GnosApp, MailboxScreen, ChatScreen,
  MHeardScreen, MediaScreen, SettingsScreen, Format, FileHelper, MediaImage).
- `start-postfach.png`, `bedienung-06-chat.png`, `bedienung-08-mheard.png`,
  `bedienung-09-monitor.png` – Bildschirmfotos des alten Designs.

## Alter Farbkatalog (Theme.kt)

| Name | Wert | Verwendung |
|------|------|------------|
| HudBg | `#03080D` | Hintergrund |
| HudNavBg | `#050B12` | Navigationsflaeche |
| HudNavActive | `#0C2233` | aktive Flaeche |
| HudCard | `#07121B` | Karten |
| HudBorder | `#12405A` | Rahmen |
| HudText | `#DDF4FF` | Text |
| HudMuted | `#86AFC4` | Nebentext |
| HudAccent | `#2BE3FF` | Akzent |
| HudAccentSoft | `#0A2635` | Akzentflaeche |
| HudOk | `#3DFFA0` | Verbunden |
| HudWarn | `#FFC94A` | Warnung |
| HudErr | `#FF5C7A` | Fehler |
| HudInputBg | `#040C13` | Eingabefeld |
| HudMonBg | `#02070B` | Monitor |
| Stationsfarben | `#5CE1FF`, `#48F0E0`, `#7AA6FF`, `#BD93FF`, `#E58BFF`, `#FFC14D`, `#FFAA5C`, `#66C7FF`, `#9E9EFF`, `#33E6CC` | Absenderfarben |

## Wiederherstellen

Variante A (nur Oberflaeche alt, restlicher Code bleibt):

    cp docs/design-alt-2026-12/ui/*.kt app/src/main/java/de/gnos/mobile/ui/

Variante B (kompletter Stand von damals):

    git checkout 6436405 -- app/src/main/java/de/gnos/mobile/ui/

Einzelne Bausteine (z. B. nur `RadarOrb` oder die alte `HeaderBar`) lassen sich
gezielt aus dieser Ablage zurueckuebernehmen. Die Sicherung wird nicht gebaut
und ist nicht Teil der App.
