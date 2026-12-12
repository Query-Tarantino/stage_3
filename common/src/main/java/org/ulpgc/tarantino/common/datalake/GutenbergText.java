package org.ulpgc.tarantino.common.datalake;

import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Splits a raw Gutenberg text at its start and end markers into the header and the body of the datalake (SPEC §4.6).
 * A text without both markers gives nothing: the crawler fails the book with {@code MISSING_MARKERS} (SPEC §4.5), and
 * {@code bench oracle} leaves it out.
 */
public final class GutenbergText {

    private static final Pattern START_MARKER =
            Pattern.compile("\\*\\*\\* ?START OF (THE|THIS) PROJECT GUTENBERG EBOOK[^\\n]*\\n");
    private static final Pattern END_MARKER =
            Pattern.compile("\\*\\*\\* ?END OF (THE|THIS) PROJECT GUTENBERG EBOOK");
    private static final int TEXT_START = 0;

    private GutenbergText() {
    }

    public static Optional<BookText> split(int bookId, String rawText) {
        String text = rawText.replace("\r\n", "\n");
        return marker(START_MARKER, text, TEXT_START).flatMap(start -> marker(END_MARKER, text, start.end())
                .map(end -> new BookText(bookId, text.substring(TEXT_START, start.start()).strip(),
                        text.substring(start.end(), end.start()).strip())));
    }

    private static Optional<MatchResult> marker(Pattern marker, String text, int from) {
        return marker.matcher(text).region(from, text.length()).results().findFirst();
    }
}
