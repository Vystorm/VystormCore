package Vystorm.vystorm_core.screen.html.internal;

/** An HTML screen could not be rendered; the message is a short reason ("too large", "too slow", "invalid: ..."). */
public final class HtmlRenderException extends Exception {
    public HtmlRenderException(String reason) { super(reason); }
    public HtmlRenderException(String reason, Throwable cause) { super(reason, cause); }
}
