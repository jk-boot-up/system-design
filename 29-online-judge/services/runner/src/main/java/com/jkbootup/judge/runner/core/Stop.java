package com.jkbootup.judge.runner.core;

/** Why a run ended: by itself, or because the supervisor stopped it. */
public enum Stop { NONE, CPU, WALL, MEMORY, OUTPUT }
