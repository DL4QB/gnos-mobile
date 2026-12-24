/*
 * JNI-Bruecke fuer den Codec2-Sprachcodec (FreeDV) in de.gnos.mobile.modem.NativeCodec2.
 * Modus wird als Bitrate (1600/2400) uebergeben; unterstuetzt werden 2400 und 1600.
 */

#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "codec2/codec2.h"

static int c2_mode_from_bitrate(jint mode)
{
	if (mode == 1600) {
		return CODEC2_MODE_1600;
	}
	return CODEC2_MODE_2400;
}

JNIEXPORT jint JNICALL
Java_de_gnos_mobile_modem_NativeCodec2_samplesPerFrame(JNIEnv *env, jobject thiz, jint mode)
{
	(void)env;
	(void)thiz;
	struct CODEC2 *c2 = codec2_create(c2_mode_from_bitrate(mode));
	if (c2 == NULL) {
		return 0;
	}
	int n = codec2_samples_per_frame(c2);
	codec2_destroy(c2);
	return n;
}

JNIEXPORT jint JNICALL
Java_de_gnos_mobile_modem_NativeCodec2_bytesPerFrame(JNIEnv *env, jobject thiz, jint mode)
{
	(void)env;
	(void)thiz;
	struct CODEC2 *c2 = codec2_create(c2_mode_from_bitrate(mode));
	if (c2 == NULL) {
		return 0;
	}
	int b = codec2_bytes_per_frame(c2);
	codec2_destroy(c2);
	return b;
}

JNIEXPORT jbyteArray JNICALL
Java_de_gnos_mobile_modem_NativeCodec2_encodePcm(JNIEnv *env, jobject thiz,
                                                 jshortArray pcm, jint mode)
{
	(void)thiz;
	if (pcm == NULL) {
		return NULL;
	}
	struct CODEC2 *c2 = codec2_create(c2_mode_from_bitrate(mode));
	if (c2 == NULL) {
		return NULL;
	}
	int spf = codec2_samples_per_frame(c2);
	int bpf = codec2_bytes_per_frame(c2);
	jsize len = (*env)->GetArrayLength(env, pcm);
	int frames = spf > 0 ? (int)(len / spf) : 0;
	if (frames <= 0) {
		codec2_destroy(c2);
		return (*env)->NewByteArray(env, 0);
	}
	jbyteArray out = (*env)->NewByteArray(env, frames * bpf);
	if (out == NULL) {
		codec2_destroy(c2);
		return NULL;
	}
	jshort *samples = (*env)->GetShortArrayElements(env, pcm, NULL);
	if (samples == NULL) {
		codec2_destroy(c2);
		return NULL;
	}
	unsigned char *bits = (unsigned char *)malloc((size_t)frames * (size_t)bpf);
	if (bits == NULL) {
		(*env)->ReleaseShortArrayElements(env, pcm, samples, JNI_ABORT);
		codec2_destroy(c2);
		return NULL;
	}
	for (int i = 0; i < frames; i++) {
		codec2_encode(c2, bits + (size_t)i * bpf, samples + (size_t)i * spf);
	}
	(*env)->ReleaseShortArrayElements(env, pcm, samples, JNI_ABORT);
	(*env)->SetByteArrayRegion(env, out, 0, frames * bpf, (const jbyte *)bits);
	free(bits);
	codec2_destroy(c2);
	return out;
}

JNIEXPORT jshortArray JNICALL
Java_de_gnos_mobile_modem_NativeCodec2_decodeBits(JNIEnv *env, jobject thiz,
                                                  jbyteArray bits, jint mode)
{
	(void)thiz;
	if (bits == NULL) {
		return NULL;
	}
	struct CODEC2 *c2 = codec2_create(c2_mode_from_bitrate(mode));
	if (c2 == NULL) {
		return NULL;
	}
	int spf = codec2_samples_per_frame(c2);
	int bpf = codec2_bytes_per_frame(c2);
	jsize len = (*env)->GetArrayLength(env, bits);
	int frames = bpf > 0 ? (int)(len / bpf) : 0;
	if (frames <= 0) {
		codec2_destroy(c2);
		return (*env)->NewShortArray(env, 0);
	}
	jshortArray out = (*env)->NewShortArray(env, frames * spf);
	if (out == NULL) {
		codec2_destroy(c2);
		return NULL;
	}
	jbyte *raw = (*env)->GetByteArrayElements(env, bits, NULL);
	if (raw == NULL) {
		codec2_destroy(c2);
		return NULL;
	}
	short *samples = (short *)malloc((size_t)frames * (size_t)spf * sizeof(short));
	if (samples == NULL) {
		(*env)->ReleaseByteArrayElements(env, bits, raw, JNI_ABORT);
		codec2_destroy(c2);
		return NULL;
	}
	for (int i = 0; i < frames; i++) {
		codec2_decode(c2, samples + (size_t)i * spf,
		              (const unsigned char *)raw + (size_t)i * bpf);
	}
	(*env)->ReleaseByteArrayElements(env, bits, raw, JNI_ABORT);
	(*env)->SetShortArrayRegion(env, out, 0, frames * spf, samples);
	free(samples);
	codec2_destroy(c2);
	return out;
}
