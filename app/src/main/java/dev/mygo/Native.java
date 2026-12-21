package dev.mygo;

/**
 * Link-time compatibility stub for the mygo runtime's Kotlin hook class.
 * See {@link Host}; these methods are only resolved by {@code JNI_OnLoad}
 * and are never called in Fujitone.
 */
public final class Native {
    private Native() {}

    public static String init(String name, String cls, long idBase) {
        return null;
    }

    public static byte[] invoke(String name, String sym, long handle, byte[] args, long call) {
        return null;
    }

    public static long direct(String name, String sym, long handle, long[] args) {
        return 0L;
    }

    public static void op(String name, String sym, long a, long status, byte[] data) {
    }
}
