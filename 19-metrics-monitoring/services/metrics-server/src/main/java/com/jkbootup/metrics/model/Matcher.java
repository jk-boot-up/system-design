package com.jkbootup.metrics.model;

import java.util.regex.Pattern;

/** One condition on one label. Regular expressions are anchored at both ends: {@code job=~"api"} does not match "api-gateway". */
public record Matcher(String name, Op op, String value, Pattern pattern) {
    public enum Op {
        EQ("="), NE("!="), RE("=~"), NRE("!~");
        public final String text;

        Op(String text) {
            this.text = text;
        }
    }

    public Matcher(String name, Op op, String value) {
        this(name, op, value, op == Op.RE || op == Op.NRE ? Pattern.compile("(?s:" + value + ")") : null);
    }

    public static Matcher eq(String name, String value) {
        return new Matcher(name, Op.EQ, value);
    }

    public boolean matches(String actual) {
        return switch (op) {
            case EQ -> value.equals(actual);
            case NE -> !value.equals(actual);
            case RE -> pattern.matcher(actual).matches();
            case NRE -> !pattern.matcher(actual).matches();
        };
    }

    @Override
    public String toString() {
        return name + op.text + '"' + value + '"';
    }
}
