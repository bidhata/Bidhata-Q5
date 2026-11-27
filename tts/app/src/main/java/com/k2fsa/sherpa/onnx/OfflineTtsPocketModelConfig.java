package com.k2fsa.sherpa.onnx;

/** Unused here, but the native side reads it, so it has to exist with every field. */
public final class OfflineTtsPocketModelConfig {
    public String lmFlow = "";
    public String lmMain = "";
    public String encoder = "";
    public String decoder = "";
    public String textConditioner = "";
    public String vocabJson = "";
    public String tokenScoresJson = "";
    public int voiceEmbeddingCacheCapacity = 50;
}
