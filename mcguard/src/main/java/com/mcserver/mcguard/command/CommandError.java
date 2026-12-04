package com.mcserver.mcguard.command;

/** Thrown by command handlers to stop with a user-facing error message. */
public final class CommandError extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CommandError(String message) {
        super(message, null, false, false);
    }
}
