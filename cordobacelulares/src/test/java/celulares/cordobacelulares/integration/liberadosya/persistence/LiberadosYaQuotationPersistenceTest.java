package celulares.cordobacelulares.integration.liberadosya.persistence;

import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.QuotationOrigin;
import celulares.cordobacelulares.integration.liberadosya.service.LiberadosYaQuotationHistoryService;
import celulares.cordobacelulares.integration.liberadosya.service.LiberadosYaQuotationHistoryService.ValidObservation;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class LiberadosYaQuotationPersistenceTest {

    @Autowired
    private LiberadosYaQuotationObservationRepository observationRepository;

    @Autowired
    private LiberadosYaQuotationChangeRepository changeRepository;

    @Autowired
    private LiberadosYaQuotationDiagnosticRepository diagnosticRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void persistsHistoryAcrossServiceRecreationWithoutDuplicatingRetry() {
        LiberadosYaQuotationHistoryService firstService = service();
        Instant firstAt = Instant.parse("2026-12-16T10:00:00Z");
        Instant secondAt = Instant.parse("2026-12-16T12:00:00Z");
        firstService.recordValidObservation(valid(firstAt, "1700", "1750", "key-1"));
        firstService.recordValidObservation(valid(secondAt, "1720", "1750", "key-2"));
        firstService.recordValidObservation(valid(secondAt, "1720", "1750", "key-2"));
        entityManager.flush();
        entityManager.clear();

        LiberadosYaQuotationHistoryService recreatedService = service();

        assertThat(observationRepository.count()).isEqualTo(2);
        assertThat(changeRepository.count()).isEqualTo(1);
        assertThat(recreatedService.latestObservation()).get()
                .extracting(LiberadosYaQuotationObservation::getObservedAt)
                .isEqualTo(secondAt);
    }

    private LiberadosYaQuotationHistoryService service() {
        return new LiberadosYaQuotationHistoryService(
                observationRepository,
                changeRepository,
                diagnosticRepository
        );
    }

    private ValidObservation valid(Instant at, String dollar, String usdt, String key) {
        return new ValidObservation(
                at,
                new BigDecimal(dollar),
                new BigDecimal(usdt),
                QuotationOrigin.ESTIMADA,
                QuotationOrigin.ESTIMADA,
                6,
                6,
                "source-hash",
                "https://example.test/app.js",
                key
        );
    }
}
