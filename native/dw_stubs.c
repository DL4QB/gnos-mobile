/*
 * Stubs fuer nicht benoetigte Direwolf-Subsysteme (AFSK, 9600, AIS, IL2P,
 * Hardware-PTT/GPIO, Konsolenausgabe), damit die kopierten Direwolf-Dateien
 * unveraendert bleiben koennen.
 */

#include "direwolf/direwolf.h"
#include "direwolf/audio.h"
#include "direwolf/fsk_demod_state.h"
#include "direwolf/textcolor.h"
#include "direwolf/ax25_pad.h"
#include "direwolf/ptt.h"

#include <stdarg.h>
#include <stdio.h>

static dw_color_t g_last_color = DW_COLOR_INFO;

void demod_afsk_init(int samples_per_sec, int baud, int mark_freq,
                     int space_freq, char profile,
                     struct demodulator_state_s *D)
{
	(void)samples_per_sec;
	(void)baud;
	(void)mark_freq;
	(void)space_freq;
	(void)profile;
	(void)D;
}

void demod_afsk_process_sample(int chan, int subchan, int sam,
                               struct demodulator_state_s *D)
{
	(void)chan;
	(void)subchan;
	(void)sam;
	(void)D;
}

void demod_9600_init(enum modem_t modem_type, int original_sample_rate,
                     int upsample, int baud, struct demodulator_state_s *D)
{
	(void)modem_type;
	(void)original_sample_rate;
	(void)upsample;
	(void)baud;
	(void)D;
}

void demod_9600_process_sample(int chan, int sam, int upsample,
                               struct demodulator_state_s *D)
{
	(void)chan;
	(void)sam;
	(void)upsample;
	(void)D;
}

int ais_to_nmea(unsigned char *fbuf, int flen, char *nmea, int nmea_size)
{
	(void)fbuf;
	(void)flen;
	(void)nmea;
	(void)nmea_size;
	return -1;
}

int ais_check_length(int msg_type, int len_bytes)
{
	(void)msg_type;
	(void)len_bytes;
	return -1;
}

void il2p_rec_bit(int chan, int subchan, int slice, int dbit)
{
	(void)chan;
	(void)subchan;
	(void)slice;
	(void)dbit;
}

int il2p_send_frame(int chan, packet_t pp, int max_fec, int polarity)
{
	(void)chan;
	(void)pp;
	(void)max_fec;
	(void)polarity;
	return -1;
}

void ptt_set(int ot, int chan, int ptt_signal)
{
	(void)ot;
	(void)chan;
	(void)ptt_signal;
}

int get_input(int it, int chan)
{
	(void)it;
	(void)chan;
	return -1;
}

void text_color_init(int enable_color)
{
	(void)enable_color;
}

void text_color_set(dw_color_t c)
{
	g_last_color = c;
}

void text_color_term(void)
{
}

int audio_get(int a)
{
	(void)a;
	return -1;
}

int dw_printf(const char *fmt, ...)
{
	if (g_last_color == DW_COLOR_ERROR) {
		va_list ap;
		va_start(ap, fmt);
		int r = vfprintf(stderr, fmt, ap);
		va_end(ap);
		return r;
	}
	return 0;
}
