package reviews.discussion;

import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor;
import org.intellij.markdown.html.HtmlGenerator;
import org.intellij.markdown.parser.MarkdownParser;
import org.jsoup.Jsoup;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import java.util.concurrent.CancellationException;
import java.util.regex.Pattern;

// Descriptions, comments and previews are untrusted. Only sanitized HTML leaves this class.
public final class Markdown {
    private static final Pattern EMOJI = Pattern.compile(":([a-z0-9_+-]{1,40}):");
    private static final Safelist SAFE = new Safelist().addTags(
        "p", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "code", "blockquote", "br",
        "em", "strong", "del", "b", "i", "s", "hr", "ul", "ol", "li", "table", "tr", "td", "th", "thead", "tbody");

    public static String markdown(String source) {
        return "<html><body>" + fragment(source) + "</body></html>";
    }

    static String fragment(String source) {
        var flavor = new GFMFlavourDescriptor();
        var tree = new MarkdownParser(flavor, false, () -> {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        }).buildMarkdownTreeFromString(source);
        var html = new HtmlGenerator(source, tree, flavor, false)
            .generateHtml(new HtmlGenerator.DefaultTagRenderer((node, tag, attributes) -> attributes, false));
        var body = new Cleaner(SAFE).clean(Jsoup.parseBodyFragment(html)).body();
        if (source.indexOf(':') >= 0 && EMOJI.matcher(source).find()) {
            body.forEachNode(node -> {
                if (!(node instanceof TextNode text) || text.getWholeText().indexOf(':') < 0) return;
                for (var parent = text.parent(); parent != null; parent = parent.parent()) {
                    if ("code".equals(parent.normalName()) || "pre".equals(parent.normalName())) return;
                }
                text.text(EMOJI.matcher(text.getWholeText()).replaceAll(m -> Emoji.glyph(m.group(1))));
            });
        }
        return body.html();
    }
}
