package com.viaversion.viaversion.api;

/** Test stand-in for ViaVersion's entry point. */
public final class Via {
    public static ViaAPI<?> api;

    private Via() {}

    public static ViaAPI<?> getAPI() { return api; }
}
