package celulares.cordobacelulares.integration.liberadosya.store;

import celulares.cordobacelulares.integration.liberadosya.config.LiberadosYaProperties;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaCatalogSnapshot;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaProduct;
import celulares.cordobacelulares.integration.liberadosya.exception.LiberadosYaIntegrationException;
import celulares.cordobacelulares.integration.liberadosya.matching.LiberadosYaProductIdentityParser;
import celulares.cordobacelulares.integration.liberadosya.matching.LiberadosYaTextNormalizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiberadosYaCatalogStoreTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void persistsAndRecoversTheLastValidSnapshot() {
        Path snapshotPath = temporaryDirectory.resolve("liberadosya/catalog-current.json");
        LiberadosYaProperties properties = properties(snapshotPath);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        LiberadosYaCatalogStore writer = store(properties, objectMapper);

        writer.replaceSnapshot(snapshot("Modelo persistido"));
        LiberadosYaCatalogStore reader = store(properties, objectMapper);

        assertThat(reader.loadFromDiskIfPresent()).isTrue();
        assertThat(reader.current()).isNotNull();
        assertThat(reader.current().available()).isTrue();
        assertThat(reader.current().snapshot().getProducts())
                .extracting(LiberadosYaProduct::getNombre)
                .containsExactly("Modelo persistido");
    }

    @Test
    void failedPersistenceKeepsThePreviousValidSnapshotInMemoryAndOnDisk() throws Exception {
        Path snapshotPath = temporaryDirectory.resolve("liberadosya/catalog-current.json");
        LiberadosYaProperties properties = properties(snapshotPath);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        LiberadosYaCatalogStore store = store(properties, objectMapper);
        store.replaceSnapshot(snapshot("Modelo válido"));

        Path blockingFile = temporaryDirectory.resolve("not-a-directory");
        Files.writeString(blockingFile, "block");
        properties.setStoragePath(blockingFile.resolve("catalog-current.json").toString());

        assertThatThrownBy(() -> store.replaceSnapshot(snapshot("Modelo que no debe reemplazarlo")))
                .isInstanceOf(LiberadosYaIntegrationException.class);
        assertThat(store.current().snapshot().getProducts().get(0).getNombre()).isEqualTo("Modelo válido");

        properties.setStoragePath(snapshotPath.toString());
        LiberadosYaCatalogStore reader = store(properties, objectMapper);
        assertThat(reader.loadFromDiskIfPresent()).isTrue();
        assertThat(reader.current().snapshot().getProducts().get(0).getNombre()).isEqualTo("Modelo válido");
    }

    private LiberadosYaCatalogStore store(LiberadosYaProperties properties, ObjectMapper objectMapper) {
        return new LiberadosYaCatalogStore(
                properties,
                objectMapper,
                new LiberadosYaProductIdentityParser(new LiberadosYaTextNormalizer())
        );
    }

    private LiberadosYaProperties properties(Path snapshotPath) {
        LiberadosYaProperties properties = new LiberadosYaProperties();
        properties.setStoragePath(snapshotPath.toString());
        return properties;
    }

    private LiberadosYaCatalogSnapshot snapshot(String productName) {
        Instant generatedAt = Instant.parse("2026-12-21T12:00:00Z");
        LiberadosYaProduct product = new LiberadosYaProduct(
                productName,
                "modelo-persistido",
                "https://example.test/#modelo-persistido",
                null,
                "Xiaomi",
                productName,
                productName,
                null,
                Map.of(),
                "DISPONIBLE",
                true,
                List.of("Blue"),
                List.of(),
                null,
                null,
                Map.of(),
                List.of(),
                Map.of(),
                null,
                List.of(),
                Map.of(),
                generatedAt
        );
        return new LiberadosYaCatalogSnapshot(
                generatedAt,
                1,
                "https://example.test",
                1,
                1,
                0,
                List.of(product),
                List.of()
        );
    }
}
