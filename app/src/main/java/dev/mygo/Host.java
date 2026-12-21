package dev.mygo;

/**
 * Link-time compatibility stub.
 *
 * <p>The Go core's audio decoder links {@code github.com/egoist/mygo/audio},
 * whose Android file pulls in the mygo mobile runtime. That runtime installs
 * the library's single {@code JNI_OnLoad}, which looks up {@code dev.mygo.Host}
 * and {@code dev.mygo.Native} before returning. Fujitone never starts the mygo
 * host (playback runs through the gomobile bind runtime), so these callbacks
 * are never invoked; they exist only so the class lookup succeeds at load time.
 */
public final class Host {
    private Host() {}

    public static byte[] call(byte[] message) {
        return new byte[0];
    }
}
