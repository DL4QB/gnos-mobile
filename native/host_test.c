/*
 * Host-Testprogramm fuer libgnosmodem (RX-WAV-Dekodierung, TX-Modulation,
 * Loopback-Pruefung und DCD-Verhalten).
 */

#include "gnos_modem.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
	uint8_t *frames[256];
	int lens[256];
	int fec[256];
	int count;
} rx_collector_t;

static void on_frame(const uint8_t *frame, int len, int fec_corrected, void *user)
{
	rx_collector_t *c = (rx_collector_t *)user;
	if (c->count >= 256) {
		return;
	}
	uint8_t *copy = (uint8_t *)malloc((size_t)len);
	if (!copy) {
		return;
	}
	memcpy(copy, frame, (size_t)len);
	c->frames[c->count] = copy;
	c->lens[c->count] = len;
	c->fec[c->count] = fec_corrected;
	c->count++;
}

static void free_collector(rx_collector_t *c)
{
	for (int i = 0; i < c->count; i++) {
		free(c->frames[i]);
		c->frames[i] = NULL;
	}
	c->count = 0;
}

static uint16_t read_u16_le(const uint8_t *p)
{
	return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

static uint32_t read_u32_le(const uint8_t *p)
{
	return (uint32_t)p[0] | ((uint32_t)p[1] << 8) |
	       ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static void write_u16_le(uint8_t *p, uint16_t v)
{
	p[0] = (uint8_t)(v & 0xff);
	p[1] = (uint8_t)((v >> 8) & 0xff);
}

static void write_u32_le(uint8_t *p, uint32_t v)
{
	p[0] = (uint8_t)(v & 0xff);
	p[1] = (uint8_t)((v >> 8) & 0xff);
	p[2] = (uint8_t)((v >> 16) & 0xff);
	p[3] = (uint8_t)((v >> 24) & 0xff);
}

static int write_wav_mono16(const char *path, int sample_rate,
                            const int16_t *samples, int nsamples)
{
	FILE *fp = fopen(path, "wb");
	if (!fp) {
		fprintf(stderr, "Kann WAV nicht schreiben: %s\n", path);
		return -1;
	}

	uint32_t data_bytes = (uint32_t)nsamples * 2u;
	uint8_t hdr[44];
	memcpy(hdr + 0, "RIFF", 4);
	write_u32_le(hdr + 4, 36u + data_bytes);
	memcpy(hdr + 8, "WAVE", 4);
	memcpy(hdr + 12, "fmt ", 4);
	write_u32_le(hdr + 16, 16u);
	write_u16_le(hdr + 20, 1u);
	write_u16_le(hdr + 22, 1u);
	write_u32_le(hdr + 24, (uint32_t)sample_rate);
	write_u32_le(hdr + 28, (uint32_t)sample_rate * 2u);
	write_u16_le(hdr + 32, 2u);
	write_u16_le(hdr + 34, 16u);
	memcpy(hdr + 36, "data", 4);
	write_u32_le(hdr + 40, data_bytes);

	if (fwrite(hdr, 1, 44, fp) != 44) {
		fclose(fp);
		return -1;
	}
	if (nsamples > 0 && fwrite(samples, sizeof(int16_t), (size_t)nsamples, fp) != (size_t)nsamples) {
		fclose(fp);
		return -1;
	}
	fclose(fp);
	return 0;
}

static int run_rx_wav(const char *wav_path)
{
	FILE *fp = fopen(wav_path, "rb");
	if (!fp) {
		fprintf(stderr, "Kann WAV nicht oeffnen: %s\n", wav_path);
		return 1;
	}

	uint8_t riff[12];
	if (fread(riff, 1, 12, fp) != 12 || memcmp(riff, "RIFF", 4) != 0 || memcmp(riff + 8, "WAVE", 4) != 0) {
		fprintf(stderr, "Ungueltiger WAV-Header: %s\n", wav_path);
		fclose(fp);
		return 1;
	}

	int sample_rate = 0;
	int channels = 0;
	int bits = 0;
	uint32_t data_size = 0;
	int found_data = 0;

	while (!found_data) {
		uint8_t chdr[8];
		if (fread(chdr, 1, 8, fp) != 8) {
			break;
		}
		uint32_t csize = read_u32_le(chdr + 4);
		if (memcmp(chdr, "fmt ", 4) == 0 && csize >= 16) {
			uint8_t fmt[16];
			if (fread(fmt, 1, 16, fp) != 16) {
				fclose(fp);
				return 1;
			}
			channels = (int)read_u16_le(fmt + 2);
			sample_rate = (int)read_u32_le(fmt + 4);
			bits = (int)read_u16_le(fmt + 14);
			if (csize > 16) {
				fseek(fp, (long)(csize - 16), SEEK_CUR);
			}
		} else if (memcmp(chdr, "data", 4) == 0) {
			data_size = csize;
			found_data = 1;
		} else {
			fseek(fp, (long)csize, SEEK_CUR);
		}
	}

	if (!found_data || channels != 1 || bits != 16 || sample_rate <= 0) {
		fprintf(stderr, "Nicht unterstuetztes WAV-Format (sr=%d ch=%d bits=%d)\n",
		        sample_rate, channels, bits);
		fclose(fp);
		return 1;
	}

	rx_collector_t col;
	memset(&col, 0, sizeof(col));

	if (gm_init(sample_rate, on_frame, &col) != 0) {
		fprintf(stderr, "gm_init(%d) fehlgeschlagen\n", sample_rate);
		fclose(fp);
		return 1;
	}

	int16_t buf[512];
	uint32_t remaining = data_size / 2u;
	while (remaining > 0) {
		uint32_t want = remaining > 512u ? 512u : remaining;
		size_t got = fread(buf, sizeof(int16_t), want, fp);
		if (got == 0) {
			break;
		}
		gm_rx(buf, (int)got);
		remaining -= (uint32_t)got;
	}
	fclose(fp);

	printf("RX_COUNT=%d\n", col.count);
	free_collector(&col);
	return 0;
}

static int build_ax25_ui(uint8_t *dst, const uint8_t *info, int info_len)
{
	/* Ziel: DL2XYZ-0, Quelle: DL1ABC-0, Control: 0x03 (UI), PID: 0xF0 */
	static const uint8_t hdr[16] = {
		'D' << 1, 'L' << 1, '2' << 1, 'X' << 1, 'Y' << 1, 'Z' << 1, 0x60,
		'D' << 1, 'L' << 1, '1' << 1, 'A' << 1, 'B' << 1, 'C' << 1, 0x61,
		0x03, 0xF0
	};
	memcpy(dst, hdr, 16);
	memcpy(dst + 16, info, (size_t)info_len);
	return 16 + info_len;
}

static int run_tx_and_loopback(int sample_rate, int fx25_check, const char *out_wav)
{
	uint8_t f0[64], f1[300], f2[64], f3[32];
	uint8_t info1[256];

	const char *s0 = "Test 1: Hallo DL2XYZ von DL1ABC";
	int l0 = build_ax25_ui(f0, (const uint8_t *)s0, (int)strlen(s0));

	/* 256 Byte Info mit 0x7E, 0xFF, 0x00 */
	for (int i = 0; i < 256; i++) {
		if (i % 3 == 0) {
			info1[i] = 0x7E;
		} else if (i % 3 == 1) {
			info1[i] = 0xFF;
		} else {
			info1[i] = 0x00;
		}
	}
	int l1 = build_ax25_ui(f1, info1, 256);

	const char *s2 = "Test 3: 2400 bps QPSK V.26 B";
	int l2 = build_ax25_ui(f2, (const uint8_t *)s2, (int)strlen(s2));

	const uint8_t b3 = 0x21;
	int l3 = build_ax25_ui(f3, &b3, 1);

	const uint8_t *frames[4] = { f0, f1, f2, f3 };
	const int lens[4] = { l0, l1, l2, l3 };

	rx_collector_t col;
	memset(&col, 0, sizeof(col));

	if (gm_init(sample_rate, on_frame, &col) != 0) {
		fprintf(stderr, "gm_init(%d) fehlgeschlagen\n", sample_rate);
		return 1;
	}
	if (gm_last_rx_level() != -1) {
		fprintf(stderr, "Erwartet gm_last_rx_level() == -1 nach gm_init, war %d\n",
		        gm_last_rx_level());
		return 1;
	}

	/* Zu kleiner Puffer muss -(benoetigte Anzahl) liefern */
	int16_t tiny[10];
	int needed = gm_tx(frames, lens, 4, 150, 20, fx25_check, 50, tiny, 10);
	if (needed >= 0) {
		fprintf(stderr, "Erwartet negativen Rueckgabewert bei kleinem Puffer, bekam %d\n", needed);
		return 1;
	}
	int nsamples = -needed;
	int16_t *pcm = (int16_t *)malloc((size_t)nsamples * sizeof(int16_t));
	if (!pcm) {
		fprintf(stderr, "OOM fuer %d Samples\n", nsamples);
		return 1;
	}

	int written = gm_tx(frames, lens, 4, 150, 20, fx25_check, 50, pcm, nsamples);
	if (written != nsamples) {
		fprintf(stderr, "gm_tx schrieb %d statt %d Samples\n", written, nsamples);
		free(pcm);
		return 1;
	}

	if (write_wav_mono16(out_wav, sample_rate, pcm, written) != 0) {
		free(pcm);
		return 1;
	}

	/* DCD bei Stille pruefen */
	int silence_len = sample_rate / 5;
	int16_t *silence = (int16_t *)calloc((size_t)silence_len, sizeof(int16_t));
	if (!silence) {
		free(pcm);
		return 1;
	}
	gm_rx(silence, silence_len);
	if (gm_dcd() != 0) {
		fprintf(stderr, "DCD war bei Stille nicht 0\n");
		free(silence);
		free(pcm);
		return 1;
	}

	/* Loopback ueber gm_rx + DCD waehrend Signal pruefen */
	int dcd_seen_one = 0;
	for (int pos = 0; pos < written; pos += 256) {
		int chunk = written - pos;
		if (chunk > 256) {
			chunk = 256;
		}
		gm_rx(pcm + pos, chunk);
		if (gm_dcd() == 1) {
			dcd_seen_one = 1;
		}
	}
	gm_rx(silence, silence_len);

	free(silence);
	free(pcm);

	if (!dcd_seen_one) {
		fprintf(stderr, "DCD war waehrend des Signals nie 1 (sr=%d fx25=%d)\n",
		        sample_rate, fx25_check);
		free_collector(&col);
		return 1;
	}

	if (col.count != 4) {
		fprintf(stderr, "Loopback dekodierte %d statt 4 Rahmen (sr=%d fx25=%d)\n",
		        col.count, sample_rate, fx25_check);
		free_collector(&col);
		return 1;
	}

	for (int i = 0; i < 4; i++) {
		if (col.lens[i] != lens[i] || memcmp(col.frames[i], frames[i], (size_t)lens[i]) != 0) {
			fprintf(stderr, "Loopback-Rahmen %d stimmt nicht ueberein (len %d vs %d)\n",
			        i, col.lens[i], lens[i]);
			free_collector(&col);
			return 1;
		}
	}

	int last_level = gm_last_rx_level();
	if (last_level <= 0 || last_level > 150) {
		fprintf(stderr, "Unerwarteter Empfangspegel nach Loopback: %d\n", last_level);
		free_collector(&col);
		return 1;
	}

	printf("TX_LOOPBACK_OK sr=%d fx25=%d samples=%d level=%d\n",
	       sample_rate, fx25_check, written, last_level);
	free_collector(&col);
	return 0;
}

int main(int argc, char **argv)
{
	if (argc == 3 && strcmp(argv[1], "rx") == 0) {
		return run_rx_wav(argv[2]);
	}
	if (argc == 5 && strcmp(argv[1], "tx") == 0) {
		int sr = atoi(argv[2]);
		int fx25 = atoi(argv[3]);
		return run_tx_and_loopback(sr, fx25, argv[4]);
	}
	fprintf(stderr, "Verwendung:\n  %s rx <wav>\n  %s tx <sr> <fx25> <out.wav>\n",
	        argv[0], argv[0]);
	return 2;
}
