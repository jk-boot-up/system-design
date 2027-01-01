package com.jkbootup.editor.store;

public enum Role {
    VIEWER, EDITOR, OWNER;

    public boolean mayWrite() {
        return this != VIEWER;
    }
}
