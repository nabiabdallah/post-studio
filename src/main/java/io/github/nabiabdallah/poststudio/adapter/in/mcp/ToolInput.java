package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import io.github.nabiabdallah.poststudio.domain.InvalidInputException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.UUID;

/** Strict reading of tool arguments: a wrong type is INVALID_INPUT, never a crash. */
final class ToolInput {

    private final Map<String, Object> arguments;

    ToolInput(Map<String, Object> arguments) {
        this.arguments = arguments == null ? Map.of() : arguments;
    }

    /** Null when absent. */
    String string(String name) {
        var value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            return s;
        }
        throw new InvalidInputException("An argument has the wrong type");
    }

    UUID uuid(String name) {
        var value = string(name);
        try {
            if (value == null || value.length() != 36) {
                throw new IllegalArgumentException();
            }
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidInputException("The post id is not valid");
        }
    }

    /** Null when absent. */
    Integer integer(String name) {
        var value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Integer i) {
            return i;
        }
        if (value instanceof Long l && l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) {
            return l.intValue();
        }
        if (value instanceof Double d && d == Math.rint(d) && Math.abs(d) < Integer.MAX_VALUE) {
            return d.intValue();
        }
        throw new InvalidInputException("An argument has the wrong type");
    }

    /** ISO-8601 with an offset (or Z). */
    Instant offsetDateTime(String name) {
        var value = string(name);
        try {
            return OffsetDateTime.parse(value == null ? "" : value).toInstant();
        } catch (DateTimeParseException e) {
            throw new InvalidInputException("The date must be ISO-8601 with an offset");
        }
    }
}
