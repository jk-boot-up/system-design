package com.jkbootup.search.core.text;

/** One word of a text: the index term, its position in words, and where it stands in the original text (needed for highlighting). */
public record Token(String term, int position, int start, int end) { }
