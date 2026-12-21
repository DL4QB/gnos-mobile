/*
 * C-API-Wrapper um den 2400-bps-QPSK-Modemkern (V.26 B / MFJ-2400, FX.25)
 * von Direwolf 1.8.1.
 * RX und TX sind getrennt und duerfen aus verschiedenen Threads aufgerufen
 * werden (jeweils pro Richtung serialisiert).
 */

#include "gnos_modem.h"

#include "direwolf/direwolf.h"
#include "direwolf/audio.h"
#include "direwolf/ax25_pad.h"
#include "direwolf/dlq.h"
#include "direwolf/fx25.h"
#include "direwolf/gen_tone.h"
#include "direwolf/hdlc_rec.h"
#include "direwolf/hdlc_send.h"
#include "direwolf/multi_modem.h"

#include <string.h>

/* RX-Zustand (nur vom RX-Thread bzw. waehrend gm_init verwendet). */
static struct audio_s g_rx_audio_config;
static gm_frame_cb g_rx_cb = NULL;
static void *g_rx_user = NULL;
static int g_sample_rate = 0;
static int g_initialized = 0;
static int g_fx25_initialized = 0;
static int g_last_rx_level = -1;

/* TX-Pufferzustand (nur waehrend gm_tx verwendet). */
static int16_t *g_tx_out = NULL;
static int g_tx_out_max = 0;
static int g_tx_sample_count = 0;
static int g_tx_byte_phase = 0;
static uint8_t g_tx_low_byte = 0;

int gm_init(int sample_rate, gm_frame_cb cb, void *user)
{
	if (sample_rate < MIN_SAMPLES_PER_SEC || sample_rate > MAX_SAMPLES_PER_SEC) {
		return -1;
	}

	if (!g_fx25_initialized) {
		fx25_init(0);
		g_fx25_initialized = 1;
	}

	memset(&g_rx_audio_config, 0, sizeof(g_rx_audio_config));
	g_rx_audio_config.adev[0].defined = 1;
	g_rx_audio_config.adev[0].num_channels = 1;
	g_rx_audio_config.adev[0].samples_per_sec = sample_rate;
	g_rx_audio_config.adev[0].bits_per_sample = 16;

	g_rx_audio_config.chan_medium[0] = MEDIUM_RADIO;
	g_rx_audio_config.achan[0].modem_type = MODEM_QPSK;
	g_rx_audio_config.achan[0].v26_alternative = V26_B;
	g_rx_audio_config.achan[0].baud = 2400;
	g_rx_audio_config.achan[0].mark_freq = 0;
	g_rx_audio_config.achan[0].space_freq = 0;
	g_rx_audio_config.achan[0].num_freq = 1;
	g_rx_audio_config.achan[0].offset = 0;
	g_rx_audio_config.achan[0].fix_bits = RETRY_NONE;
	g_rx_audio_config.achan[0].sanity_test = SANITY_APRS;
	g_rx_audio_config.achan[0].profiles[0] = '\0';

	g_rx_cb = cb;
	g_rx_user = user;
	g_sample_rate = sample_rate;
	g_last_rx_level = -1;

	multi_modem_init(&g_rx_audio_config);
	g_initialized = 1;

	return 0;
}

void gm_rx(const int16_t *samples, int n)
{
	if (!g_initialized || samples == NULL || n <= 0) {
		return;
	}

	for (int i = 0; i < n; i++) {
		multi_modem_process_sample(0, (int)samples[i]);
	}
}

int gm_dcd(void)
{
	if (!g_initialized) {
		return 0;
	}
	return hdlc_rec_data_detect_any(0) ? 1 : 0;
}

int gm_last_rx_level(void)
{
	if (!g_initialized) {
		return -1;
	}
	return g_last_rx_level;
}

int gm_tx(const uint8_t *const *frames, const int *lens, int count,
          int txdelay_ms, int txtail_ms, int fx25_check, int amplitude,
          int16_t *out, int out_max)
{
	if (!g_initialized || frames == NULL || lens == NULL || count <= 0) {
		return 0;
	}
	if (txdelay_ms < 0 || txtail_ms < 0) {
		return 0;
	}
	if (amplitude < 0 || amplitude > 200) {
		return 0;
	}
	if (fx25_check != 0 && fx25_check != 16 && fx25_check != 32 && fx25_check != 64) {
		return 0;
	}

	for (int i = 0; i < count; i++) {
		if (frames[i] == NULL || lens[i] < AX25_MIN_PACKET_LEN || lens[i] > AX25_MAX_PACKET_LEN) {
			return 0;
		}
	}

	struct audio_s tx_cfg;
	memset(&tx_cfg, 0, sizeof(tx_cfg));
	tx_cfg.adev[0].defined = 1;
	tx_cfg.adev[0].num_channels = 1;
	tx_cfg.adev[0].samples_per_sec = g_sample_rate;
	tx_cfg.adev[0].bits_per_sample = 16;

	tx_cfg.chan_medium[0] = MEDIUM_RADIO;
	tx_cfg.achan[0].modem_type = MODEM_QPSK;
	tx_cfg.achan[0].v26_alternative = V26_B;
	tx_cfg.achan[0].baud = 2400;
	tx_cfg.achan[0].mark_freq = 0;
	tx_cfg.achan[0].space_freq = 0;
	if (fx25_check > 0) {
		tx_cfg.achan[0].layer2_xmit = LAYER2_FX25;
		tx_cfg.achan[0].fx25_strength = fx25_check;
	} else {
		tx_cfg.achan[0].layer2_xmit = LAYER2_AX25;
	}

	gen_tone_init(&tx_cfg, amplitude / 2, 1);

	g_tx_out = out;
	g_tx_out_max = (out != NULL && out_max > 0) ? out_max : 0;
	g_tx_sample_count = 0;
	g_tx_byte_phase = 0;
	g_tx_low_byte = 0;

	/* Flag-Anzahl aus ms bei 2400 bps (1 Flag = 8 Bit = 3,33 ms). */
	int pre_flags = (txdelay_ms * 2400 + 4000) / 8000;
	int post_flags = (txtail_ms * 2400 + 4000) / 8000;
	if (post_flags < 1) {
		post_flags = 1;
	}

	int total_bits = 0;

	if (pre_flags > 0) {
		total_bits += layer2_preamble_postamble(0, pre_flags, 0, &tx_cfg);
	}

	alevel_t alevel_zero;
	memset(&alevel_zero, 0, sizeof(alevel_zero));

	for (int i = 0; i < count; i++) {
		packet_t pp = ax25_from_frame((unsigned char *)frames[i], lens[i], alevel_zero);
		if (pp == NULL) {
			g_tx_out = NULL;
			g_tx_out_max = 0;
			return 0;
		}
		total_bits += layer2_send_frame(0, pp, 0, &tx_cfg);
		ax25_delete(pp);
	}

	total_bits += layer2_preamble_postamble(0, post_flags, 1, &tx_cfg);

	/* Bei ungerader Bitzahl (durch HDLC-Bitstuffing) ein Fuellbit nachschieben,
	 * damit das letzte QPSK-Dibit ausgespielt wird und bit_count gerade bleibt. */
	if (total_bits & 1) {
		tone_gen_put_bit(0, 0);
	}

	int total = g_tx_sample_count;
	g_tx_out = NULL;
	g_tx_out_max = 0;

	if (total <= 0) {
		return 0;
	}
	if (out == NULL || total > out_max) {
		return -total;
	}
	return total;
}

/* Wird von gen_tone_put_sample fuer jedes Byte eines 16-Bit-Samples aufgerufen. */
int audio_put(int a, int c)
{
	(void)a;
	if (g_tx_byte_phase == 0) {
		g_tx_low_byte = (uint8_t)(c & 0xff);
		g_tx_byte_phase = 1;
	} else {
		int16_t sample = (int16_t)((uint16_t)g_tx_low_byte | ((uint16_t)(c & 0xff) << 8));
		if (g_tx_out != NULL && g_tx_sample_count < g_tx_out_max) {
			g_tx_out[g_tx_sample_count] = sample;
		}
		g_tx_sample_count++;
		g_tx_byte_phase = 0;
	}
	return c & 0xff;
}

int audio_flush(int a)
{
	(void)a;
	g_tx_byte_phase = 0;
	return 0;
}

/* Wird von multi_modem nach erfolgreicher Dekodierung aufgerufen. */
void dlq_rec_frame(int chan, int subchan, int slice, packet_t pp,
                   alevel_t alevel, fec_type_t fec_type,
                   retry_t retries, char *spectrum)
{
	(void)chan;
	(void)subchan;
	(void)slice;
	(void)spectrum;

	if (pp == NULL) {
		return;
	}

	g_last_rx_level = alevel.rec;

	if (g_rx_cb != NULL) {
		unsigned char buf[AX25_MAX_PACKET_LEN];
		int len = ax25_pack(pp, buf);
		int fec_corrected = (fec_type != fec_type_none || retries != RETRY_NONE) ? 1 : 0;
		if (len > 0) {
			g_rx_cb(buf, len, fec_corrected, g_rx_user);
		}
	}

	ax25_delete(pp);
}
