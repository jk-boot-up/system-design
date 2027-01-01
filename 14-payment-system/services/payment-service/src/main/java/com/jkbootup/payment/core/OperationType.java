package com.jkbootup.payment.core;

/** What the provider can be asked to do. Only CAPTURE and REFUND move money, so only they write to the ledger. */
public enum OperationType { AUTHORIZE, CAPTURE, VOID, REFUND }
