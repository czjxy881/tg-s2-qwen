#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include <speex/speex_echo.h>
#include <speex/speex_preprocess.h>

enum { sample_rate = 16000, frame_samples = 320, filter_samples = 3200 };

typedef struct {
    SpeexEchoState *echo;
    SpeexPreprocessState *residual;
} VoiceEcho;

static void destroy(VoiceEcho *state) {
    if (state->residual) speex_preprocess_state_destroy(state->residual);
    if (state->echo) speex_echo_state_destroy(state->echo);
    free(state);
}

JNIEXPORT jlong JNICALL
Java_local_tgs2_qwenvoice_VoiceEcho_create(JNIEnv *env, jclass cls) {
    VoiceEcho *state = calloc(1, sizeof(*state));
    if (!state) return 0;
    state->echo = speex_echo_state_init(frame_samples, filter_samples);
    state->residual = speex_preprocess_state_init(frame_samples, sample_rate);
    if (!state->echo || !state->residual) {
        destroy(state);
        return 0;
    }

    int rate = sample_rate;
    int noise_suppress = -12;
    int suppress = -48;
    int suppress_during_speech = -14;
    speex_echo_ctl(state->echo, SPEEX_ECHO_SET_SAMPLING_RATE, &rate);
    speex_preprocess_ctl(state->residual, SPEEX_PREPROCESS_SET_NOISE_SUPPRESS, &noise_suppress);
    speex_preprocess_ctl(state->residual, SPEEX_PREPROCESS_SET_ECHO_SUPPRESS, &suppress);
    speex_preprocess_ctl(state->residual, SPEEX_PREPROCESS_SET_ECHO_SUPPRESS_ACTIVE, &suppress_during_speech);
    speex_preprocess_ctl(state->residual, SPEEX_PREPROCESS_SET_ECHO_STATE, state->echo);
    return (jlong)(intptr_t)state;
}

JNIEXPORT void JNICALL
Java_local_tgs2_qwenvoice_VoiceEcho_filter(JNIEnv *env, jclass cls, jlong handle,
                                          jshortArray microphone, jshortArray speaker, jshortArray filtered) {
    VoiceEcho *state = (VoiceEcho *)(intptr_t)handle;
    jshort recorded[frame_samples];
    jshort reference[frame_samples];
    jshort output[frame_samples];
    (*env)->GetShortArrayRegion(env, microphone, 0, frame_samples, recorded);
    (*env)->GetShortArrayRegion(env, speaker, 0, frame_samples, reference);
    if ((*env)->ExceptionCheck(env)) return;

    speex_echo_cancellation(state->echo, recorded, reference, output);
    speex_preprocess_run(state->residual, output);
    (*env)->SetShortArrayRegion(env, filtered, 0, frame_samples, output);
}

JNIEXPORT void JNICALL
Java_local_tgs2_qwenvoice_VoiceEcho_release(JNIEnv *env, jclass cls, jlong handle) {
    destroy((VoiceEcho *)(intptr_t)handle);
}
