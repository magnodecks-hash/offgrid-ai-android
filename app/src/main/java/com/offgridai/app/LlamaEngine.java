package com.offgridai.app;

/**
 * Lightweight JNI bridge to the bundled static llama.cpp native library
 * and native C++ case-sensitive activation / cryptographic hashing routines.
 */
public class LlamaEngine {

    public interface TokenCallback {
        void onToken(String token);
        void onStatus(String status);
    }

    private static boolean sLibraryLoaded = false;

    static {
        try {
            System.loadLibrary("offgridai");
            sLibraryLoaded = true;
        } catch (Throwable t) {
            sLibraryLoaded = false;
        }
    }

    public static boolean isNativeLibraryAvailable() {
        return sLibraryLoaded;
    }

    public native boolean nativeLoadModel(String modelPath, int nCtx, int nThreads, int nBatch);
    public native void nativeUnload();
    public native void nativeStop();
    public native boolean nativeIsLoaded();
    public native String nativeGetModelDescription();
    public native String nativeGetLastError();
    public native int nativeGenerate(
            String prompt,
            int maxTokens,
            float temperature,
            float topP,
            int topK,
            float repeatPenalty,
            TokenCallback callback
    );

    // Native C++ case-sensitive authentication & key derivation
    public native boolean nativeVerifyActivation(String candidate);
    public native byte[] nativeDeriveStorageKey(String secret);
    public native String nativeHashPin(String pin, String saltHex);
}
