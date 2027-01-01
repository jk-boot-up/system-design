package com.jkbootup.editor.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The older list algorithm (a replicated growable array) in its shortest form: each letter remembers only the letter to its left, and letters with the
 * same left neighbour stand with the newest first. Here to show what the two-sided tree is good for; nothing uses it.
 */
final class RgaReference {
    record Item(int time, int site, Item left, char letter) {
        boolean newerThan(Item o) {
            return time != o.time ? time > o.time : site > o.site;
        }
    }

    private final List<Item> items = new ArrayList<>();

    void add(Item item) {
        int i = item.left == null ? 0 : items.indexOf(item.left) + 1;
        while (i < items.size() && items.get(i).newerThan(item)) i++;
        items.add(i, item);
    }

    List<Item> typeBackwards(int site, String word) {
        List<Item> typed = new ArrayList<>();
        for (int i = word.length() - 1, time = 1; i >= 0; i--, time++) {
            Item item = new Item(time, site, null, word.charAt(i));
            add(item);
            typed.add(item);
        }
        return typed;
    }

    String text() {
        StringBuilder s = new StringBuilder();
        items.forEach(i -> s.append(i.letter));
        return s.toString();
    }
}
