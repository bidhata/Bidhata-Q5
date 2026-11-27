package com.k2fsa.sherpa.onnx;

/** Unused here, but the native side reads it, so it has to exist with every field. */
public final class OfflineTtsMatchaModelConfig {
    public String acousticModel = "";
    public String vocoder = "";
    public String lexicon = "";
    public String tokens = "";
    public String dataDir = "";
    public String dictDir = "";
    public float noiseScale = 1.0f;
    public float lengthScale = 1.0f;
}
