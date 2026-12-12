package org.ulpgc.tarantino.control.adapters.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.roles.RoleNames;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * The body of {@code PUT /control/workers/{worker_id}/roles} (SPEC §6.5): {@code {"roles": [...]}} with any subset of
 * {@code crawler}, {@code indexer} and {@code query}, the empty one included, and no role twice. Any other body is a
 * {@code 400} with {@code INVALID_PARAMETER}.
 */
final class RolesBody {

    static final String ROLES = "roles";

    private static final int ONLY_FIELD = 1;

    private RolesBody() {
    }

    static List<String> parse(String body) {
        return rolesArray(body)
                .flatMap(RolesBody::names)
                .filter(RolesBody::distinctKnownRoles)
                .orElseThrow(() -> new ProblemException(ProblemCode.INVALID_PARAMETER, ROLES,
                        "The body must be {\"roles\": [...]} with distinct roles among " + RoleNames.ALL));
    }

    private static Optional<JsonNode> rolesArray(String body) {
        try {
            JsonNode root = TarantinoJson.mapper().readTree(body);
            boolean onlyRoles = root.isObject() && root.size() == ONLY_FIELD;
            return Optional.ofNullable(onlyRoles ? root.get(ROLES) : null).filter(JsonNode::isArray);
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    private static Optional<List<String>> names(JsonNode roles) {
        if (!elements(roles).allMatch(JsonNode::isTextual)) {
            return Optional.empty();
        }
        return Optional.of(elements(roles).map(JsonNode::textValue).toList());
    }

    private static boolean distinctKnownRoles(List<String> roles) {
        return RoleNames.ALL.containsAll(roles) && roles.stream().distinct().count() == roles.size();
    }

    private static Stream<JsonNode> elements(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }
}
