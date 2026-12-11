package org.ulpgc.tarantino.devops.builds.model;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** A downloaded book is part of the corpus only when it has both Gutenberg markers, as the crawler needs (SPEC §9). */
public final class GutenbergText {

    private static final Pattern START = Pattern.compile("\\*\\*\\* ?START OF (THE|THIS) PROJECT GUTENBERG EBOOK");
    private static final Pattern END = Pattern.compile("\\*\\*\\* ?END OF (THE|THIS) PROJECT GUTENBERG EBOOK");

    private GutenbergText() {
    }

    public static boolean complete(byte[] text) {
        String latin = new String(text, StandardCharsets.ISO_8859_1);
        return START.matcher(latin).find() && END.matcher(latin).find();
    }
}
