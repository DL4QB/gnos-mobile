#ifndef GNOS_MODEM_H
#define GNOS_MODEM_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Rueckruffunktion fuer empfangene AX.25-Rahmen (ohne FCS). */
typedef void (*gm_frame_cb)(const uint8_t *frame, int len, int fec_corrected, void *user);

/* Initialisiert das 2400-bps-QPSK-Modem (V.26 B / MFJ-2400) mit FX.25.
 * 0 = Erfolg, < 0 = Fehler. Wiederholtes Init ist erlaubt. */
int  gm_init(int sample_rate, gm_frame_cb cb, void *user);

/* Uebergibt n Mono-16-Bit-Samples an den Demodulator. */
void gm_rx(const int16_t *samples, int n);

/* Gibt 1 zurueck, wenn der Kanal aktuell belegt ist (DCD), sonst 0. */
int  gm_dcd(void);

/* Liefert den Direwolf-Empfangspegel (alevel.rec, ~50 optimal) des zuletzt
 * dekodierten Rahmens oder -1, falls noch kein Rahmen dekodiert wurde. */
int  gm_last_rx_level(void);

/* Moduliert alle angegebenen AX.25-Rahmen (ohne FCS) in EINER Tastung.
 * fx25_check: 0, 16, 32 oder 64. amplitude: Prozent wie gen_packets -a (0..200).
 * Rueckgabe: Anzahl geschriebener Samples, bei zu kleinem Puffer -(benoetigte Anzahl), bei Fehler 0. */
int  gm_tx(const uint8_t *const *frames, const int *lens, int count,
           int txdelay_ms, int txtail_ms, int fx25_check, int amplitude,
           int16_t *out, int out_max);

#ifdef __cplusplus
}
#endif

#endif /* GNOS_MODEM_H */
