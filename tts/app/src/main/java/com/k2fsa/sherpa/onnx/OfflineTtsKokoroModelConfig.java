package com.k2fsa.sherpa.onnx;

/** Unused here, but the native side reads it, so it has to exist with every field. */
public final class OfflineTtsKokoroModelConfig {
    public String model = "";
    public String voices = "";
    public String tokens = "";
    public String dataDir = "";
    public String lexicon = "";
    public String lang = "";
    public String dictDir = "";
    public float lengthScale = 1.0f;
}
