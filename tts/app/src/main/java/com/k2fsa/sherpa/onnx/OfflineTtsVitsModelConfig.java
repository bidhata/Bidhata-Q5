package com.k2fsa.sherpa.onnx;

// Field names and types are read by name from libsherpa-onnx-jni.so (sherpa-onnx v1.13.8,
// jni/offline-tts.cc); they mirror kotlin-api/Tts.kt and must not be renamed.
public final class OfflineTtsVitsModelConfig {
    public String model = "";
    public String lexicon = "";
    public String tokens = "";
    public String dataDir = "";
    public String dictDir = ""; // unused by the library
    public float noiseScale = 0.667f;
    public float noiseScaleW = 0.8f;
    public float lengthScale = 1.0f;
}
