package com.k2fsa.sherpa.onnx;

/** Unused here, but the native side reads it, so it has to exist with every field. */
public final class OfflineTtsKittenModelConfig {
    public String model = "";
    public String voices = "";
    public String tokens = "";
    public String dataDir = "";
    public float lengthScale = 1.0f;
}
