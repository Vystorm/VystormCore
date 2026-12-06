package Vystorm.vystorm_core.packet.looks;

/** Active block look. A fixed vanilla state has a null family. Resolve again after restart for the current server's wire id. */
public record BlockLook(String key, LookFamily family, int wireId, String blockState) {}
