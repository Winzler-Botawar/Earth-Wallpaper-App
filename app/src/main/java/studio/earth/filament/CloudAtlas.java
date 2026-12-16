package studio.earth.filament;

import java.nio.ByteBuffer;

// Name retained for the existing JNI cloud mosaic ABI.
final class CloudAtlas {
    static {System.loadLibrary("earthclouds");}
    static native boolean merge(ByteBuffer[] frames,ByteBuffer base,ByteBuffer out,int region);
}
