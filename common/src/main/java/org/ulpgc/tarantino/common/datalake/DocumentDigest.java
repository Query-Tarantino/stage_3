package org.ulpgc.tarantino.common.datalake;

import org.ulpgc.tarantino.common.hashing.Sha256;

/**
 * A document's {@code sha256} (SPEC §4.6): the SHA-256, in lowercase hexadecimal, of the UTF-8 bytes of its header
 * followed by those of its body. The crawler records it and every copy read or received is checked against it.
 */
public final class DocumentDigest {

    private DocumentDigest() {
    }

    public static String of(String header, String body) {
        return Sha256.hex(header, body);
    }
}
