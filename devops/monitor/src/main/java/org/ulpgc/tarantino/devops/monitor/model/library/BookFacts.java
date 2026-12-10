package org.ulpgc.tarantino.devops.monitor.model.library;

import java.util.Optional;
import java.util.regex.Pattern;

/** A book's title, author and language, each null when unknown (SPEC §14.6). */
public record BookFacts(String title, String author, String language) {

    public static final BookFacts UNKNOWN = new BookFacts(null, null, null);
    private static final Pattern TITLE = field("Title");
    private static final Pattern AUTHOR = field("Author");
    private static final Pattern LANGUAGE = field("Language");

    /** The fields of a Project Gutenberg header, as the indexer reads them (SPEC §4.6). */
    public static BookFacts fromHeader(String header) {
        return new BookFacts(value(TITLE, header), value(AUTHOR, header), value(LANGUAGE, header));
    }

    private static Pattern field(String name) {
        return Pattern.compile("^" + name + ":[ \\t]*(.+)$", Pattern.MULTILINE | Pattern.UNIX_LINES);
    }

    private static String value(Pattern pattern, String header) {
        return Optional.ofNullable(header).flatMap(text -> pattern.matcher(text).results().findFirst()).map(match -> match.group(1).strip()).orElse(null);
    }
}
