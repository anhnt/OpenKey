// The next-word network's loops for the Android keyboard (port of the vDSP calls in iOS/Keyboard/SuggestNN.swift):
// an LSTM step and the output layer with its softmax, reading the float32 weights in place from the mapped
// SuggestNN.bin / SuggestVINN.bin. SuggestNN.kt runs the same loops in Kotlin when this library isn't there (JVM
// unit tests): dot products in 8 running sums combined pairwise, exp and tanh in double, no fused multiply-add, so
// both give the same float32 numbers.
#pragma STDC FP_CONTRACT OFF
#include <jni.h>
#include <cmath>
#include <cstdint>
#include <vector>

namespace {
inline float dot(const float* w, const float* x, int n) {
    float a[8] = {0, 0, 0, 0, 0, 0, 0, 0};
    int c = 0;
    for (; c + 8 <= n; c += 8)
        for (int l = 0; l < 8; l++) a[l] += w[c + l] * x[c + l];
    float s = ((a[0] + a[1]) + (a[2] + a[3])) + ((a[4] + a[5]) + (a[6] + a[7]));
    for (; c < n; c++) s += w[c] * x[c];
    return s;
}
inline float sigmoid(float x) { return 1.f / (1.f + (float)std::exp(-(double)x)); }
inline float tanh_(float x) { return (float)std::tanh((double)x); }
}

/** One LSTM step: the state (hs, cs) reads token t. Offsets are in bytes from the file's start. */
extern "C" void vkNNStep(const uint8_t* base, int emb, int wih, int whh, int bias, int E, int H, int t, float* hs, float* cs) {
    const float* x = (const float*)(base + emb) + (size_t)t * E;
    const float* Wih = (const float*)(base + wih);
    const float* Whh = (const float*)(base + whh);
    const float* B = (const float*)(base + bias);
    const int G = 4 * H;
    std::vector<float> gates((size_t)G);
    for (int r = 0; r < G; r++) gates[r] = (dot(Wih + (size_t)r * E, x, E) + B[r]) + dot(Whh + (size_t)r * H, hs, H);
    for (int j = 0; j < H; j++) {
        float i = sigmoid(gates[j]), f = sigmoid(gates[H + j]);
        float c = tanh_(gates[2 * H + j]), o = sigmoid(gates[3 * H + j]);
        cs[j] = f * cs[j] + i * c;
        hs[j] = o * tanh_(cs[j]);
    }
}

/** z = proj(h); probs = softmax(emb · z + outB). */
extern "C" void vkNNOutput(const uint8_t* base, int projW, int projB, int emb, int outB, int E, int H, int V, const float* hs, float* z, float* probs) {
    const float* P = (const float*)(base + projW);
    const float* PB = (const float*)(base + projB);
    const float* Emb = (const float*)(base + emb);
    const float* OB = (const float*)(base + outB);
    for (int r = 0; r < E; r++) z[r] = dot(P + (size_t)r * H, hs, H) + PB[r];
    for (int r = 0; r < V; r++) probs[r] = dot(Emb + (size_t)r * E, z, E) + OB[r];
    float mx = -INFINITY;
    for (int k = 0; k < V; k++) if (probs[k] > mx) mx = probs[k];
    for (int k = 0; k < V; k++) probs[k] = (float)std::exp((double)(probs[k] - mx));
    float sum = 0;
    for (int k = 0; k < V; k++) sum += probs[k];
    float inv = 1.f / sum;
    for (int k = 0; k < V; k++) probs[k] *= inv;
}

extern "C" {
JNIEXPORT void JNICALL Java_app_vikey_ime_SuggestNNNative_step(JNIEnv* env, jclass, jobject buf, jint emb, jint wih, jint whh, jint bias,
                                                             jint E, jint H, jint t, jfloatArray hs, jfloatArray cs) {
    auto* base = (const uint8_t*)env->GetDirectBufferAddress(buf);
    if (!base) return;
    auto* h = (float*)env->GetPrimitiveArrayCritical(hs, nullptr);
    auto* c = (float*)env->GetPrimitiveArrayCritical(cs, nullptr);
    if (h && c) vkNNStep(base, emb, wih, whh, bias, E, H, t, h, c);
    if (c) env->ReleasePrimitiveArrayCritical(cs, c, 0);
    if (h) env->ReleasePrimitiveArrayCritical(hs, h, 0);
}
JNIEXPORT void JNICALL Java_app_vikey_ime_SuggestNNNative_output(JNIEnv* env, jclass, jobject buf, jint projW, jint projB, jint emb, jint outB,
                                                               jint E, jint H, jint V, jfloatArray hs, jfloatArray z, jfloatArray probs) {
    auto* base = (const uint8_t*)env->GetDirectBufferAddress(buf);
    if (!base) return;
    auto* h = (float*)env->GetPrimitiveArrayCritical(hs, nullptr);
    auto* zz = (float*)env->GetPrimitiveArrayCritical(z, nullptr);
    auto* p = (float*)env->GetPrimitiveArrayCritical(probs, nullptr);
    if (h && zz && p) vkNNOutput(base, projW, projB, emb, outB, E, H, V, h, zz, p);
    if (p) env->ReleasePrimitiveArrayCritical(probs, p, 0);
    if (zz) env->ReleasePrimitiveArrayCritical(z, zz, 0);
    if (h) env->ReleasePrimitiveArrayCritical(hs, h, JNI_ABORT);
}
}
