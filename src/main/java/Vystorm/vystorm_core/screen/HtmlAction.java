package Vystorm.vystorm_core.screen;

import java.util.Map;

/**
 * What a player did on an HTML screen (since 0.90.0, capability {@code screen-html}): clicked a link, a button or a
 * submit button. Text fields, text areas and selects are filled in by Core itself; their current values travel in
 * {@link #form()} with every action.
 *
 * @param elementId the element's {@code id}, or {@code el-<n>} (n = position among the interactive elements)
 * @param name      the element's {@code name} attribute, or empty
 * @param kind      LINK, BUTTON or SUBMIT
 * @param value     {@code href} of a link, {@code value} of a button
 * @param form      current values of all fields by {@code name} (fields without a name by id)
 */
public record HtmlAction(String elementId, String name, Kind kind, String value, Map<String, String> form) {
    /** What was clicked: a link ({@code <a href>}), a button, or a submit button ({@code type=submit}). */
    public enum Kind { LINK, BUTTON, SUBMIT }

    public HtmlAction { form = Map.copyOf(form); }
}
