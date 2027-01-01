package com.jkbootup.hotel.inventory;

/** The ways to keep two guests from taking the last room. All but one of them work. */
public enum Strategy {
    /** Read, decide in Java, write the new number. Two guests read the same number. Only the laboratory may use it. */
    UNPROTECTED,
    /** Lock the nights, in date order, before looking at them. */
    PESSIMISTIC,
    /** Look without a lock; the write is refused when the version has moved, and the caller starts again. */
    OPTIMISTIC,
    /** One update that adds only when the limit allows it: the database checks and writes under one lock. The default. */
    CONDITIONAL
}
