package com.codelabchaos.synthoverseer.commands;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Stable usage strings for SynthOverseer commands that use permissive raw argument parsing. */
public final class CustomCommandUsage {

    private CustomCommandUsage() {}

    @Nullable
    public static String usageFor(@Nonnull String commandName) {
        return switch (commandName) {
            case OsYoloCommand.NAME -> "/os-yolo on [guided|random] [interval_seconds] [max_consecutive] [first prompt...]"
                    + " | /os-yolo off"
                    + " | /os-yolo step"
                    + " | /os-yolo status"
                    + " | /os-yolo interval <seconds>"
                    + " | /os-yolo max <count>"
                    + " | /os-yolo mode <guided|random>";
            case OsSmokeCommand.NAME -> "/os-smoke run [interval_seconds] [count]"
                    + " | /os-smoke step"
                    + " | /os-smoke tool <tool_name>"
                    + " | /os-smoke stop"
                    + " | /os-smoke status"
                    + " | /os-smoke reset"
                    + " | /os-smoke cases";
            case OsVillageCommand.NAME -> "/os-village plan [tree|rect] [buildings] [radius] [close|normal|spread]"
                    + " | /os-village [tree|rect] [buildings] [radius] [close|normal|spread]"
                    + " | /os-village undo [latest|all]";
            default -> null;
        };
    }
}
