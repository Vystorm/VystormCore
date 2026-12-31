package Vystorm.vystorm_core.screen.html.internal;

import com.openhtmltopdf.extend.FSStream;
import com.openhtmltopdf.extend.FSStreamFactory;
import com.openhtmltopdf.java2d.api.BufferedImagePageProcessor;
import com.openhtmltopdf.java2d.api.Java2DRendererBuilder;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.render.BlockBox;
import com.openhtmltopdf.render.Box;
import com.openhtmltopdf.render.InlineLayoutBox;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.DataNode;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Lays out and paints an HTML document with CSS into one image of a given width, and records where its links,
 * buttons and form fields are. No scripts run (the engine has none), every external reference goes through
 * {@link HtmlAssets}, and the bundled DejaVu Sans is used for every font family so the output is the same on every
 * server. Call from any thread except the server/region threads; each render runs on Core's render thread with a
 * time limit.
 */
public class HtmlRenderer {
    /** Upper bounds of one render: document characters, page height in pixels, wall time. */
    public record Limits(int maxChars, int maxHeightPx, long maxNanos) {
        public static final Limits DEFAULT = new Limits(200_000, 8192, 5_000_000_000L);
    }

    private static final String SCHEME = "vasset";
    /**
     * Core's base styles, placed before the author's styles so they can be overridden: no page margin (the renderer
     * otherwise adds 36 pt on every side), DejaVu Sans for every element (unquoted and generic family names would fall
     * through to the server's system fonts, which differ between servers or are missing on headless ones), and visible form fields (the renderer draws
     * fields as boxes; Core paints their values afterwards, see {@link #paintFields}).
     */
    static final String BASE_CSS = "@page{margin:0}*{font-family:'Vystorm Sans' !important}"
            + "input,select,textarea{display:inline-block;min-width:120px;min-height:1.4em;border:1px solid #888;"
            + "background:#fff;color:#000;padding:2px 4px;font-size:16px}textarea{min-height:3.2em}";
    /** Names the bundled font answers to: CSS generic families, Java's logical fonts (the renderer's fallback for unknown names) and common web fonts. */
    private static final String[] FAMILIES = { "Vystorm Sans", "sans-serif", "serif", "monospace", "cursive", "fantasy", "system-ui",
            "SansSerif", "Serif", "Monospaced", "Dialog", "DialogInput", "Arial", "Helvetica", "Verdana", "Times New Roman",
            "Times", "Georgia", "Courier New", "Courier", "Segoe UI", "Roboto" };
    private static final ExecutorService RENDER = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "Vystorm HTML render");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile byte[] regular, bold, oblique;

    static {
        // The renderer's default logger prints every timing to standard error, which the console shows as warnings.
        HtmlLog.install(java.util.logging.Logger.getLogger("Vystorm HTML"));
    }

    /** Renders {@code html} (HTML5; malformed markup is repaired) with extra {@code css} at {@code widthPx}. */
    public HtmlFrame render(String html, String css, HtmlAssets assets, int widthPx, Limits limits) throws HtmlRenderException {
        if (html == null) throw new HtmlRenderException("invalid: no document");
        if (html.length() + (css == null ? 0 : css.length()) > limits.maxChars()) throw new HtmlRenderException("too large");
        if (widthPx < 16 || widthPx > 8192) throw new HtmlRenderException("invalid: width " + widthPx);
        // The time limit starts when the render starts: waiting behind other screens' renders is not the page's fault.
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        long[] start = new long[1];
        Future<HtmlFrame> job = RENDER.submit(() -> {
            start[0] = System.nanoTime();
            started.countDown();
            return renderNow(html, css, assets, widthPx, limits, start[0], null);
        });
        try {
            started.await();
            return job.get(limits.maxNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            job.cancel(true);
            throw new HtmlRenderException("too slow");
        } catch (InterruptedException e) {
            job.cancel(true);
            Thread.currentThread().interrupt();
            throw new HtmlRenderException("interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HtmlRenderException h) throw h;
            throw new HtmlRenderException("invalid: " + cause, cause);
        }
    }

    /**
     * One render. {@code canvas} is null on the first pass; when html or body has a background colour, the page is
     * rendered once more with that colour as the {@code @page} background: the renderer paints neither over the whole
     * canvas, browsers do.
     */
    private HtmlFrame renderNow(String html, String css, HtmlAssets assets, int widthPx, Limits limits, long start, String canvas) throws Exception {
        org.jsoup.nodes.Document parsed = Jsoup.parse(html);
        parsed.head().prependElement("style").appendChild(new DataNode(BASE_CSS));
        if (css != null && !css.isBlank()) parsed.head().appendElement("style").appendChild(new DataNode(css));
        if (canvas != null) parsed.head().appendElement("style").appendChild(new DataNode("@page{background-color:" + canvas + "}"));
        org.w3c.dom.Document document = W3CDom.convert(parsed);

        var pages = new BufferedImagePageProcessor(BufferedImage.TYPE_INT_RGB, 1.0);
        var builder = new Java2DRendererBuilder();
        builder.withW3cDocument(document, SCHEME + ":/");
        builder.useFastMode();
        builder.useEnvironmentFonts(false);
        // Java2D lays out at 72 dpi: a page given in these millimetres gives 1 CSS px = 1 image px.
        builder.useDefaultPageSize(widthPx / 72f * 25.4f, limits.maxHeightPx() / 72f * 25.4f, Java2DRendererBuilder.PageSizeUnits.MM);
        builder.useUriResolver((base, uri) -> uri == null ? null : SCHEME + ":" + strip(uri));
        builder.useProtocolsStreamImplementation(new AssetStreams(assets), SCHEME);
        builder.useExternalResourceAccessControl((uri, type) -> uri != null && uri.startsWith(SCHEME + ":"),
                ExternalResourceControlPriority.RUN_AFTER_RESOLVING_URI);
        for (String family : FAMILIES) {
            builder.useFont(() -> new ByteArrayInputStream(font(false)), family, 400, BaseRendererBuilder.FontStyle.NORMAL, true);
            builder.useFont(() -> new ByteArrayInputStream(font(true)), family, 700, BaseRendererBuilder.FontStyle.NORMAL, true);
            builder.useFont(() -> new ByteArrayInputStream(obliqueFont()), family, 400, BaseRendererBuilder.FontStyle.ITALIC, true);
        }
        builder.toSinglePage(pages);
        List<HtmlHit> hits;
        BufferedImage page;
        try (var renderer = builder.buildJava2DRenderer()) {
            renderer.layout();
            if (Thread.currentThread().isInterrupted()) throw new HtmlRenderException("too slow");
            BlockBox root = root(renderer);
            // Refuse before painting: the image would be allocated at the full content height.
            double layoutScale = root.getWidth() <= 0 ? 1.0 : (double) widthPx / root.getWidth();
            if (root.getHeight() * layoutScale > limits.maxHeightPx()) throw new HtmlRenderException("too tall");
            if (canvas == null) {
                String colour = canvasBackground(root);
                if (colour != null) return renderNow(html, css, assets, widthPx, limits, start, colour);
            }
            renderer.writeSinglePage();
            page = pages.getPageImages().get(0);
            double scale = root.getWidth() <= 0 ? 1.0 : (double) page.getWidth() / root.getWidth();
            hits = new ArrayList<>();
            collect(document.getDocumentElement(), root, scale, page, hits, new int[] { 0 });
            paintFields(page, hits, document);
        }
        return new HtmlFrame(page, hits, System.nanoTime() - start);
    }

    /** The canvas colour a browser would paint as {@code #rrggbb}: html's background, else body's; null when neither has one. */
    private static String canvasBackground(BlockBox root) {
        Integer html = colour(root);
        if (html != null) return String.format("#%06x", html);
        for (Box child : root.getChildren())
            if (child.getElement() != null && "body".equalsIgnoreCase(child.getElement().getTagName())) {
                Integer body = colour(child);
                return body == null ? null : String.format("#%06x", body);
            }
        return null;
    }

    private static Integer colour(Box box) {
        if (box.getStyle() == null || !box.getStyle().isHasBackground()) return null;
        if (box.getStyle().getBackgroundColor() instanceof com.openhtmltopdf.css.parser.FSRGBColor c && c.getAlpha() > 0)
            return (c.getRed() << 16) | (c.getGreen() << 8) | c.getBlue();
        return null;
    }

    /** The renderer keeps its root box private; Core reads it after layout (pinned by RendererSpikeTest). */
    private static BlockBox root(Object renderer) throws HtmlRenderException {
        try {
            Field field = renderer.getClass().getDeclaredField("_root");
            field.setAccessible(true);
            return (BlockBox) field.get(renderer);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new HtmlRenderException("invalid: renderer layout not readable", e);
        }
    }

    private static void collect(Element element, BlockBox root, double scale, BufferedImage page, List<HtmlHit> out, int[] counter) {
        HtmlHit.Kind kind = kindOf(element);
        if (kind != null) {
            counter[0]++;
            Rectangle box = boxOf(root.getElementBoxes(element), scale, page);
            if (box != null) {
                String id = element.getAttribute("id");
                out.add(new HtmlHit(id.isEmpty() ? "el-" + counter[0] : id, element.getAttribute("name"), kind, valueOf(element, kind), box,
                        element.hasAttribute("checked"), kind == HtmlHit.Kind.SELECT ? options(element) : List.of()));
            }
        }
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling())
            if (child instanceof Element e) collect(e, root, scale, page, out, counter);
    }

    private static HtmlHit.Kind kindOf(Element element) {
        String tag = element.getTagName().toLowerCase(Locale.ROOT);
        String type = element.getAttribute("type").toLowerCase(Locale.ROOT);
        return switch (tag) {
            case "a" -> element.hasAttribute("href") ? HtmlHit.Kind.LINK : null;
            case "button" -> type.equals("submit") ? HtmlHit.Kind.SUBMIT : HtmlHit.Kind.BUTTON;
            case "input" -> switch (type) {
                case "hidden" -> null;
                case "checkbox" -> HtmlHit.Kind.CHECKBOX;
                case "radio" -> HtmlHit.Kind.RADIO;
                case "submit", "image" -> HtmlHit.Kind.SUBMIT;
                case "button", "reset" -> HtmlHit.Kind.BUTTON;
                default -> HtmlHit.Kind.INPUT;
            };
            case "textarea" -> HtmlHit.Kind.TEXTAREA;
            case "select" -> HtmlHit.Kind.SELECT;
            default -> null;
        };
    }

    private static String valueOf(Element element, HtmlHit.Kind kind) {
        return switch (kind) {
            case LINK -> element.getAttribute("href");
            case TEXTAREA -> element.getTextContent();
            case SELECT -> selected(element);
            default -> element.getAttribute("value");
        };
    }

    private static List<String> options(Element select) {
        List<String> out = new ArrayList<>();
        var options = select.getElementsByTagName("option");
        for (int i = 0; i < options.getLength(); i++) {
            Element option = (Element) options.item(i);
            out.add(option.hasAttribute("value") ? option.getAttribute("value") : option.getTextContent());
        }
        return out;
    }

    private static String selected(Element select) {
        String first = null;
        var options = select.getElementsByTagName("option");
        for (int i = 0; i < options.getLength(); i++) {
            Element option = (Element) options.item(i);
            String value = option.hasAttribute("value") ? option.getAttribute("value") : option.getTextContent();
            if (first == null) first = value;
            if (option.hasAttribute("selected")) return value;
        }
        return first == null ? "" : first;
    }

    private static Rectangle boxOf(List<Box> boxes, double scale, BufferedImage page) {
        Rectangle union = null;
        for (Box box : boxes) {
            int width = box instanceof InlineLayoutBox inline ? inline.getInlineWidth() : box.getWidth();
            Rectangle r = new Rectangle((int) Math.floor(box.getAbsX() * scale), (int) Math.floor(box.getAbsY() * scale),
                    (int) Math.ceil(width * scale), (int) Math.ceil(box.getHeight() * scale));
            if (r.width <= 0 || r.height <= 0) continue;
            union = union == null ? r : union.union(r);
        }
        if (union == null) return null;
        Rectangle clipped = union.intersection(new Rectangle(0, 0, page.getWidth(), page.getHeight()));
        return clipped.isEmpty() ? null : clipped;
    }

    /** Removes Core's own scheme prefix once; the rest is the URI exactly as the author wrote it. */
    private static String strip(String uri) {
        String text = uri.trim();
        return text.startsWith(SCHEME + ":") ? text.substring(SCHEME.length() + 1) : text;
    }

    /**
     * Draws what the renderer leaves empty: the value of text fields (dots for passwords), the chosen option of a
     * select with an arrow, the text of a textarea, and the mark of checked boxes and radios. Inside each field's box,
     * clipped to it, in the bundled font.
     */
    static void paintFields(BufferedImage page, List<HtmlHit> hits, org.w3c.dom.Document document) {
        var g = page.createGraphics();
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            java.awt.Font base = fieldFont();
            g.setColor(java.awt.Color.BLACK);
            for (HtmlHit hit : hits) {
                if (hit.kind() != HtmlHit.Kind.INPUT && hit.kind() != HtmlHit.Kind.TEXTAREA && hit.kind() != HtmlHit.Kind.SELECT
                        && hit.kind() != HtmlHit.Kind.CHECKBOX && hit.kind() != HtmlHit.Kind.RADIO) continue;
                Rectangle box = hit.box();
                Element element = byHit(document.getDocumentElement(), hit, new int[] { 0 });
                String type = element == null ? "" : element.getAttribute("type").toLowerCase(Locale.ROOT);
                g.setClip(box);
                if (type.equals("checkbox") || type.equals("radio")) {
                    if (element != null && element.hasAttribute("checked")) {
                        int inset = Math.max(2, Math.min(box.width, box.height) / 4);
                        g.fillRect(box.x + inset, box.y + inset, box.width - 2 * inset, box.height - 2 * inset);
                    }
                    continue;
                }
                String text = type.equals("password") ? "\u2022".repeat(hit.value().length()) : hit.value();
                if (hit.kind() == HtmlHit.Kind.SELECT) text = text + "  \u25BE";
                if (text.isEmpty()) continue;
                float size = Math.max(8f, Math.min(24f, (hit.kind() == HtmlHit.Kind.TEXTAREA ? 18 : box.height) * 0.6f));
                g.setFont(base.deriveFont(size));
                var metrics = g.getFontMetrics();
                int x = box.x + 5, y = box.y + (hit.kind() == HtmlHit.Kind.TEXTAREA ? metrics.getAscent() + 3
                        : (box.height - metrics.getHeight()) / 2 + metrics.getAscent());
                for (String line : text.split("\n")) {
                    g.drawString(line, x, y);
                    if (hit.kind() != HtmlHit.Kind.TEXTAREA) break;
                    y += metrics.getHeight();
                }
            }
        } finally {
            g.dispose();
        }
    }

    private static volatile java.awt.Font fieldFont;

    /** The bundled font as an AWT font, created once (the JDK copies stream fonts to a temp file on every create). */
    private static java.awt.Font fieldFont() {
        java.awt.Font cached = fieldFont;
        if (cached != null) return cached;
        try {
            return fieldFont = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new ByteArrayInputStream(font(false)));
        } catch (java.awt.FontFormatException | java.io.IOException e) {
            throw new IllegalStateException("bundled font unreadable", e);
        }
    }

    /** The element behind {@code hit}, found again by the same document-order count {@link #collect} used. */
    private static Element byHit(Element element, HtmlHit hit, int[] counter) {
        if (kindOf(element) != null) {
            counter[0]++;
            String id = element.getAttribute("id");
            if ((id.isEmpty() ? "el-" + counter[0] : id).equals(hit.id())) return element;
        }
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling())
            if (child instanceof Element e) {
                Element found = byHit(e, hit, counter);
                if (found != null) return found;
            }
        return null;
    }

    private static byte[] obliqueFont() {
        byte[] cached = oblique;
        if (cached != null) return cached;
        try (InputStream in = HtmlRenderer.class.getResourceAsStream("/screens/html/DejaVuSans-Oblique.ttf")) {
            if (in == null) throw new IllegalStateException("bundled font missing");
            return oblique = in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("bundled font unreadable", e);
        }
    }

    private static byte[] font(boolean heavy) {
        byte[] cached = heavy ? bold : regular;
        if (cached != null) return cached;
        try (InputStream in = HtmlRenderer.class.getResourceAsStream(heavy ? "/screens/html/DejaVuSans-Bold.ttf" : "/screens/html/DejaVuSans.ttf")) {
            if (in == null) throw new IllegalStateException("bundled font missing");
            byte[] bytes = in.readAllBytes();
            if (heavy) bold = bytes; else regular = bytes;
            return bytes;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("bundled font unreadable", e);
        }
    }

    /** Stream factory for {@code vasset:} URIs: everything goes through {@link HtmlAssets}. */
    private record AssetStreams(HtmlAssets assets) implements FSStreamFactory {
        @Override public FSStream getUrl(String url) {
            byte[] bytes = assets.load(strip(url)).orElse(null);
            return new FSStream() {
                @Override public InputStream getStream() { return bytes == null ? null : new ByteArrayInputStream(bytes); }
                @Override public Reader getReader() { return bytes == null ? null : new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8); }
            };
        }
    }
}
