package com.k2fsa.sherpa.onnx;

/**
 * Called from inside generation with each finished piece of audio. The native side looks the
 * method up as invoke([F)Ljava/lang/Integer; (the shape of a Kotlin (FloatArray) -> Int lambda),
 * so the boxed return type matters. Return 0 to stop generating, anything else to go on.
 */
public interface SampleCallback {
    Integer invoke(float[] samples);
}
