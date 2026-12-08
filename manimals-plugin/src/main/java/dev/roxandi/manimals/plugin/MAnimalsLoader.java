package dev.roxandi.manimals.plugin;

import io.papermc.paper.plugin.loader.PluginClasspathBuilder;
import io.papermc.paper.plugin.loader.PluginLoader;
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.repository.RemoteRepository;

/** Downloads the libraries that are not shaded. Written in Java: it runs before the Kotlin stdlib is there. */
public final class MAnimalsLoader implements PluginLoader {
    @Override
    public void classloader(PluginClasspathBuilder builder) {
        MavenLibraryResolver resolver = new MavenLibraryResolver();
        // Same default as Paper's MAVEN_CENTRAL_DEFAULT_MIRROR, which 1.21.4 does not have.
        String central = Objects.requireNonNullElse(
                System.getenv("PAPER_DEFAULT_CENTRAL_REPOSITORY"),
                "https://maven-central.storage-download.googleapis.com/maven2");
        resolver.addRepository(new RemoteRepository.Builder("central", "default", central).build());
        try (InputStream list = getClass().getResourceAsStream("/manimals-libraries.txt")) {
            new String(Objects.requireNonNull(list).readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .filter(line -> !line.isBlank())
                    .forEach(line -> resolver.addDependency(new Dependency(new DefaultArtifact(line), null)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        builder.addLibrary(resolver);
    }
}
