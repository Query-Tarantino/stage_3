package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentRecord;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** {@code TARANTINO_HOME/deployment.env}: {@code DESIGN}, {@code CONFIGURATION} and the variants, as {@code write_deployment} wrote them. */
public final class FileDeploymentRecord implements DeploymentRecord {

    static final String FILE = "deployment.env";
    private static final String DESIGN = "DESIGN";
    private static final String CONFIGURATION = "CONFIGURATION";

    private final Path file;

    public FileDeploymentRecord(Path home) {
        this.file = home.resolve(FILE);
    }

    @Override
    public void keep(DeploymentChoice choice) {
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put(DESIGN, choice.design());
        variables.put(CONFIGURATION, choice.configuration());
        variables.putAll(choice.variants());
        EnvFiles.write(file, variables);
    }

    @Override
    public Optional<DeploymentChoice> last() {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        Map<String, String> variables = EnvFiles.read(file);
        Map<String, String> variants = variables.entrySet().stream()
                .filter(variable -> DeploymentChoice.VARIANTS.contains(variable.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return Optional.of(new DeploymentChoice(variables.get(DESIGN), variables.get(CONFIGURATION), variants));
    }
}
