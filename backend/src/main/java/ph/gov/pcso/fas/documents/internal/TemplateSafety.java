package ph.gov.pcso.fas.documents.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

/**
 * Whether a document template is safe to print and to send: an allow-list over the page as a browser reads it.
 *
 * <p>The template is parsed the way a browser parses it, so how a tag or an attribute is spelt (a slash for a space, a
 * character written as an entity, upper case) makes no difference. Only the elements a printed form is made of are
 * allowed (text, tables, pictures, styles and drawings); nothing that runs, loads from elsewhere, sends data or moves
 * the reader to another page. A picture or link is embedded data, a place on the same page, or a value the system
 * fills in; a link to click may also be a web or mail address.
 */
final class TemplateSafety {

    private static final Set<String> ELEMENTS = Set.of(
            // the page as the parser wraps it
            "html", "head", "body", "#root",
            // text
            "div", "span", "p", "br", "hr", "b", "strong", "i", "em", "u", "s", "small", "sub", "sup", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "blockquote",
            "center", "font", "label", "ul", "ol", "li", "section", "header", "footer", "article", "main", "figure", "figcaption", "address",
            // tables
            "table", "thead", "tbody", "tfoot", "tr", "td", "th", "col", "colgroup", "caption",
            // pictures, links, styles
            "img", "a", "style",
            // drawings (an official form taken from its PDF)
            "svg", "g", "path", "use", "defs", "clippath", "image", "rect", "line", "circle", "ellipse", "polygon", "polyline", "text", "tspan", "symbol", "title",
            "desc", "lineargradient", "radialgradient", "stop", "mask", "pattern");

    /** Attributes that name something to load or somewhere to go. */
    private static final Set<String> ADDRESSES = Set.of("href", "xlink:href", "src");
    /** Attributes that load, send or run in ways a printed form never needs. */
    private static final Set<String> REFUSED = Set.of("srcdoc", "srcset", "formaction", "action", "ping", "background", "poster", "data", "lowsrc", "dynsrc",
            "http-equiv", "manifest", "codebase", "archive", "usemap", "target", "xml:base", "from", "to", "values", "attributename");
    /** Attributes whose value is CSS or may point with url(). */
    private static final Set<String> STYLED = Set.of("style", "clip-path", "fill", "stroke", "mask", "filter", "marker-start", "marker-mid", "marker-end");

    private static final Pattern FILLED_IN = Pattern.compile("^\\{\\{\\s*[A-Za-z0-9_.]+\\s*}}$");
    private static final Pattern PICTURE = Pattern.compile("^data:image/(png|jpeg|jpg|gif|webp);base64,[A-Za-z0-9+/=\\s]*$");
    private static final Pattern WEB = Pattern.compile("^(https?://|mailto:)[^\\s\"'<>]*$");
    private static final Pattern CSS_COMMENT = Pattern.compile("(?s)/\\*.*?\\*/");
    private static final Pattern CSS_URL = Pattern.compile("url\\(\\s*(['\"]?)([^)]*?)\\1\\s*\\)");
    private static final Pattern CSS_ACTIVE = Pattern.compile("@import|expression\\s*\\(|javascript:|vbscript:|behavior\\s*:|-moz-binding|@font-face|@namespace");

    private TemplateSafety() {
    }

    /** What the template holds that is not allowed, each thing once; empty when it is safe. */
    static List<String> problems(String template) {
        var found = new java.util.LinkedHashSet<String>();
        var page = Parser.htmlParser().parseInput(template, "");
        for (var node : page.getAllElements()) {
            check(node, found);
            if (found.size() >= 5) {
                break;
            }
        }
        return new ArrayList<>(found);
    }

    private static void check(Element e, java.util.Set<String> found) {
        var tag = e.normalName();
        if (!ELEMENTS.contains(tag)) {
            found.add("<" + tag + ">");
            return;
        }
        if (tag.equals("style")) {
            for (var child : e.childNodes()) {
                if (child instanceof DataNode css && !cssSafe(css.getWholeData())) {
                    found.add("a style that loads or runs something");
                }
            }
        }
        for (var a : e.attributes()) {
            var name = a.getKey().toLowerCase(Locale.ROOT);
            var value = a.getValue() == null ? "" : a.getValue().strip();
            if (name.startsWith("on") || REFUSED.contains(name)) {
                found.add("the attribute " + name);
            } else if (ADDRESSES.contains(name)) {
                var ok = value.isEmpty() || value.startsWith("#") || FILLED_IN.matcher(value).matches() || PICTURE.matcher(value).matches()
                        || tag.equals("a") && name.equals("href") && WEB.matcher(value).matches();
                if (!ok) {
                    found.add(tag.equals("a") ? "a link that is not a web or mail address" : "a picture or drawing loaded from outside the template");
                }
            } else if (STYLED.contains(name) && !cssSafe(value)) {
                found.add("a style that loads or runs something");
            }
        }
    }

    /** CSS that only styles: no import, no script, and url() only to embedded data or a place on the same page. */
    private static boolean cssSafe(String css) {
        // as a browser reads it: comments gone, escapes (\\6a, \\j) resolved to nothing an attacker can hide behind
        var plain = CSS_COMMENT.matcher(css).replaceAll("").toLowerCase(Locale.ROOT);
        if (plain.indexOf('\\') >= 0 || CSS_ACTIVE.matcher(plain).find()) {
            return false;
        }
        var m = CSS_URL.matcher(plain);
        while (m.find()) {
            var target = m.group(2).strip();
            if (!target.startsWith("#") && !PICTURE.matcher(target).matches()) {
                return false;
            }
        }
        return !plain.replaceAll("url\\([^)]*\\)", "").contains("url(");
    }
}
