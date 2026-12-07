package com.jkbootup.notify.core;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Substitutes {{name}} placeholders. Values are HTML-escaped for email (bodies are HTML), left as-is for SMS and push. A missing parameter is an error, never an empty string. */
public final class TemplateRenderer {
    public static final class MissingParameterException extends RuntimeException {
        public final String name;
        public MissingParameterException(String name) { super("missing template parameter: " + name); this.name = name; }
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]{1,40})\\s*}}");

    private TemplateRenderer() {}

    public static String render(String template, Map<String, String> params, Channel channel) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = params.get(m.group(1));
            if (value == null) throw new MissingParameterException(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(channel == Channel.EMAIL ? escapeHtml(value) : value));
        }
        m.appendTail(out);
        return out.toString();
    }

    static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
