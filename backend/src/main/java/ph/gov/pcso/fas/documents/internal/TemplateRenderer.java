package ph.gov.pcso.fas.documents.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A small, logic-less template language for the approved document templates (a subset of Mustache):
 * <ul>
 * <li>{@code {{field}}} or {@code {{a.b}}}: the value, HTML-escaped (there is no unescaped form);</li>
 * <li>{@code {{#list}}…{{/list}}}: repeated for each element of a list (each element's fields over the outer ones),
 * or shown once when the value is true or a non-empty text;</li>
 * <li>{@code {{^name}}…{{/name}}}: shown when the value is missing, false, empty text or an empty list.</li>
 * </ul>
 * Template text itself is kept as approved; {@link #problems} refuses scripts, event handlers and javascript: links.
 */
final class TemplateRenderer {

    private static final Pattern TAG = Pattern.compile("\\{\\{\\s*([#^/]?)\\s*([A-Za-z0-9_.]+)\\s*}}");
    private static final Pattern UNSAFE = Pattern.compile("(?is)<\\s*(script|iframe|object|embed)\\b|\\son[a-z]+\\s*=|javascript:");

    private TemplateRenderer() {
    }

    /** What is wrong with a template: unsafe markup or unbalanced sections. Empty if it can be approved. */
    static List<String> problems(String template) {
        var out = new ArrayList<String>();
        if (template == null || template.isBlank()) {
            out.add("The template is empty");
            return out;
        }
        // the quick check of the text, then the allow-list over the page as a browser reads it (TemplateSafety)
        var refused = UNSAFE.matcher(template).find() ? List.of("scripts") : TemplateSafety.problems(template);
        if (!refused.isEmpty()) {
            out.add("Scripts, frames, event handlers and javascript: links are not allowed in templates");
            if (!refused.equals(List.of("scripts"))) {
                out.add("Not allowed in a template: " + String.join(", ", refused));
            }
        }
        var open = new ArrayList<String>();
        var m = TAG.matcher(template);
        while (m.find()) {
            switch (m.group(1)) {
                case "#", "^" -> open.add(m.group(2));
                case "/" -> {
                    if (open.isEmpty() || !open.remove(open.size() - 1).equals(m.group(2))) {
                        out.add("Section {{/" + m.group(2) + "}} closes nothing that is open");
                        return out;
                    }
                }
                default -> {
                }
            }
        }
        if (!open.isEmpty()) {
            out.add("Section {{#" + open.get(open.size() - 1) + "}} is not closed");
        }
        return out;
    }

    static String render(String template, Map<String, Object> data) {
        var sb = new StringBuilder();
        var stack = new ArrayList<Map<String, Object>>();
        stack.add(data);
        render(template, stack, sb);
        return sb.toString();
    }

    private static void render(String t, List<Map<String, Object>> stack, StringBuilder out) {
        var m = TAG.matcher(t);
        int pos = 0;
        while (m.find(pos)) {
            out.append(t, pos, m.start());
            var kind = m.group(1);
            var name = m.group(2);
            if (kind.isEmpty()) {
                out.append(escape(lookup(stack, name)));
                pos = m.end();
                continue;
            }
            if (kind.equals("/")) { // stray close (problems() refuses these); skip it
                pos = m.end();
                continue;
            }
            var end = closing(t, m.end(), name);
            var body = t.substring(m.end(), end.start);
            var value = lookup(stack, name);
            if (kind.equals("#")) {
                if (value instanceof Collection<?> items) {
                    for (var item : items) {
                        stack.add(context(item));
                        try {
                            render(body, stack, out);
                        } finally {
                            stack.remove(stack.size() - 1);
                        }
                    }
                } else if (truthy(value)) {
                    if (value instanceof Map<?, ?>) {
                        stack.add(context(value));
                        try {
                            render(body, stack, out);
                        } finally {
                            stack.remove(stack.size() - 1);
                        }
                    } else {
                        render(body, stack, out);
                    }
                }
            } else if (!truthy(value)) {
                render(body, stack, out);
            }
            pos = end.end;
        }
        out.append(t.substring(pos));
    }

    private record Span(int start, int end) {
    }

    /** The matching {{/name}}, counting nested sections of the same name. */
    private static Span closing(String t, int from, String name) {
        var m = TAG.matcher(t);
        int depth = 1;
        int pos = from;
        while (m.find(pos)) {
            if (m.group(2).equals(name)) {
                if (m.group(1).equals("#") || m.group(1).equals("^")) {
                    depth++;
                } else if (m.group(1).equals("/") && --depth == 0) {
                    return new Span(m.start(), m.end());
                }
            }
            pos = m.end();
        }
        return new Span(t.length(), t.length());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> context(Object item) {
        if (item instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        var m = new HashMap<String, Object>();
        m.put(".", item);
        return m;
    }

    private static Object lookup(List<Map<String, Object>> stack, String name) {
        for (int i = stack.size() - 1; i >= 0; i--) {
            Object v = stack.get(i);
            var found = true;
            for (var part : name.split("\\.")) {
                if (v instanceof Map<?, ?> map && map.containsKey(part)) {
                    v = map.get(part);
                } else {
                    found = false;
                    break;
                }
            }
            if (found) {
                return v;
            }
        }
        return null;
    }

    private static boolean truthy(Object v) {
        return v != null && !Boolean.FALSE.equals(v) && !(v instanceof String s && s.isEmpty()) && !(v instanceof Collection<?> c && c.isEmpty());
    }

    static String escape(Object v) {
        if (v == null) {
            return "";
        }
        var s = v.toString();
        var sb = new StringBuilder(s.length());
        for (var ch : s.toCharArray()) {
            switch (ch) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(ch);
            }
        }
        return sb.toString();
    }
}
