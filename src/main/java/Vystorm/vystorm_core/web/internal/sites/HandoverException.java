package Vystorm.vystorm_core.web.internal.sites;

/** A handover token that cannot be opened; {@link #code()} is {@code expired}, {@code malformed}, {@code bad-key} or {@code wrong-site}. */
public final class HandoverException extends Exception {
    private final String code;

    public HandoverException(String code) {
        super(code);
        this.code = code;
    }

    public String code() { return code; }
}
