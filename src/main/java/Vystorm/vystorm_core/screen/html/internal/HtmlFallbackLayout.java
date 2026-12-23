package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenWidget;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The same HTML screen for players whose client cannot draw the map canvas (no Core pack, floating screens): text
 * blocks as labels, links and buttons as buttons, fields as inputs, in reading order, one row each, split into pages
 * with Back/Next. Element ids are the ones the canvas version uses, so actions look the same to the plugin.
 */
public final class HtmlFallbackLayout {
    public static final String NEXT = "vy-next", BACK = "vy-back";
    static final double ROW = 0.085, GAP = 0.012;
    private static final Set<String> BLOCKS = Set.of("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "section",
            "article", "header", "footer", "blockquote", "pre", "table", "ul", "ol", "form", "label", "caption", "br", "hr");

    private HtmlFallbackLayout() { }

    /** One line of the plain version: a text, a button (links, buttons, boxes) or a field, with the element's id. */
    public record Row(String id, ScreenWidget.Kind kind, String text) { }

    /** The rows of {@code doc} in reading order; {@code fields} = typed values by id (boxes: "true"/"false"). */
    public static List<Row> rows(Document doc, Map<String, String> fields) {
        List<Row> rows = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        walk(doc.body(), rows, line, fields, new int[] { 0 });
        flush(rows, line);
        return rows;
    }

    /** The pages of {@code doc} for a panel of {@code width x height} panel units; {@code fields} = typed values by id. */
    public static List<ScreenLayout> pages(Document doc, Map<String, String> fields, double width, double height) {
        List<Row> rows = rows(doc, fields);
        int perPage = Math.max(1, (int) Math.floor((height - ROW - GAP) / (ROW + GAP)));
        if (rows.size() <= (int) Math.floor(height / (ROW + GAP))) perPage = rows.size();
        List<ScreenLayout> pages = new ArrayList<>();
        for (int start = 0; start < Math.max(1, rows.size()); start += perPage) {
            List<ScreenWidget> widgets = new ArrayList<>();
            double v = 0;
            for (Row row : rows.subList(start, Math.min(rows.size(), start + perPage))) {
                widgets.add(switch (row.kind()) {
                    case BUTTON -> ScreenWidget.button(row.id(), 0, v, width, ROW, row.text());
                    case INPUT -> ScreenWidget.input(row.id(), 0, v, width, ROW, row.text());
                    default -> ScreenWidget.label(row.id(), 0, v, width, ROW, row.text());
                });
                v += ROW + GAP;
            }
            boolean more = start + perPage < rows.size();
            if (start > 0) widgets.add(ScreenWidget.button(BACK, 0, height - ROW, width / 2 - GAP / 2, ROW, "<"));
            if (more) widgets.add(ScreenWidget.button(NEXT, width / 2 + GAP / 2, height - ROW, width / 2 - GAP / 2, ROW, ">"));
            pages.add(new ScreenLayout(width, height, widgets));
            if (rows.isEmpty()) break;
        }
        return pages;
    }

    private static void walk(Element element, List<Row> rows, StringBuilder line, Map<String, String> fields, int[] counter) {
        for (Node node : element.childNodes()) {
            if (node instanceof TextNode text) {
                line.append(text.text());
                continue;
            }
            if (!(node instanceof Element child)) continue;
            String tag = child.tagName();
            if (tag.equals("script") || tag.equals("style") || tag.equals("head")) continue;
            if (HtmlSession.interactive(child)) {
                counter[0]++;
                flush(rows, line);
                String id = child.id().isEmpty() ? "el-" + counter[0] : child.id();
                rows.add(row(child, id, fields));
                continue;
            }
            boolean block = BLOCKS.contains(tag);
            if (block) flush(rows, line);
            if (tag.equals("td") || tag.equals("th")) line.append(line.isEmpty() ? "" : "   ");
            walk(child, rows, line, fields, counter);
            if (block) flush(rows, line);
        }
    }

    private static Row row(Element element, String id, Map<String, String> fields) {
        String tag = element.tagName(), type = element.attr("type").toLowerCase(java.util.Locale.ROOT);
        String typed = fields.get(id);
        return switch (tag) {
            case "a" -> new Row(id, ScreenWidget.Kind.BUTTON, element.text());
            case "button" -> new Row(id, ScreenWidget.Kind.BUTTON, element.text());
            case "select" -> {
                String value = typed;
                if (value == null) {
                    Element chosen = element.selectFirst("option[selected]");
                    if (chosen == null) chosen = element.selectFirst("option");
                    value = chosen == null ? "" : chosen.hasAttr("value") ? chosen.attr("value") : chosen.text();
                }
                yield new Row(id, ScreenWidget.Kind.BUTTON, value + "  \u25BE");
            }
            case "textarea" -> new Row(id, ScreenWidget.Kind.INPUT, typed != null ? typed : element.text());
            default -> switch (type) {
                case "checkbox", "radio" -> {
                    boolean on = typed != null ? Boolean.parseBoolean(typed) : element.hasAttr("checked");
                    String label = element.attr("name") + (element.hasAttr("value") && type.equals("radio") ? ": " + element.attr("value") : "");
                    yield new Row(id, ScreenWidget.Kind.BUTTON, (on ? "\u2611 " : "\u2610 ") + label);
                }
                case "submit", "button", "reset", "image" -> new Row(id, ScreenWidget.Kind.BUTTON,
                        element.hasAttr("value") ? element.attr("value") : type);
                default -> new Row(id, ScreenWidget.Kind.INPUT, label(element) + (typed != null ? typed : element.attr("value")));
            };
        };
    }

    private static String label(Element input) {
        String name = input.hasAttr("placeholder") ? input.attr("placeholder") : input.attr("name");
        return name.isEmpty() ? "" : name + ": ";
    }

    private static void flush(List<Row> rows, StringBuilder line) {
        String text = line.toString().replaceAll("\\s+", " ").trim();
        if (!text.isEmpty()) rows.add(new Row("text-" + rows.size(), ScreenWidget.Kind.LABEL, text));
        line.setLength(0);
    }
}
