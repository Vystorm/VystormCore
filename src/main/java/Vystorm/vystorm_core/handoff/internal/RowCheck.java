package Vystorm.vystorm_core.handoff.internal;

/**
 * Whether a stored row may be read on this server. Pure, so the rules are tested without a server.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public enum RowCheck {
    /** Readable. */
    OK,
    /** Written by a newer schema of the plugin than this server has. */
    NEWER_SCHEMA,
    /** Written by a newer Minecraft (data version) than this server runs: items in it cannot be read here. */
    NEWER_MINECRAFT;

    /**
     * @param serverDataVersion this server's Minecraft data version, 0 when unknown (then the stamp is not compared)
     */
    public static RowCheck of(HandoffStore.StoredRow row, int registeredSchema, int serverDataVersion) {
        if (row.schema() > registeredSchema) return NEWER_SCHEMA;
        if (serverDataVersion > 0 && row.dataVersion() > serverDataVersion) return NEWER_MINECRAFT;
        return OK;
    }
}
