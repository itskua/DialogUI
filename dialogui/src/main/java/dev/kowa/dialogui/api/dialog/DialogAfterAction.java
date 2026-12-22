package dev.kowa.dialogui.api.dialog;

import java.util.Locale;

/**
 * Controls what the Minecraft client does after a dialog button is clicked,
 * matching Minecraft's native {@code after_action} field on {@code DialogBase}.
 */
public enum DialogAfterAction {
    /** Keeps the current dialog open (requires {@code pause = false} per Minecraft client rules). */
    NONE,
    /** Closes the dialog and returns to the previous non-dialog screen. */
    CLOSE,
    /** Replaces the dialog with Minecraft's "Waiting for Response" screen until the server replies. */
    WAIT_FOR_RESPONSE;

    public static DialogAfterAction parse(String raw) {
        if (raw == null || raw.isBlank()) return NONE;
        String norm = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return switch (norm) {
            case "none" -> NONE;
            case "close" -> CLOSE;
            case "wait_for_response", "wait" -> WAIT_FOR_RESPONSE;
            default -> throw new IllegalArgumentException(
                "Unknown after-action '" + raw + "' (expected: none, close, wait_for_response)");
        };
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
