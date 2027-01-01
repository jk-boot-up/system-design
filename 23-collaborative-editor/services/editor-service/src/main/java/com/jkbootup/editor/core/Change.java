package com.jkbootup.editor.core;

/** What an operation did to the visible text: at {@code index}, {@code removed} characters went away and {@code inserted} came. */
public record Change(int index, int removed, String inserted) {

    public String applyTo(String text) {
        return text.substring(0, index) + inserted + text.substring(index + removed);
    }
}
