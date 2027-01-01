package com.jkbootup.editor.core;

import java.util.SplittableRandom;

final class Texts {
    private static final String[] WORDS = {"a", "e", "i", "o", "u", "river ", "stone ", "lamp", "window ", "paper", "\n", "ü", "語", "😀", "north ", "seven", " "};

    private Texts() { }

    static String word(SplittableRandom r) {
        return WORDS[r.nextInt(WORDS.length)];
    }
}
