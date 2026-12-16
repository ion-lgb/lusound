#include "sonora_ffmpeg.h"

#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

typedef struct jni_decoder_handle {
    sonora_decoder_t *dec;
    int32_t output_channels;
    float *pcm_scratch;
    int32_t pcm_cap_frames;
} jni_decoder_handle_t;

// Sanitize arbitrary byte strings from audio tags to strict UTF-8 so ART CheckJNI
// never aborts on malformed/non-UTF-8 characters inside NewStringUTF.
static jstring safe_new_jstring(JNIEnv *env, const char *s) {
    if (!s || s[0] == '\0') return NULL;
    size_t len = strlen(s);
    char *clean = (char *)malloc(len + 1);
    if (!clean) return NULL;

    size_t i = 0;
    size_t j = 0;
    while (i < len) {
        unsigned char c = (unsigned char)s[i];
        if (c > 0 && c < 0x80) {
            clean[j++] = (char)c;
            i++;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < len &&
                   (((unsigned char)s[i + 1]) & 0xC0) == 0x80 &&
                   c >= 0xC2) {
            clean[j++] = (char)s[i++];
            clean[j++] = (char)s[i++];
        } else if ((c & 0xF0) == 0xE0 && i + 2 < len &&
                   (((unsigned char)s[i + 1]) & 0xC0) == 0x80 &&
                   (((unsigned char)s[i + 2]) & 0xC0) == 0x80) {
            clean[j++] = (char)s[i++];
            clean[j++] = (char)s[i++];
            clean[j++] = (char)s[i++];
        } else if ((c & 0xF8) == 0xF0 && i + 3 < len &&
                   (((unsigned char)s[i + 1]) & 0xC0) == 0x80 &&
                   (((unsigned char)s[i + 2]) & 0xC0) == 0x80 &&
                   (((unsigned char)s[i + 3]) & 0xC0) == 0x80 &&
                   c <= 0xF4) {
            clean[j++] = (char)s[i++];
            clean[j++] = (char)s[i++];
            clean[j++] = (char)s[i++];
            clean[j++] = (char)s[i++];
        } else {
            clean[j++] = '?';
            i++;
        }
    }
    clean[j] = '\0';
    jstring result = (*env)->NewStringUTF(env, clean);
    free(clean);
    return result;
}

static void set_string_field(JNIEnv *env, jclass cls, jobject obj, const char *name, const char *val) {
    if (!val || val[0] == '\0') return;
    jfieldID fid = (*env)->GetFieldID(env, cls, name, "Ljava/lang/String;");
    if (!fid) return;
    jstring jstr = safe_new_jstring(env, val);
    if (jstr) {
        (*env)->SetObjectField(env, obj, fid, jstr);
        (*env)->DeleteLocalRef(env, jstr);
    }
}

JNIEXPORT jstring JNICALL
Java_app_lusound_audio_SonoraAudioBridge_nativeVersion(JNIEnv *env, jclass clazz) {
    (void)clazz;
    return safe_new_jstring(env, sonora_ffmpeg_version_string());
}

JNIEXPORT jobject JNICALL
Java_app_lusound_audio_SonoraAudioBridge_nativeProbeFd(
    JNIEnv *env,
    jclass clazz,
    jint fd,
    jstring filenameHint
) {
    (void)clazz;
    const char *hint = filenameHint ? (*env)->GetStringUTFChars(env, filenameHint, NULL) : NULL;
    sonora_metadata_t meta;
    char err_buf[512] = {0};
    int ret = sonora_probe_metadata_fd((int)fd, hint, &meta, err_buf, sizeof(err_buf));
    if (hint) {
        (*env)->ReleaseStringUTFChars(env, filenameHint, hint);
    }
    if (ret < 0) {
        return NULL;
    }

    jclass metaCls = (*env)->FindClass(env, "app/lusound/audio/NativeProbedMetadata");
    if (!metaCls) {
        sonora_metadata_free(&meta);
        return NULL;
    }
    jmethodID ctor = (*env)->GetMethodID(env, metaCls, "<init>", "()V");
    if (!ctor) {
        sonora_metadata_free(&meta);
        return NULL;
    }
    jobject outObj = (*env)->NewObject(env, metaCls, ctor);
    if (!outObj) {
        sonora_metadata_free(&meta);
        return NULL;
    }

    set_string_field(env, metaCls, outObj, "title", meta.title);
    set_string_field(env, metaCls, outObj, "artist", meta.artist);
    set_string_field(env, metaCls, outObj, "album", meta.album);
    set_string_field(env, metaCls, outObj, "albumArtist", meta.album_artist);
    set_string_field(env, metaCls, outObj, "genre", meta.genre);
    set_string_field(env, metaCls, outObj, "date", meta.date);
    set_string_field(env, metaCls, outObj, "lyrics", meta.lyrics);
    set_string_field(env, metaCls, outObj, "codecName", meta.codec_name);

    jfieldID fTrack = (*env)->GetFieldID(env, metaCls, "trackNumber", "I");
    if (fTrack) (*env)->SetIntField(env, outObj, fTrack, meta.track_number);

    jfieldID fDisc = (*env)->GetFieldID(env, metaCls, "discNumber", "I");
    if (fDisc) (*env)->SetIntField(env, outObj, fDisc, meta.disc_number);

    jfieldID fDur = (*env)->GetFieldID(env, metaCls, "durationSeconds", "D");
    if (fDur) (*env)->SetDoubleField(env, outObj, fDur, meta.duration_seconds);

    jfieldID fSr = (*env)->GetFieldID(env, metaCls, "sampleRate", "I");
    if (fSr) (*env)->SetIntField(env, outObj, fSr, meta.sample_rate);

    jfieldID fDepth = (*env)->GetFieldID(env, metaCls, "bitDepth", "I");
    if (fDepth) (*env)->SetIntField(env, outObj, fDepth, meta.bit_depth);

    jfieldID fBr = (*env)->GetFieldID(env, metaCls, "bitrateKbps", "I");
    if (fBr) (*env)->SetIntField(env, outObj, fBr, meta.bitrate_kbps);

    jfieldID fCh = (*env)->GetFieldID(env, metaCls, "channels", "I");
    if (fCh) (*env)->SetIntField(env, outObj, fCh, meta.channels);

    if (meta.artwork_data && meta.artwork_size > 0) {
        jfieldID fArt = (*env)->GetFieldID(env, metaCls, "artworkData", "[B");
        if (fArt) {
            jbyteArray artArr = (*env)->NewByteArray(env, (jsize)meta.artwork_size);
            if (artArr) {
                (*env)->SetByteArrayRegion(env, artArr, 0, (jsize)meta.artwork_size, (const jbyte *)meta.artwork_data);
                (*env)->SetObjectField(env, outObj, fArt, artArr);
                (*env)->DeleteLocalRef(env, artArr);
            }
        }
    }

    sonora_metadata_free(&meta);
    return outObj;
}

JNIEXPORT jlong JNICALL
Java_app_lusound_audio_SonoraAudioBridge_nativeOpenFd(
    JNIEnv *env,
    jclass clazz,
    jint fd,
    jstring filenameHint,
    jdouble rangeStart,
    jdouble rangeEnd,
    jint targetSampleRate,
    jobject outInfo
) {
    (void)clazz;
    const char *hint = filenameHint ? (*env)->GetStringUTFChars(env, filenameHint, NULL) : NULL;
    sonora_stream_info_t info;
    memset(&info, 0, sizeof(info));
    char err_buf[512] = {0};

    sonora_decoder_t *dec = sonora_decoder_open_fd(
        (int)fd,
        hint,
        (double)rangeStart,
        (double)rangeEnd,
        (int32_t)targetSampleRate,
        &info,
        err_buf,
        sizeof(err_buf)
    );
    if (hint) {
        (*env)->ReleaseStringUTFChars(env, filenameHint, hint);
    }

    jclass infoCls = outInfo ? (*env)->GetObjectClass(env, outInfo) : NULL;
    if (!dec) {
        if (infoCls) {
            set_string_field(env, infoCls, outInfo, "errorMessage", err_buf);
        }
        return 0L;
    }

    jni_decoder_handle_t *handle = (jni_decoder_handle_t *)calloc(1, sizeof(jni_decoder_handle_t));
    if (!handle) {
        sonora_decoder_close(dec);
        if (infoCls) {
            set_string_field(env, infoCls, outInfo, "errorMessage", "Out of memory");
        }
        return 0L;
    }
    handle->dec = dec;
    handle->output_channels = info.output_channels > 0 ? info.output_channels : 2;

    if (infoCls) {
        jfieldID fDur = (*env)->GetFieldID(env, infoCls, "durationSeconds", "D");
        if (fDur) (*env)->SetDoubleField(env, outInfo, fDur, info.duration_seconds);

        jfieldID fSrcSr = (*env)->GetFieldID(env, infoCls, "sourceSampleRate", "I");
        if (fSrcSr) (*env)->SetIntField(env, outInfo, fSrcSr, info.source_sample_rate);

        jfieldID fOutSr = (*env)->GetFieldID(env, infoCls, "outputSampleRate", "I");
        if (fOutSr) (*env)->SetIntField(env, outInfo, fOutSr, info.output_sample_rate);

        jfieldID fSrcCh = (*env)->GetFieldID(env, infoCls, "sourceChannels", "I");
        if (fSrcCh) (*env)->SetIntField(env, outInfo, fSrcCh, info.source_channels);

        jfieldID fOutCh = (*env)->GetFieldID(env, infoCls, "outputChannels", "I");
        if (fOutCh) (*env)->SetIntField(env, outInfo, fOutCh, info.output_channels);

        jfieldID fDepth = (*env)->GetFieldID(env, infoCls, "bitDepth", "I");
        if (fDepth) (*env)->SetIntField(env, outInfo, fDepth, info.bit_depth);

        jfieldID fBr = (*env)->GetFieldID(env, infoCls, "bitrateKbps", "I");
        if (fBr) (*env)->SetIntField(env, outInfo, fBr, info.bitrate_kbps);

        set_string_field(env, infoCls, outInfo, "codecName", info.codec_name);

        jfieldID fDsd = (*env)->GetFieldID(env, infoCls, "isDsd", "Z");
        if (fDsd) (*env)->SetBooleanField(env, outInfo, fDsd, info.is_dsd ? JNI_TRUE : JNI_FALSE);

        jfieldID fLossless = (*env)->GetFieldID(env, infoCls, "isLossless", "Z");
        if (fLossless) (*env)->SetBooleanField(env, outInfo, fLossless, info.is_lossless ? JNI_TRUE : JNI_FALSE);
    }

    return (jlong)(intptr_t)handle;
}

JNIEXPORT jint JNICALL
Java_app_lusound_audio_SonoraAudioBridge_nativeReadPcmFloatBytes(
    JNIEnv *env,
    jclass clazz,
    jlong handlePtr,
    jbyteArray outBytes,
    jint maxFrames
) {
    (void)clazz;
    jni_decoder_handle_t *handle = (jni_decoder_handle_t *)(intptr_t)handlePtr;
    if (!handle || !handle->dec || !outBytes || maxFrames <= 0) {
        return -2;
    }
    jsize capBytes = (*env)->GetArrayLength(env, outBytes);
    int32_t neededBytes = (int32_t)maxFrames * handle->output_channels * (int32_t)sizeof(float);
    if (capBytes < neededBytes) {
        return -2;
    }

    if (handle->pcm_cap_frames < maxFrames) {
        size_t totalFloats = (size_t)maxFrames * (size_t)handle->output_channels;
        float *resized = (float *)realloc(handle->pcm_scratch, totalFloats * sizeof(float));
        if (!resized) return -3;
        handle->pcm_scratch = resized;
        handle->pcm_cap_frames = maxFrames;
    }

    int32_t frames_read = 0;
    bool eof = false;
    int ret = sonora_decoder_read_pcm(handle->dec, handle->pcm_scratch, (int32_t)maxFrames, &frames_read, &eof);
    if (ret < 0) {
        return -4;
    }
    if (frames_read > 0) {
        jsize byteLen = (jsize)((size_t)frames_read * (size_t)handle->output_channels * sizeof(float));
        (*env)->SetByteArrayRegion(env, outBytes, 0, byteLen, (const jbyte *)handle->pcm_scratch);
        return (jint)frames_read;
    }
    if (eof) {
        return -1;
    }
    return 0;
}

JNIEXPORT jint JNICALL
Java_app_lusound_audio_SonoraAudioBridge_nativeSeek(
    JNIEnv *env,
    jclass clazz,
    jlong handlePtr,
    jdouble relativeSeconds
) {
    (void)env;
    (void)clazz;
    jni_decoder_handle_t *handle = (jni_decoder_handle_t *)(intptr_t)handlePtr;
    if (!handle || !handle->dec) return -1;
    char err_buf[256] = {0};
    return (jint)sonora_decoder_seek(handle->dec, (double)relativeSeconds, err_buf, sizeof(err_buf));
}

JNIEXPORT void JNICALL
Java_app_lusound_audio_SonoraAudioBridge_nativeAbort(JNIEnv *env, jclass clazz, jlong handlePtr) {
    (void)env;
    (void)clazz;
    jni_decoder_handle_t *handle = (jni_decoder_handle_t *)(intptr_t)handlePtr;
    if (handle && handle->dec) {
        sonora_decoder_abort(handle->dec);
    }
}

JNIEXPORT void JNICALL
Java_app_lusound_audio_SonoraAudioBridge_nativeClose(JNIEnv *env, jclass clazz, jlong handlePtr) {
    (void)env;
    (void)clazz;
    jni_decoder_handle_t *handle = (jni_decoder_handle_t *)(intptr_t)handlePtr;
    if (!handle) return;
    if (handle->dec) {
        sonora_decoder_close(handle->dec);
        handle->dec = NULL;
    }
    if (handle->pcm_scratch) {
        free(handle->pcm_scratch);
        handle->pcm_scratch = NULL;
    }
    free(handle);
}
