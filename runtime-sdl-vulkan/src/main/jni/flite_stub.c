#include <stddef.h>

/*
 * Minimal no-op stub for libflite.so so Minecraft's com.mojang.text2speech.NarratorLinux
 * initializes cleanly on Android without spamming JNA UnsatisfiedLinkError stacktraces.
 */
__attribute__((visibility("default")))
int flite_init(void) {
    return 0;
}

__attribute__((visibility("default")))
void *flite_synth_text(const char *text, void *voice) {
    (void)text;
    (void)voice;
    return NULL;
}

__attribute__((visibility("default")))
void *utt_wave(void *u) {
    (void)u;
    return NULL;
}

__attribute__((visibility("default")))
void play_wave(void *w) {
    (void)w;
}

__attribute__((visibility("default")))
void cst_wave_rescale(void *w, int factor) {
    (void)w;
    (void)factor;
}

__attribute__((visibility("default")))
void delete_utterance(void *u) {
    (void)u;
}
