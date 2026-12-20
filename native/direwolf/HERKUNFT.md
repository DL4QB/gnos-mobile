# Herkunft der Direwolf-Quelldateien

- **Projekt:** Dire Wolf (Amateur Radio Packet TNC)
- **Version:** 1.8.1
- **Quelle:** https://github.com/wb2osz/direwolf (Verzeichnis `src`)
- **Lizenz:** GPL-2.0-or-later (siehe [LICENSE](LICENSE))

## Uebernommene Quelldateien (.c)

- `ax25_pad.c`
- `demod.c`
- `demod_psk.c`
- `dsp.c`
- `fcs_calc.c`
- `fx25_encode.c`
- `fx25_extract.c`
- `fx25_init.c`
- `fx25_rec.c`
- `fx25_send.c`
- `gen_tone.c`
- `hdlc_rec.c`
- `hdlc_rec2.c`
- `hdlc_send.c`
- `multi_modem.c`
- `rrbb.c`

## Uebernommene Header (.h)

- `ais.h`
- `audio.h`
- `ax25_pad.h`
- `demod.h`
- `demod_9600.h`
- `demod_afsk.h`
- `demod_psk.h`
- `direwolf.h`
- `dlq.h`
- `dsp.h`
- `dtime_now.h`
- `fcs_calc.h`
- `fsk_demod_state.h`
- `fsk_gen_filter.h`
- `fx25.h`
- `gen_tone.h`
- `gpio_common.h`
- `hdlc_rec.h`
- `hdlc_rec2.h`
- `hdlc_send.h`
- `il2p.h`
- `latlong.h`
- `multi_modem.h`
- `ptt.h`
- `rpack.h`
- `rrbb.h`
- `textcolor.h`
- `tune.h`
- `version.h`

## Aenderungen an kopierten Dateien

Keine. Alle Dateien aus Direwolf 1.8.1 wurden unveraendert uebernommen.
Nicht benoetigte Subsysteme (AFSK, 9600, AIS, IL2P, PTT/GPIO, Textausgabe) sind in `../dw_stubs.c` abgedeckt.
