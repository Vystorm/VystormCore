package com.viaversion.viaversion.api;

import java.util.UUID;

/** Test stand-in with the two overloads of ViaVersion 5.13.0 that Core could mix up. */
public interface ViaAPI<T> {
    int getPlayerVersion(T player);
    int getPlayerVersion(UUID player);
}
