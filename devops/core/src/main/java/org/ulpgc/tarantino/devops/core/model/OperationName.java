package org.ulpgc.tarantino.devops.core.model;

import java.util.regex.Pattern;

/** The name of a desktop operation, {@code <area>.<operation>} as {@code deployment.deploy} (SPEC §14.2). */
public record OperationName(String area, String operation) {

    private static final Pattern PART = Pattern.compile("[a-z][a-z0-9-]*");
    private static final String SEPARATOR = ".";

    public OperationName {
        if (area == null || operation == null || !PART.matcher(area).matches() || !PART.matcher(operation).matches()) {
            throw new IllegalArgumentException("An operation is named <area>.<operation> in lowercase: " + area + SEPARATOR + operation);
        }
    }

    public static OperationName parse(String name) {
        int separator = name == null ? -1 : name.indexOf(SEPARATOR);
        if (separator < 0) {
            throw new IllegalArgumentException("An operation is named <area>.<operation>: " + name);
        }
        return new OperationName(name.substring(0, separator), name.substring(separator + 1));
    }

    @Override
    public String toString() {
        return area + SEPARATOR + operation;
    }
}
