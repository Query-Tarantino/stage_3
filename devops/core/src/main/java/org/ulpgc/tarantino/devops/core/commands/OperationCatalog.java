package org.ulpgc.tarantino.devops.core.commands;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Every operation the desktop service offers, by name, for the CLI and the admin API alike (SPEC §14.2). */
public final class OperationCatalog {

    private final Map<OperationName, Operation> operations;

    public OperationCatalog(List<Operation> operations) {
        this.operations = operations.stream().collect(Collectors.toUnmodifiableMap(Operation::name, Function.identity()));
    }

    public Optional<Operation> find(OperationName name) {
        return Optional.ofNullable(operations.get(name));
    }

    public List<Operation> all() {
        return operations.values().stream().sorted(Comparator.comparing(operation -> operation.name().toString())).toList();
    }
}
