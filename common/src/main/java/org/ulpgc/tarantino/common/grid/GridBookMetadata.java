package org.ulpgc.tarantino.common.grid;

import java.util.List;

/** The fields of a {@code metadata_g<n>} document (SPEC §4.3), as {@code metadata-g<n>} holds them in design {@code grid}. */
public record GridBookMetadata(int bookId, String title, String author, List<String> authorTerms, List<String> languages,
                               List<String> languageNames, Integer year, Integer originalYear) {

    public GridBookMetadata {
        authorTerms = List.copyOf(authorTerms);
        languages = List.copyOf(languages);
        languageNames = List.copyOf(languageNames);
    }
}
