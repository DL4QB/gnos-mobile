/*
 * JNI-Bruecke fuer de.gnos.mobile.modem.NativeModem.
 */

#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "gnos_modem.h"

#define MAX_RX_BATCH 64

typedef struct {
	uint8_t *data;
	int len;
	int level;
} rx_frame_item_t;

static struct {
	rx_frame_item_t items[MAX_RX_BATCH];
	int count;
} g_rx_batch;

static int g_jni_last_levels[MAX_RX_BATCH];
static int g_jni_last_level_count = 0;
static int g_jni_sample_rate = 0;

static void jni_frame_cb(const uint8_t *frame, int len, int fec_corrected, void *user)
{
	(void)fec_corrected;
	(void)user;

	if (frame == NULL || len <= 0 || g_rx_batch.count >= MAX_RX_BATCH) {
		return;
	}

	uint8_t *copy = (uint8_t *)malloc((size_t)len);
	if (copy == NULL) {
		return;
	}
	memcpy(copy, frame, (size_t)len);

	g_rx_batch.items[g_rx_batch.count].data = copy;
	g_rx_batch.items[g_rx_batch.count].len = len;
	g_rx_batch.items[g_rx_batch.count].level = gm_last_rx_level();
	g_rx_batch.count++;
}

static void clear_rx_batch(void)
{
	for (int i = 0; i < g_rx_batch.count; i++) {
		free(g_rx_batch.items[i].data);
		g_rx_batch.items[i].data = NULL;
		g_rx_batch.items[i].len = 0;
	}
	g_rx_batch.count = 0;
}

JNIEXPORT jboolean JNICALL
Java_de_gnos_mobile_modem_NativeModem_init(JNIEnv *env, jobject thiz, jint sampleRate)
{
	(void)env;
	(void)thiz;

	clear_rx_batch();
	g_jni_last_level_count = 0;
	if (gm_init((int)sampleRate, jni_frame_cb, NULL) == 0) {
		g_jni_sample_rate = (int)sampleRate;
		return JNI_TRUE;
	}
	return JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
Java_de_gnos_mobile_modem_NativeModem_receive(JNIEnv *env, jobject thiz,
                                              jshortArray samples, jint count)
{
	(void)thiz;

	clear_rx_batch();
	g_jni_last_level_count = 0;

	if (samples != NULL && count > 0) {
		jsize arr_len = (*env)->GetArrayLength(env, samples);
		int n = ((int)count < (int)arr_len) ? (int)count : (int)arr_len;
		if (n > 0) {
			jshort *buf = (*env)->GetShortArrayElements(env, samples, NULL);
			if (buf != NULL) {
				gm_rx((const int16_t *)buf, n);
				(*env)->ReleaseShortArrayElements(env, samples, buf, JNI_ABORT);
			}
		}
	}

	jclass byte_arr_cls = (*env)->FindClass(env, "[B");
	if (byte_arr_cls == NULL) {
		clear_rx_batch();
		return NULL;
	}

	jobjectArray result = (*env)->NewObjectArray(env, g_rx_batch.count, byte_arr_cls, NULL);
	if (result == NULL) {
		clear_rx_batch();
		return NULL;
	}

	g_jni_last_level_count = g_rx_batch.count;
	for (int i = 0; i < g_rx_batch.count; i++) {
		int len = g_rx_batch.items[i].len;
		g_jni_last_levels[i] = g_rx_batch.items[i].level;
		jbyteArray item = (*env)->NewByteArray(env, len);
		if (item != NULL) {
			(*env)->SetByteArrayRegion(env, item, 0, len, (const jbyte *)g_rx_batch.items[i].data);
			(*env)->SetObjectArrayElement(env, result, i, item);
			(*env)->DeleteLocalRef(env, item);
		}
	}

	clear_rx_batch();
	return result;
}

JNIEXPORT jintArray JNICALL
Java_de_gnos_mobile_modem_NativeModem_lastRxLevels(JNIEnv *env, jobject thiz)
{
	(void)thiz;
	jintArray arr = (*env)->NewIntArray(env, g_jni_last_level_count);
	if (arr != NULL && g_jni_last_level_count > 0) {
		(*env)->SetIntArrayRegion(env, arr, 0, g_jni_last_level_count, (const jint *)g_jni_last_levels);
	}
	return arr;
}

JNIEXPORT jboolean JNICALL
Java_de_gnos_mobile_modem_NativeModem_dcd(JNIEnv *env, jobject thiz)
{
	(void)env;
	(void)thiz;
	return gm_dcd() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jshortArray JNICALL
Java_de_gnos_mobile_modem_NativeModem_modulate(JNIEnv *env, jobject thiz,
                                               jobjectArray frames, jint txDelayMs,
                                               jint txTailMs, jint fx25, jint amplitude)
{
	(void)thiz;

	if (frames == NULL || g_jni_sample_rate <= 0) {
		return (*env)->NewShortArray(env, 0);
	}

	jsize count = (*env)->GetArrayLength(env, frames);
	if (count <= 0) {
		return (*env)->NewShortArray(env, 0);
	}

	jbyteArray *j_arrs = (jbyteArray *)calloc((size_t)count, sizeof(jbyteArray));
	jbyte **j_elems = (jbyte **)calloc((size_t)count, sizeof(jbyte *));
	const uint8_t **ptrs = (const uint8_t **)calloc((size_t)count, sizeof(const uint8_t *));
	int *lens = (int *)calloc((size_t)count, sizeof(int));

	if (j_arrs == NULL || j_elems == NULL || ptrs == NULL || lens == NULL) {
		free(j_arrs);
		free(j_elems);
		free(ptrs);
		free(lens);
		return (*env)->NewShortArray(env, 0);
	}

	int total_bytes = 0;
	int valid = 1;
	for (jsize i = 0; i < count; i++) {
		j_arrs[i] = (jbyteArray)(*env)->GetObjectArrayElement(env, frames, i);
		if (j_arrs[i] == NULL) {
			valid = 0;
			break;
		}
		lens[i] = (int)(*env)->GetArrayLength(env, j_arrs[i]);
		j_elems[i] = (*env)->GetByteArrayElements(env, j_arrs[i], NULL);
		if (j_elems[i] == NULL) {
			valid = 0;
			break;
		}
		ptrs[i] = (const uint8_t *)j_elems[i];
		total_bytes += lens[i];
	}

	jshortArray out_arr = NULL;

	if (valid) {
		int est = ((int)txDelayMs + (int)txTailMs + 200) * (g_jni_sample_rate / 1000) +
		          (total_bytes + count * 80) * 2 * (g_jni_sample_rate / 300);
		if (est < 4096) {
			est = 4096;
		}

		int16_t *pcm = (int16_t *)malloc((size_t)est * sizeof(int16_t));
		int written = 0;

		if (pcm != NULL) {
			written = gm_tx(ptrs, lens, (int)count, (int)txDelayMs, (int)txTailMs,
			                (int)fx25, (int)amplitude, pcm, est);
			if (written < 0) {
				int needed = -written;
				int16_t *pcm2 = (int16_t *)realloc(pcm, (size_t)needed * sizeof(int16_t));
				if (pcm2 != NULL) {
					pcm = pcm2;
					written = gm_tx(ptrs, lens, (int)count, (int)txDelayMs, (int)txTailMs,
					                (int)fx25, (int)amplitude, pcm, needed);
				} else {
					written = 0;
				}
			}

			if (written > 0) {
				out_arr = (*env)->NewShortArray(env, written);
				if (out_arr != NULL) {
					(*env)->SetShortArrayRegion(env, out_arr, 0, written, (const jshort *)pcm);
				}
			}
			free(pcm);
		}
	}

	for (jsize i = 0; i < count; i++) {
		if (j_arrs[i] != NULL && j_elems[i] != NULL) {
			(*env)->ReleaseByteArrayElements(env, j_arrs[i], j_elems[i], JNI_ABORT);
		}
		if (j_arrs[i] != NULL) {
			(*env)->DeleteLocalRef(env, j_arrs[i]);
		}
	}

	free(j_arrs);
	free(j_elems);
	free(ptrs);
	free(lens);

	if (out_arr == NULL) {
		return (*env)->NewShortArray(env, 0);
	}
	return out_arr;
}
